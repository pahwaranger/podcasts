package io.github.pahwaranger.podcasts.download

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** There is no audio at that address, and there won't be. */
class NoAudioException : Exception()

/** The device is full. */
class NoSpaceException : Exception()

/**
 * The audio of episodes, on this device.
 *
 * A finished episode is a file named after its id. While it is on its way it has ".part" at the end.
 */
class AudioFiles(private val folder: File, private val http: OkHttpClient) {
    /** The finished audio, or null if it isn't here. */
    fun file(id: Long): File? = Files(id).done.takeIf { it.exists() }

    /** How much of an unfinished episode is here and still of use. */
    fun resumable(id: Long): Long = Files(id).resumable()

    fun delete(id: Long) = Files(id).deleteAll()

    /** Every file, for [keepOnly]. */
    fun all(): List<File> = folder.listFiles().orEmpty().toList()

    /** Deletes the audio of all other episodes, finished or not. */
    fun keepOnly(ids: Set<Long>, listed: List<File> = all()) =
        listed.filter { it.name.substringBefore('.').toLongOrNull() !in ids }.forEach { it.delete() }

    /** Loads an episode's audio, or the rest of it. Throws [NoAudioException], [NoSpaceException] or, if it is worth another try, [IOException]. */
    suspend fun load(id: Long, audioUrl: String, http: OkHttpClient = this.http, onProgress: (Float) -> Unit) {
        val files = Files(id)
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

    private companion object {
        const val SPARE_BYTES = 50L * 1024 * 1024
    }
}
