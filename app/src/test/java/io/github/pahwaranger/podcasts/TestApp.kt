package io.github.pahwaranger.podcasts

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.room.Room
import io.github.pahwaranger.podcasts.data.PodcastDao
import io.github.pahwaranger.podcasts.data.PodcastDatabase
import io.github.pahwaranger.podcasts.data.Space
import io.github.pahwaranger.podcasts.download.DownloadJobs
import io.github.pahwaranger.podcasts.download.RegularCheck
import io.github.pahwaranger.podcasts.playback.Casting
import io.github.pahwaranger.podcasts.playback.HandOver
import io.github.pahwaranger.podcasts.playback.Playback
import io.github.pahwaranger.podcasts.playback.PlaybackState
import io.github.pahwaranger.podcasts.playback.ProgressRecorder
import io.github.pahwaranger.podcasts.playback.Speaker
import io.github.pahwaranger.podcasts.update.Installer
import io.github.pahwaranger.podcasts.watch.Peer
import io.github.pahwaranger.podcasts.watch.Wire
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** The app as the tests on simulated Android run it: nothing on disk, and no sound. */
class TestApp : PodcastsApp() {
    /** Always the same, so that a new version doesn't change the pictures. */
    override val version = "1.0"
    /** What the phone says about its storage. */
    @Volatile var phoneStorage = Storage(total = 128_000_000_000, free = 41_000_000_000)
    override fun measureStorage() = phoneStorage
    /** How large the database is said to be. Without it, as large as it is. */
    @Volatile var databaseBytes: Long? = null
    override suspend fun databaseSpace() = databaseBytes?.let { Space(it, 0) } ?: super.databaseSpace()
    private val queries = Executors.newFixedThreadPool(4)
    public override val database by lazy { Room.inMemoryDatabaseBuilder(this, PodcastDatabase::class.java).setQueryExecutor(queries).build() }
    override val playback by lazy { SilentPlayback(dao, progress, settings) { sleepTimer.stopsHere() } }
    override val downloadJobs = PromptDownloads({ downloads.fetch(it) }, { downloads.measure(it) })

    public override val wire = FakeWire()
    override val casting = FakeCasting()

    /** Simulated Android can't decode audio. This is what the emulator finds in the sample episodes. */
    override val silenceIn: suspend (File, (Float) -> Unit) -> Long = { _, _ -> 427_000 }

    public override val installer = FakeInstaller()

    override fun lookForUpdates() = Unit

    override fun onTerminate() {
        playback.stop()
        scope.cancel()
        // A query that is still running when the database closes would fail the next test.
        queries.shutdown()
        queries.awaitTermination(5, TimeUnit.SECONDS)
        database.close()
        super.onTerminate()
    }
}

/** Remembers what it was asked to install. */
class FakeInstaller : Installer {
    override var allowed = true
    val installed = mutableListOf<String>()
    override suspend fun install(apk: File) { installed += apk.name }
}

/** Holds what the phone and the watch leave for each other, and lets a test say how near they are. */
class FakeWire : Wire {
    override val peer = MutableStateFlow(Peer.NONE)
    private val items = MutableStateFlow<Map<String, ByteArray>>(emptyMap())
    override fun item(path: String) = items.map { it[path] }.distinctUntilChanged()
    override suspend fun put(path: String, bytes: ByteArray) = items.update { it + (path to bytes) }
    override suspend fun ask(bytes: ByteArray): ByteArray? = null
}

/** Lets a test say what the speaker does. The button looks like Google's, which draws nothing without Google Play services. */
class FakeCasting : Casting {
    override val speaker = MutableStateFlow<Speaker?>(null)
    override val finished = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    override val lost = MutableSharedFlow<Speaker>(extraBufferCapacity = 1)
    lateinit var handOver: (HandOver) -> Unit

    override fun start() = Unit
    override fun stop() { speaker.value = null }

