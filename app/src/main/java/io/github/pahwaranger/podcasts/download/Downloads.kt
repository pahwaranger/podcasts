package io.github.pahwaranger.podcasts.download

import android.util.Log
import io.github.pahwaranger.podcasts.Settings
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.PodcastDao
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Keeps episodes on the phone. The database lists what should be here, and [DownloadJobs] decides when to fetch it.
 */
class Downloads(
    private val dao: PodcastDao,
    private val http: OkHttpClient,
    folder: File,
    private val settings: Settings,
    private val jobs: DownloadJobs,
    private val silenceIn: suspend (File, (Float) -> Unit) -> Long,
    /** Stores an episode's notes, to read them without a connection too. */
    private val keepNotes: suspend (Long) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** How far along the episodes that are loading right now are, from 0 to 1. */
    val progress = MutableStateFlow<Map<Long, Float>>(emptyMap())

    /** The same for the episodes being measured. */
    val measuring = MutableStateFlow<Map<Long, Float>>(emptyMap())

    private val files = AudioFiles(folder, http)
    private val locks = ConcurrentHashMap<Long, Mutex>()

    /** The downloaded audio, or null if it isn't on the phone. */
    fun file(episodeId: Long): File? = files.file(episodeId)

    /**
     * Where a server leads this app for an episode's audio, or null if that can't be found out soon.
     *
     * Many shows choose the copy, with or without adverts, by which app asks. At this address anyone gets the copy that is downloaded.
     */
    suspend fun copy(audioUrl: String): String? = withTimeoutOrNull(3_000) {
        runInterruptible(Dispatchers.IO) {
            try {
                http.newCall(Request.Builder().url(audioUrl).header("Accept-Encoding", "identity").build()).execute().use { response ->
                    response.request.url.toString().takeIf { response.isSuccessful && response.body.contentType()?.subtype != "html" }
                }
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: IOException) {
                null
            }
        }
    }

    /** Downloads episodes, on any connection unless [wifiOnly]. Also tries again after a failure. */
    suspend fun add(episodeIds: List<Long>, wifiOnly: Boolean = false) {
        dao.saveDownloads(episodeIds.map { Download(it, wifiOnly = wifiOnly, addedAt = now()) })
        episodeIds.forEach { jobs.start(it, wifiOnly) }
    }

    /** Queues and downloads what has just come out, newest first, if the settings or the show say so. */
    suspend fun addNew(showId: Long, episodeIds: List<Long>) {
        val show = dao.show(showId).first() ?: return
        if (!show.subscribed) return
        val newest = episodeIds.take(MOST_AT_ONCE)
        // The oldest plays first.
        if (show.autoQueue) newest.reversed().forEach { dao.addToQueue(it) }
        if (settings.autoDownloadAll.value || show.autoDownload) add(newest, settings.wifiOnly.value)
        else if (show.autoQueue) addQueued(newest)
    }

    /**
     * Downloads episodes that have joined the queue, if the settings say so. Returns those it started, which leaves
     * out any that are here or on their way.
     */
    suspend fun addQueued(episodeIds: List<Long>): List<Long> {
        if (!settings.autoDownloadQueue.value) return emptyList()
        val underWay = dao.downloadsOf(episodeIds)
            .filter { it.state == DownloadState.WAITING || it.state == DownloadState.DONE }.map { it.episodeId }
        return (episodeIds - underWay.toSet()).also { add(it, settings.wifiOnly.value) }
    }

    /** Lets downloads that were waiting for Wi-Fi go ahead. */
    suspend fun allowMobileData() {
        val held = dao.waitingDownloads().filter { it.wifiOnly }
        dao.allowDownloadsOnMobileData()
        held.forEach { jobs.start(it.episodeId, wifiOnly = false) }
    }

    /**
     * Takes episodes off the list and stops any that are loading. Returns those that had finished: their audio stays
     * until [discard], so that [restore] can bring them back.
     */
    suspend fun remove(episodeIds: List<Long>): List<Download> {
        val rows = dao.downloadsOf(episodeIds)
        dao.deleteDownloads(episodeIds)
        val (done, rest) = rows.partition { it.state == DownloadState.DONE }
        rest.forEach { jobs.cancel(it.episodeId) }
        discard(rest)
        return done
    }

    suspend fun restore(removed: List<Download>) {
        val (here, gone) = removed.partition { file(it.episodeId) != null }
        dao.saveDownloads(here)
        here.filter { it.trimmedMs == null }.forEach { jobs.measure(it.episodeId) }
        if (gone.isNotEmpty()) add(gone.map { it.episodeId })
    }

    /** Deletes the audio of removed episodes, except any that were downloaded again since. */
    suspend fun discard(removed: List<Download>) = withContext(Dispatchers.IO) {
        for (id in removed.map { it.episodeId }) {
            if (dao.downloadsOf(listOf(id)).isEmpty()) files.delete(id)
        }
    }

    /** Clears out downloads that you finished, or left alone, longer ago than the settings say. */
    suspend fun tidy() {
        val queued = dao.queueNow().mapTo(mutableSetOf()) { it.episodeId }
        val expired = dao.downloads().first().filter { (row, download) ->
            val episode = row.episode
            val days = (if (episode.played) settings.keepCompletedDays else settings.keepUnfinishedDays).value
            val touched = maxOf(download.finishedAt ?: 0, episode.lastPlayedAt ?: 0, episode.playedAt ?: 0)
            download.state == DownloadState.DONE && episode.id !in queued &&
                days != Settings.FOREVER && now() - touched > days * DAY_MS
        }
        discard(remove(expired.map { it.download.episodeId }))
    }

    /** Puts files and list back in step after a restart or a restored backup, and carries on with what was waiting. */
    suspend fun resume() = withContext(Dispatchers.IO) {
        // Files are listed first: a file always joins the list before it exists, so none is mistaken for a leftover.
        val listed = files.all()
        val rows = dao.downloads().first().map { it.download }
        val ids = rows.mapTo(mutableSetOf()) { it.episodeId }
        files.keepOnly(ids, listed)
        dao.deleteDownloads(rows.filter { it.state == DownloadState.DONE && file(it.episodeId) == null }.map { it.episodeId })
        rows.filter { it.state == DownloadState.WAITING }.forEach { jobs.start(it.episodeId, it.wifiOnly, restart = false) }
        // Also those from before the app could measure.
        rows.filter { it.state == DownloadState.DONE && it.trimmedMs == null && file(it.episodeId) != null }.forEach { jobs.measure(it.episodeId) }
        tidy()
    }

    /** Loads one episode. Returns false if it is worth trying again later. */
    suspend fun fetch(episodeId: Long): Boolean = locks.getOrPut(episodeId, ::Mutex).withLock {
        withContext(Dispatchers.IO) {
            val row = dao.downloadsOf(listOf(episodeId)).firstOrNull()
            if (row?.state != DownloadState.WAITING) return@withContext true
            val audioUrl = dao.episode(episodeId).first()?.episode?.audioUrl ?: return@withContext true
            val before = files.resumable(episodeId)
            try {
                if (file(episodeId) == null) files.load(episodeId, audioUrl) { part -> progress.update { it + (episodeId to part) } }
                keepNotes(episodeId)
                if (dao.updateDownload(episodeId, DownloadState.DONE, now()) == 0) files.delete(episodeId) else jobs.measure(episodeId)
                true
            } catch (_: NoSpaceException) {
                dao.updateDownload(episodeId, DownloadState.NO_SPACE, null)
                true
            } catch (_: NoAudioException) {
                dao.updateDownload(episodeId, DownloadState.FAILED, null)
                true
            } catch (_: IOException) {
                // A dropped connection doesn't count against it as long as each try gets further.
                val failures = if (files.resumable(episodeId) > before) 0 else row.failures + 1
                val giveUp = failures >= MOST_FAILURES
                dao.updateDownload(episodeId, if (giveUp) DownloadState.FAILED else DownloadState.WAITING, null, failures)
                giveUp
            } finally {
                progress.update { it - episodeId }
            }
        }
    }

    /** Works out how much trimming silence saves, once for each copy. After too many tries, [giveUp] settles for not knowing. */
    suspend fun measure(episodeId: Long, giveUp: Boolean = false) {
        val row = dao.downloadsOf(listOf(episodeId)).firstOrNull()
        if (row?.state != DownloadState.DONE || row.trimmedMs != null) return
        val audio = file(episodeId) ?: return
        try {
            val trimmed = try {
                if (giveUp) 0 else silenceIn(audio) { part -> measuring.update { it + (episodeId to part) } }
            } catch (e: IOException) {
                Log.w("Downloads", "Can't measure the silence in episode $episodeId", e)
                0
            }
            dao.saveTrimmed(episodeId, row.finishedAt, trimmed)
        } finally {
            measuring.update { it - episodeId }
        }
    }

    companion object {
        /** After a long break a show may have many new episodes. This many of the newest are enough. */
        const val MOST_AT_ONCE = 5
        const val MOST_FAILURES = 5
        private const val DAY_MS = 24 * 3_600_000L
    }
}
