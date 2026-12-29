package io.github.pahwaranger.podcasts.wear

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.pahwaranger.podcasts.data.AdBreak
import io.github.pahwaranger.podcasts.download.AdFinder
import io.github.pahwaranger.podcasts.download.AudioFiles
import io.github.pahwaranger.podcasts.download.NoAudioException
import io.github.pahwaranger.podcasts.download.NoSpaceException
import io.github.pahwaranger.podcasts.watch.WatchEpisode
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

/** How far saving the queue is. */
data class Saving(val done: Int, val total: Int)

/** Has [Keeper.save] run while the watch charges. Tests swap in one that runs it when they say so. */
interface KeepJobs {
    fun start()
    fun cancel()
}

/** Keeps what plays next on the watch, so that you can leave the phone behind. */
class Keeper(
    private val files: AudioFiles,
    private val store: WatchStore,
    private val jobs: KeepJobs,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var wanted: List<WatchEpisode>? = null
    private var leave: Set<Long> = emptySet()
    private val one = Mutex()

    private val _saving = MutableStateFlow<Saving?>(null)

    /** Null unless the watch is saving right now. */
    val saving: StateFlow<Saving?> = _saving

    /** The audio of a saved episode, or null if it isn't here. */
    fun file(id: Long): File? = if (store.saved.value.any { it.episode.id == id }) files.file(id) else null

    /** Says what should be here. Saves what is missing the next time the watch charges, and deletes the rest except [leave]. */
    fun want(episodes: List<WatchEpisode>, leave: Set<Long>) {
        if (episodes.map { it.id } == wanted?.map { it.id } && leave == this.leave) return
        wanted = episodes
        this.leave = leave
        val stay = episodes.mapTo(mutableSetOf()) { it.id } + leave
        store.saved.run { if (value.any { it.episode.id !in stay }) set(value.filter { it.episode.id in stay }) }
        scope.launch(Dispatchers.IO) { files.keepOnly(stay) }
        if (missing().isEmpty()) jobs.cancel() else jobs.start()
    }

    private fun missing() = wanted.orEmpty().filter { it.audioUrl != null && file(it.id) == null }

    /** Saves what is missing, in order. Returns false if it is worth trying again. */
    suspend fun save(http: OkHttpClient): Boolean = one.withLock {
        // The app may only just have started for this, and not know its queue yet.
        withTimeoutOrNull(10_000) { while (wanted == null) delay(100) } ?: return false
        val gone = mutableSetOf<Long>()
        try {
            while (true) {
                // Looked up each time, because the queue can change meanwhile.
                val next = missing().firstOrNull { it.id !in gone } ?: return true
                _saving.value = Saving(wanted.orEmpty().count { file(it.id) != null }, wanted.orEmpty().size)
                try {
                    val ads = withContext(Dispatchers.IO) {
                        if (files.file(next.id) == null) files.load(next.id, next.audioUrl!!, http) { }
                        findAds(next)
                    }
                    store.saved.run { set(value.filter { it.episode.id != next.id } + Saved(next, clock(), ads)) }
                } catch (_: NoAudioException) {
                    gone += next.id
                } catch (_: NoSpaceException) {
                    return true
                } catch (_: IOException) {
                    return false
                }
            }
            @Suppress("UNREACHABLE_CODE") true
        } finally {
            _saving.value = null
        }
    }

    private suspend fun findAds(episode: WatchEpisode): List<AdBreak> = try {
        val audio = files.file(episode.id)
        if (audio == null || episode.feedBytes == null) emptyList() else AdFinder.find(audio, episode.feedBytes!!)
    } catch (_: IOException) {
        emptyList()
    }
}

/** Waits for the charger, also across restarts. */
class WorkKeepJobs(context: Context) : KeepJobs {
    private val work = WorkManager.getInstance(context)

    override fun start() {
        val request = OneTimeWorkRequestBuilder<KeepWorker>()
            .setConstraints(Constraints.Builder().setRequiresCharging(true).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.MINUTES)
            .build()
        work.enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, request)
    }

    override fun cancel() { work.cancelUniqueWork(NAME) }

    private companion object {
        const val NAME = "keep-queue"
    }
}

/** Android stops this after ten minutes and starts it again later. It carries on where it was. */
class KeepWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as WatchApp
        val done = withContext(Dispatchers.Main) { onWifi(applicationContext) { app.keeper.save(app.httpOver(it)) } }
        return if (done == true) Result.success() else Result.retry()
    }
}

/**
 * Runs something over Wi-Fi. A watch uses its phone's Bluetooth connection, which takes a hundred times longer for audio, until
 * an app asks for Wi-Fi. Returns null if there is none.
 */
private suspend fun <T> onWifi(context: Context, work: suspend (Network) -> T): T? {
    val connections = context.getSystemService(ConnectivityManager::class.java)
    val found = CompletableDeferred<Network>()
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { found.complete(network) }
    }
    val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
    connections.requestNetwork(request, callback)
    try {
        return work(withTimeoutOrNull(60_000) { found.await() } ?: return null)
    } finally {
        connections.unregisterNetworkCallback(callback)
    }
}