    override fun join(phone: ExoPlayer, handOver: (HandOver) -> Unit): Player {
        this.handOver = handOver
        return phone
    }

    @Composable override fun Button(modifier: Modifier) {
        val speaker by speaker.collectAsState()
        val icon = if (speaker?.connected == true) androidx.media3.cast.R.drawable.media_route_button_connected
        else androidx.media3.cast.R.drawable.media_route_button_disconnected
        IconButton(onClick = {}, modifier) { Icon(painterResource(icon), "Cast") }
    }
}

/** Downloads straight away, as if there were always a connection. */
class PromptDownloads(private val fetch: suspend (Long) -> Boolean, private val measure: suspend (Long) -> Unit) : DownloadJobs {
    private val scope = CoroutineScope(Dispatchers.IO)
    private val running = ConcurrentHashMap<Long, Job>()
    var check: RegularCheck = RegularCheck.Off
        private set

    override fun start(episodeId: Long, wifiOnly: Boolean, restart: Boolean) {
        running.put(episodeId, scope.launch { while (!fetch(episodeId)) delay(100) })?.cancel()
    }

    override fun cancel(episodeId: Long) { running.remove(episodeId)?.cancel() }

    override fun measure(episodeId: Long) { scope.launch { measure.invoke(episodeId) } }

    override fun checkRegularly(check: RegularCheck) { this.check = check }
}

/** Counts time ten times faster than real, times the chosen speed. Runs past silence, which is all there is. Saves your place and plays the queue the way the real player does. */
class SilentPlayback(
    private val dao: PodcastDao, private val progress: ProgressRecorder, private val settings: Settings,
    private val sleeps: () -> Boolean,
) : Playback {
    override val state = MutableStateFlow(PlaybackState())
    private val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1))
    private var ticking: Job? = null

    override fun play(episodeId: Long, fromMs: Long?) {
        scope.launch {
            progress.open(episodeId)
            if (state.value.episodeId != episodeId) {
                save()
                val episode = dao.episode(episodeId).first()!!.episode
                state.value = PlaybackState(episodeId, true, episode.positionMs, episode.durationMs)
            }
            state.value = state.value.run { copy(playing = true, positionMs = fromMs ?: positionMs) }
            ticking?.cancel()
            ticking = scope.launch {
                while (true) {
                    delay(50)
                    state.value = state.value.run { copy(positionMs = positionMs + step()) }
                    if (state.value.run { positionMs >= (durationMs ?: Long.MAX_VALUE) }) break
                }
                finish()
            }
        }
    }

    private fun step() = if (settings.trimSilence.value) 120_000 else (500 * settings.speed.value).toLong()

    private suspend fun finish() {
        progress.finish(state.value.episodeId!!)
        state.value = PlaybackState()
        if (!sleeps()) goOn()
    }

    private suspend fun goOn() {
        val next = dao.queue().first().firstOrNull()
        if (next != null && settings.playNext.value) play(next.episode.id)
    }

    override fun pause() {
        scope.launch {
            ticking?.cancel()
            state.value = state.value.copy(playing = false)
            save()
        }
    }

    override fun seekTo(episodeId: Long, positionMs: Long) {
        scope.launch {
            if (state.value.episodeId == episodeId) {
                state.value = state.value.copy(positionMs = positionMs)
                save()
            } else {
                progress.record(episodeId, positionMs, null)
            }
        }
    }

    override fun unload(episodeId: Long) {
        scope.launch {
            if (state.value.episodeId != episodeId) return@launch
            ticking?.cancel()
            val played = state.value.playing
            state.value = PlaybackState()
            if (played) goOn()
        }
    }

    /** Leaves nothing running that would still want the database. */
    fun stop() = runBlocking { scope.coroutineContext.job.cancelAndJoin() }

    private suspend fun save() {
        val now = state.value
        progress.record(now.episodeId ?: return, now.positionMs, now.durationMs)
    }
}
