package io.github.pahwaranger.podcasts

import java.net.InetAddress
import java.net.UnknownHostException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Credentials
import okhttp3.HttpUrl
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.rules.ExternalResource

data class SampleEpisode(val title: String, val hoursAgo: Long, val notes: String = "Notes for $title")

/** GitHub's list of releases, with the phone app in these versions. Each also has a watch app, whose version is its own. */
fun releases(vararg versions: String, size: Int = 0, digest: String? = null, link: (String) -> String = { "http://localhost:1/$it" }): String {
    fun asset(name: String) = JSONObject().put("name", name).put("size", size).put("browser_download_url", link(name))
        .put("digest", digest ?: JSONObject.NULL)
    return JSONArray(
        versions.map { version ->
            JSONObject().put("tag_name", "v$version").put("draft", false).put("prerelease", false)
                .put("assets", JSONArray(listOf(asset("podcasts-$version.apk"), asset("podcasts-watch-77.0.apk"))))
        },
    ).toString()
}

/** A podcast host that lives inside the test, so journeys never need the internet. */
class SampleFeeds : ExternalResource() {
    private val server = MockWebServer()
    private val feeds = ConcurrentHashMap<String, String>()
    private val listed = CopyOnWriteArrayList<Listing>()

    /** Makes every episode impossible to stream or download, as if the connection had gone. */
    @Volatile var audioOffline = false

    /** Makes the podcast directory impossible to reach. */
    @Volatile var directoryOffline = false

    /** The newest version of the app that there is, if it isn't the installed one. */
    @Volatile var newVersion: String? = null

    private class Listing(val name: String, val episodes: List<SampleEpisode>)

