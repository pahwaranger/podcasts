package io.github.pahwaranger.podcasts.download

import android.util.Log
import io.github.pahwaranger.podcasts.Settings
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.PodcastDao
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Keeps episodes on the phone. The database lists what should be here, and [DownloadJobs] decides when to fetch it.
 *
 * A finished episode is a file named after its id. While it is on its way it has ".part" at the end.
 */
class Downloads(
    private val dao: PodcastDao,
    private val http: OkHttpClient,
    private val folder: File,
    private val settings: Settings,
    private val jobs: DownloadJobs,
    private val silenceIn: suspend (File, (Float) -> Unit) -> Long,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** How far along the episodes that are loading right now are, from 0 to 1. */
    val progress = MutableStateFlow<Map<Long, Float>>(emptyMap())

    /** The same for the episodes being measured. */
    val measuring = MutableStateFlow<Map<Long, Float>>(emptyMap())

    private val locks = ConcurrentHashMap<Long, Mutex>()

    /** The downloaded audio, or null if it isn't on the phone. */
    fun file(episodeId: Long): File? = File(folder, "$episodeId").takeIf { it.exists() }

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
            if (dao.downloadsOf(listOf(id)).isEmpty()) Files(id).deleteAll()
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
        val files = folder.listFiles().orEmpty()
        val rows = dao.downloads().first().map { it.download }
        val ids = rows.mapTo(mutableSetOf()) { it.episodeId }
        files.filter { it.name.substringBefore('.').toLongOrNull() !in ids }.forEach { it.delete() }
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
            val files = Files(episodeId)
            val before = files.resumable()
            try {
                if (!files.done.exists()) load(audioUrl, files) { part -> progress.update { it + (episodeId to part) } }
                if (dao.updateDownload(episodeId, DownloadState.DONE, now()) == 0) files.deleteAll() else jobs.measure(episodeId)
                true
            } catch (_: NoSpaceException) {
                dao.updateDownload(episodeId, DownloadState.NO_SPACE, null)
                true
            } catch (_: NoAudioException) {
                dao.updateDownload(episodeId, DownloadState.FAILED, null)
                true
            } catch (_: IOException) {
                // A dropped connection doesn't count against it as long as each try gets further.
                val failures = if (files.resumable() > before) 0 else row.failures + 1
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

    /** Searches a finished download for ads, once for each copy. Needs the size that the feed gives. */
    suspend fun findAds(episodeId: Long) {
        val row = dao.downloadsOf(listOf(episodeId)).firstOrNull()
        if (row?.state != DownloadState.DONE || row.ads != null) return
        val feedBytes = dao.episode(episodeId).first()?.episode?.feedBytes ?: return
        val audio = file(episodeId) ?: return
        val ads = try {
            AdFinder.find(audio, feedBytes)
        } catch (e: IOException) {
            Log.w("Downloads", "Can't look for ads in episode $episodeId", e)
            emptyList()
        }
        dao.saveAds(episodeId, row.finishedAt, ads)
    }

    private suspend fun load(audioUrl: String, files: Files, onProgress: (Float) -> Unit) {
        folder.mkdirs()
        val have = files.resumable()
        val request = try {
            // Asking for the audio as it is, because compression would hide its size.
            Request.Builder().url(audioUrl).header("Accept-Encoding", "identity")
        } catch (_: IllegalArgumentException) {
            throw NoAudioException()
        }
        // Many shows put different adverts in each copy, so the rest is only wanted if it belongs to the same one.
        if (have > 0) request.header("Range", "bytes=$have-").header("If-Range", files.version.readText())
        http.newCall(request.build()).execute().use { response ->
            val append = response.code == 206 && have > 0
            if (append && response.header("Content-Range")?.startsWith("bytes $have-") != true || response.code == 416) {
                files.deleteAll()
                throw IOException("Can't carry on from $have")
            }
            if (!response.isSuccessful) {
                if (response.code in 400..499 && response.code !in setOf(408, 425, 429)) throw NoAudioException()
                throw IOException("HTTP ${response.code}")
            }
            // A sign-in page, from the show's host or from the Wi-Fi.
            if (response.body.contentType()?.subtype == "html") throw NoAudioException()
            if (!append) files.startOver(response.version())
            save(response, files, if (append) have else 0, append, onProgress)
        }
        if (!files.part.renameTo(files.done)) throw IOException("Can't keep the file")
        files.version.delete()
    }

    private suspend fun save(response: Response, files: Files, have: Long, append: Boolean, onProgress: (Float) -> Unit) {
        val length = response.body.contentLength()
        if (folder.usableSpace < length.coerceAtLeast(0) + SPARE_BYTES) throw NoSpaceException()
        var saved = have
        var shown = -1L
        val buffer = ByteArray(64 * 1024)
        FileOutputStream(files.part, append).use { out ->
            val audio = response.body.byteStream()
            while (true) {
                currentCoroutineContext().ensureActive()
                val percent = if (length > 0) saved * 100 / (have + length) else 0
                if (percent != shown) onProgress(percent / 100f)
                shown = percent
                val count = audio.read(buffer)
                if (count < 0) break
                out.write(buffer, 0, count)
                saved += count
            }
        }
        if (saved == 0L) throw IOException("Nothing there")
    }

    private inner class Files(id: Long) {
        val done = File(folder, "$id")
        val part = File(folder, "$id.part")

        /** What the server calls this copy of the audio. Without it, a broken download has to start over. */
        val version = File(folder, "$id.version")

        fun resumable() = if (version.exists()) part.length() else 0

        fun startOver(newVersion: String?) {
            part.delete()
            if (newVersion == null) version.delete() else version.writeText(newVersion)
        }

        fun deleteAll() = listOf(done, part, version).forEach { it.delete() }
    }

    private fun Response.version() = header("ETag")?.takeIf { !it.startsWith("W/") } ?: header("Last-Modified")

    private class NoAudioException : Exception()

    private class NoSpaceException : Exception()

    companion object {
        /** After a long break a show may have many new episodes. This many of the newest are enough. */
        const val MOST_AT_ONCE = 5
        const val MOST_FAILURES = 5
        private const val SPARE_BYTES = 50L * 1024 * 1024
        private const val DAY_MS = 24 * 3_600_000L
    }
}
