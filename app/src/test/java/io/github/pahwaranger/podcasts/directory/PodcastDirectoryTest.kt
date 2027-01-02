package io.github.pahwaranger.podcasts.directory

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.EpisodeWithShow
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PodcastDirectoryTest {
    private val server = MockWebServer()
    private var answer: (RecordedRequest) -> MockResponse = { MockResponse(code = 404) }

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = answer(request)
        }
        server.start()
    }

    @After fun stop() = server.close()

    private fun directory(country: String = "GB") = PodcastDirectory(OkHttpClient(), server.url("/"), country)

    private fun show(id: Int, more: String = "") =
        """{"wrapperType":"track","kind":"podcast","collectionId":$id,"collectionName":"Show $id","artistName":"Host $id",
        "feedUrl":"https://a.com/$id","artworkUrl100":"https://a.com/$id-100.png","artworkUrl600":"https://a.com/$id-600.png"$more}"""

    private fun episode(id: Int, more: String = "") =
        """{"wrapperType":"podcastEpisode","kind":"podcast-episode","collectionId":$id,"collectionName":"Show $id",
        "trackName":"Episode $id","episodeGuid":"guid-$id","episodeUrl":"https://a.com/$id.mp3","episodeContentType":"audio",
        "description":"About it","trackTimeMillis":60000,"releaseDate":"2026-12-01T08:00:00Z","feedUrl":"https://a.com/$id"$more}"""

    private val ownCover = ""","artworkUrl160":"https://a.com/ep-160.png","artworkUrl600":"https://a.com/ep.png""""

    private fun results(vararg items: String) = """{"resultCount":${items.size},"results":[${items.joinToString()}]}"""

    @Test fun `search returns shows and episodes for this country, and asks once per search`() = runTest {
        answer = answer@{ request ->
            val url = request.url
            if (url.encodedPath == "/lookup") {
                assertEquals(listOf("2", "gb", null), listOf("id", "country", "entity").map(url::queryParameter))
                return@answer MockResponse(body = results(show(2)))
            }
            assertEquals(listOf("/search", "podcast", "night trains", "gb"), listOf(url.encodedPath) + listOf("media", "term", "country").map(url::queryParameter))
            MockResponse(body = if (url.queryParameter("entity") == "podcast") results(show(1)) else results(episode(1), episode(2, ownCover)))
        }
        val directory = directory()
        val found = directory.search(" Night  trains")
        assertEquals(listOf(FoundShow("https://a.com/1", "Show 1", "Host 1", "https://a.com/1-600.png")), found.shows)
        assertEquals(
            FoundEpisode(
                "https://a.com/2", "guid-2", "Episode 2", "About it", "https://a.com/2.mp3",
                Instant.parse("2026-12-01T08:00:00Z").toEpochMilli(), 60_000, "Show 2", "https://a.com/2-600.png", "https://a.com/ep.png", 2, "Host 2",
            ),
            found.episodes.last(),
        )
        assertEquals("From the shows that were found", "https://a.com/1-600.png", found.episodes.first().showImageUrl)
        assertEquals(found, directory.search("night trains "))
        assertEquals(3, server.requestCount)
    }

    @Test fun `leaves out what the app couldn't play`() {
        val found = DirectoryParser.results(
            results(
                """{"kind":"podcast","collectionId":1,"collectionName":"Exclusive"}""",
                """{"kind":"podcast","collectionId":1,"collectionName":"Null","feedUrl":null}""",
                show(3), show(3), """{"kind":"podcast-episode","trackName":"No audio","feedUrl":"https://a.com/3"}""",
                """{"kind":"podcast-episode","trackName":"Film","feedUrl":"https://a.com/3","episodeUrl":"https://a.com/f.mp4","episodeContentType":"video"}""",
            ),
        )
        assertEquals(listOf("Show 3"), found.shows.map { it.title })
        assertEquals(emptyList<FoundEpisode>(), found.episodes)
    }

    @Test fun `shows still appear when episodes can't be searched, and it asks again next time`() = runTest {
        var down = true
        answer = { request ->
            if (request.url.queryParameter("entity") == "podcast") MockResponse(body = results(show(1)))
            else if (down || request.url.encodedPath == "/lookup") MockResponse(code = 403) else MockResponse(body = results(episode(2, ownCover)))
        }
        val directory = directory()
        assertEquals(Found(listOf(FoundShow("https://a.com/1", "Show 1", "Host 1", "https://a.com/1-600.png"))), directory.search("x1"))
        down = false
        val episode = directory.search("x1").episodes.single()
        assertEquals("Its own cover will do", "https://a.com/ep.png", episode.toRow().cover(ofEpisode = false))
    }

    @Test fun `popular shows keep the chart's order`() = runTest {
        answer = { request ->
            if (request.url.encodedPath == "/gb/rss/toppodcasts/limit=200/json") {
                MockResponse(body = """{"feed":{"entry":[{"id":{"label":"x","attributes":{"im:id":"7"}}},{"id":{"attributes":{"im:id":"3"}}}]}}""")
            } else {
                assertEquals("7,3", request.url.queryParameter("id"))
                MockResponse(body = results(show(3), episode(3), show(7), episode(7, ownCover)))
            }
        }
        val found = directory().popular().found
        assertEquals(listOf("Show 7" to 1, "Show 3" to 2), found.shows.map { it.title to it.rank })
        assertEquals(listOf("Episode 7", "Episode 3"), found.episodes.map { it.title })
        assertEquals(listOf("https://a.com/7-600.png", "https://a.com/3-600.png"), found.episodes.map { it.toRow().cover(ofEpisode = false) })
        assertEquals(listOf("Host 7", "Host 3"), found.episodes.map { it.showAuthor })
        assertEquals(listOf("https://a.com/ep.png", "https://a.com/3-600.png"), found.episodes.map { it.toRow().cover(ofEpisode = true) })
    }

    @Test fun `the chart is looked up a page at a time`() = runTest {
        val asked = mutableListOf<List<String>>()
        answer = { request ->
            if ("toppodcasts" in request.url.encodedPath) {
                MockResponse(body = (1..70).joinToString(prefix = "{\"feed\":{\"entry\":[", postfix = "]}}") { "{\"id\":{\"attributes\":{\"im:id\":\"$it\"}}}" })
            } else {
                val ids = request.url.queryParameter("id")!!.split(",").also(asked::add)
                // The directory doesn't know number 5.
                MockResponse(body = results(*(ids - "5").map { show(it.toInt()) }.toTypedArray()))
            }
        }
        val directory = directory()
        var popular = directory.popular()
        assertEquals(((1..30) - 5).map { "Show $it" to it }, popular.found.shows.map { it.title to it.rank })
        while (popular.left.isNotEmpty()) popular = directory.more(popular)
        assertEquals(((1..70) - 5).map { "Show $it" to it }, popular.found.shows.map { it.title to it.rank })
        assertEquals(listOf(30, 30, 10), asked.map { it.size })
    }

    @Test fun `a chart may have one show or none`() {
        assertEquals(listOf(7L), DirectoryParser.chart("""{"feed":{"entry":{"id":{"attributes":{"im:id":"7"}}}}}"""))
        assertEquals(emptyList<Long>(), DirectoryParser.chart("""{"feed":{}}"""))
    }

    @Test fun `trouble is an IOException, whatever its shape`() = runTest {
        for (response in listOf(MockResponse(code = 403), MockResponse(body = "<html>"), MockResponse(body = "{}"))) {
            answer = { response }
            for (ask in listOf<suspend () -> Found>({ directory().search("trains") }, { directory().popular().found })) {
                try {
                    val found = ask()
                    fail("Should have failed, but found $found")
                } catch (_: IOException) {
                }
            }
        }
    }

    @Test fun `an unknown country falls back to the US chart`() = runTest {
        var asked = ""
        answer = { asked = it.url.encodedPath; MockResponse(body = """{"feed":{}}""") }
        assertTrue(directory(country = "").popular().found.isEmpty)
        assertEquals("/us/rss/toppodcasts/limit=200/json", asked)
    }

    @Test fun `finds the stored episode that a found one is`() {
        val found = FoundEpisode("https://a.com/feed", "1", "Lisbon", "", "https://a.com/1.mp3", 5, 60_000, "Trains", null)
        fun row(feed: String, guid: String, title: String, audio: String) =
            EpisodeWithShow(Episode(7, 1, guid, title, "", "", audio, 5, null, positionMs = 9), "Trains", null, feed)
        fun finds(row: EpisodeWithShow) = StoredEpisodes(listOf(row)).find(found) != null
        assertTrue("other audio address", finds(row("http://a.com/feed", "1", "Lisbon, again", "https://b.com/1.mp3")))
        assertTrue("moved feed", finds(row("https://b.com/feed", "1", "Lisbon", "https://b.com/1.mp3")))
        assertTrue("other guid", finds(row("https://b.com/feed", "x", "Lisbon", "https://a.com/1.mp3")))
        assertFalse("another show that numbers its episodes", finds(row("https://b.com/feed", "1", "Soup", "https://b.com/1.mp3")))

        val shown = found.toRow(row("https://a.com/feed", "1", "Lisbon", "").episode).episode
        assertEquals(listOf<Any?>(7L, 9L, 60_000L), listOf(shown.id, shown.positionMs, shown.durationMs))
    }

    @Test fun `remembers recent searches, newest first and each once`() {
        val saved = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("test", Context.MODE_PRIVATE)
        val recent = RecentSearches(saved)
        for (search in listOf("a", "b", " ", "A ") + (1..7).map { "n$it" }) recent.add(search)
        val expected = (7 downTo 1).map { "n$it" } + "A"
        assertEquals(expected, recent.all.value)
        assertEquals(expected, RecentSearches(saved).all.value)
    }
}