    override fun before() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                val feed = feeds[path]
                return when {
                    path.startsWith("/private/") && request.headers["Authorization"] != SIGN_IN -> MockResponse(code = 401)
                    feed != null -> MockResponse(body = feed)
                    directoryOffline && (path == "/search" || path == "/lookup" || "/rss/" in path) -> MockResponse(code = 503)
                    path == "/search" -> MockResponse(body = search(request.url))
                    path == "/lookup" -> {
                        val asked = request.url.queryParameter("id")!!.split(",").map { listed[it.toInt() - 1] }
                        MockResponse(body = results(asked.map(::show) + asked.map { found(it, it.episodes.first()) }))
                    }
                    "/rss/toppodcasts/" in path -> MockResponse(body = chart())
                    path.endsWith(".wav") && audioOffline -> MockResponse(code = 503)
                    path.endsWith(".wav") -> audio(request.headers["Range"])
                    path == "/page" -> MockResponse(body = "<html><body>Just a web page</body></html>")
                    path == "/releases" -> MockResponse(body = newVersion?.let { releases(it) } ?: "[]")
                    else -> MockResponse(code = 404)
                }
            }
        }
        waitForLocalhost()
        server.start()
    }

    /** The first test on a new emulator can come before Android is able to look up any name, even this one. */
    private fun waitForLocalhost() {
        val giveUp = System.nanoTime() + 30_000_000_000
        while (true) {
            try {
                InetAddress.getByName("localhost")
                return
            } catch (e: UnknownHostException) {
                if (System.nanoTime() > giveUp) throw e
                Thread.sleep(250)
            }
        }
    }

    override fun after() = server.close()

    fun link(path: String) = server.url(path).toString()

    /** Puts a show online, or replaces what its feed says. Returns the link to subscribe with. */
    fun host(name: String, vararg episodes: SampleEpisode): String = hostAt(pathOf(name), "/", name, episodes)

    /** A paid show, whose feed and audio both want a name and password. */
    fun hostPrivate(name: String, vararg episodes: SampleEpisode): String =
        hostAt("/private" + pathOf(name), "/private/", name, episodes)

    private fun hostAt(path: String, audio: String, name: String, episodes: Array<out SampleEpisode>): String {
        feeds[path] = """<?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel>
            <title>$name</title><itunes:author>$name team</itunes:author><description>About $name</description>
            ${episodes.joinToString("") { item(it, audio) }}</channel></rss>"""
        return link(path)
    }

    /** Hosts a show and puts it in the podcast directory, where it can be found and is popular. */
    fun list(name: String, vararg episodes: SampleEpisode): String {
        listed += Listing(name, episodes.toList())
        return host(name, *episodes)
    }

    /** The directory's answers, in the shape that Apple's have. */
    private fun search(url: HttpUrl): String {
        val term = url.queryParameter("term")!!
        fun matches(text: String) = text.contains(term, ignoreCase = true)
        return results(
            if (url.queryParameter("entity") == "podcast") listed.filter { matches(it.name) }.map(::show)
            else listed.flatMap { show -> show.episodes.filter { matches(it.title) }.map { found(show, it) } },
        )
    }

    private fun results(items: List<JSONObject>) = JSONObject().put("resultCount", items.size).put("results", JSONArray(items)).toString()

    private fun chart(): String {
        val entries = listed.indices.map { JSONObject("""{"id": {"attributes": {"im:id": "${it + 1}"}}}""") }
        return JSONObject().put("feed", JSONObject().put("entry", JSONArray(entries))).toString()
    }

    private fun show(show: Listing) = JSONObject()
        .put("wrapperType", "track").put("kind", "podcast").put("collectionId", listed.indexOf(show) + 1)
        .put("collectionName", show.name).put("artistName", "${show.name} team").put("feedUrl", link(pathOf(show.name)))

    private fun found(show: Listing, episode: SampleEpisode) = JSONObject()
        .put("wrapperType", "podcastEpisode").put("kind", "podcast-episode").put("collectionId", listed.indexOf(show) + 1)
        .put("collectionName", show.name).put("trackName", episode.title).put("description", episode.notes)
        .put("episodeGuid", episode.title).put("episodeUrl", audioLink(episode)).put("episodeContentType", "audio")
        .put("trackTimeMillis", AUDIO_SECONDS * 1000).put("releaseDate", published(episode).toInstant().toString())
        .put("feedUrl", link(pathOf(show.name)))

    private fun pathOf(name: String) = "/" + name.lowercase().replace(' ', '-') + ".xml"

    private fun audioLink(episode: SampleEpisode, folder: String = "/") = link(folder + episode.title.replace(' ', '-') + ".wav")

    /** A few minutes past the hour, because the app's own clock moves once a minute. */
    private fun published(episode: SampleEpisode) =
        Instant.now().minus(episode.hoursAgo * 60 + 5, ChronoUnit.MINUTES).atOffset(ZoneOffset.UTC)

    private fun item(episode: SampleEpisode, folder: String): String {
        return """<item><title>${episode.title}</title><guid>${episode.title}</guid><description>${episode.notes}</description>
            <pubDate>${published(episode).format(DateTimeFormatter.RFC_1123_DATE_TIME)}</pubDate>
            <itunes:duration>$AUDIO_SECONDS</itunes:duration>
            <enclosure url="${audioLink(episode, folder)}" type="audio/wav" length="${wav.size}"/></item>"""
    }

    /** Serves parts of the file on request, as real podcast hosts do, so skipping ahead works. */
    private fun audio(range: String?): MockResponse {
        val start = range?.removePrefix("bytes=")?.substringBefore("-")?.toIntOrNull() ?: 0
        val end = range?.substringAfter("-")?.toIntOrNull() ?: (wav.size - 1)
        val response = MockResponse.Builder()
            .code(if (range == null) 200 else 206)
            .addHeader("Content-Type", "audio/wav")
            .addHeader("Accept-Ranges", "bytes")
            .addHeader("ETag", "\"silence\"")
            .body(Buffer().write(wav, start, end - start + 1))
        if (range != null) response.addHeader("Content-Range", "bytes $start-$end/${wav.size}")
        return response.build()
    }

    companion object {
        const val AUDIO_SECONDS = 600
        private val SIGN_IN = Credentials.basic("amy", "s3cret")
        private const val RATE = 8_000

        /**
         * Ten minutes of a one-second beep, then nine seconds of silence: 8-bit mono PCM after the standard 44-byte
         * header. With nothing but silence, trimming leaves the player nothing to play, and its clock stands still.
         */
        private val wav: ByteArray by lazy {
            val size = AUDIO_SECONDS * RATE
            Buffer()
                .writeUtf8("RIFF").writeIntLe(36 + size).writeUtf8("WAVEfmt ").writeIntLe(16)
                .writeShortLe(1).writeShortLe(1).writeIntLe(RATE).writeIntLe(RATE).writeShortLe(1).writeShortLe(8)
                .writeUtf8("data").writeIntLe(size).write(ByteArray(size, ::sample))
                .readByteArray()
        }

        /** A quiet 400 Hz square wave around 128, which is silence. */
        private fun sample(at: Int): Byte {
            val beeping = at / RATE % 10 == 0
            return (if (!beeping) 128 else if (at / 10 % 2 == 0) 160 else 96).toByte()
        }
    }
}
