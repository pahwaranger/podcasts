package io.github.pahwaranger.podcasts

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import org.junit.rules.ExternalResource

data class SampleEpisode(val title: String, val hoursAgo: Long, val notes: String = "Notes for $title")

/** A podcast host that lives inside the test, so journeys never need the internet. */
class SampleFeeds : ExternalResource() {
    private val server = MockWebServer()
    private val feeds = ConcurrentHashMap<String, String>()

    override fun before() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                val feed = feeds[path]
                return when {
                    feed != null -> MockResponse(body = feed)
                    path.endsWith(".wav") -> audio(request.headers["Range"])
                    path == "/page" -> MockResponse(body = "<html><body>Just a web page</body></html>")
                    else -> MockResponse(code = 404)
                }
            }
        }
        server.start()
    }

    override fun after() = server.close()

    fun link(path: String) = server.url(path).toString()

    /** Puts a show online, or replaces what its feed says. Returns the link to subscribe with. */
    fun host(name: String, vararg episodes: SampleEpisode): String {
        val path = "/" + name.lowercase().replace(' ', '-') + ".xml"
        feeds[path] = """<?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>
            <title>$name</title><itunes:author>$name team</itunes:author><description>About $name</description>
            ${episodes.joinToString("") { item(it) }}</channel></rss>"""
        return link(path)
    }

    private fun item(episode: SampleEpisode): String {
        // A few minutes past the hour, because the app's own clock moves once a minute.
        val date = Instant.now().minus(episode.hoursAgo * 60 + 5, ChronoUnit.MINUTES).atOffset(ZoneOffset.UTC)
        return """<item><title>${episode.title}</title><guid>${episode.title}</guid><description>${episode.notes}</description>
            <pubDate>${date.format(DateTimeFormatter.RFC_1123_DATE_TIME)}</pubDate>
            <itunes:duration>$AUDIO_SECONDS</itunes:duration>
            <enclosure url="${link("/" + episode.title.replace(' ', '-') + ".wav")}" type="audio/wav" length="${wav.size}"/></item>"""
    }

    /** Serves parts of the file on request, as real podcast hosts do, so skipping ahead works. */
    private fun audio(range: String?): MockResponse {
        val start = range?.removePrefix("bytes=")?.substringBefore("-")?.toIntOrNull() ?: 0
        val end = range?.substringAfter("-")?.toIntOrNull() ?: (wav.size - 1)
        val response = MockResponse.Builder()
            .code(if (range == null) 200 else 206)
            .addHeader("Content-Type", "audio/wav")
            .addHeader("Accept-Ranges", "bytes")
            .body(Buffer().write(wav, start, end - start + 1))
        if (range != null) response.addHeader("Content-Range", "bytes $start-$end/${wav.size}")
        return response.build()
    }

    companion object {
        const val AUDIO_SECONDS = 600
        private const val RATE = 8_000

        /** Ten minutes of silence: 8-bit mono PCM after the standard 44-byte header. */
        private val wav: ByteArray by lazy {
            val size = AUDIO_SECONDS * RATE
            Buffer()
                .writeUtf8("RIFF").writeIntLe(36 + size).writeUtf8("WAVEfmt ").writeIntLe(16)
                .writeShortLe(1).writeShortLe(1).writeIntLe(RATE).writeIntLe(RATE).writeShortLe(1).writeShortLe(8)
                .writeUtf8("data").writeIntLe(size).write(ByteArray(size) { 128.toByte() })
                .readByteArray()
        }
    }
}
