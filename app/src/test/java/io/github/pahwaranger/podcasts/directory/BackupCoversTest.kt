package io.github.pahwaranger.podcasts.directory

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.toBitmap
import io.github.pahwaranger.podcasts.TestApp
import io.github.pahwaranger.podcasts.data.Show
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupCoversTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val saved = app.getSharedPreferences("covers", Context.MODE_PRIVATE)
    private val server = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    private val own by lazy { server.url("/own.png").toString() }
    private val copy by lazy { server.url("/apple.png").toString() }

    /** What the server has. Anything else is a 503, which isn't kept. */
    private val pictures = mutableMapOf("/apple.png" to 60)
    private var listed = "https://a.com/feed"

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                asked += path
                if (path == "/search") return MockResponse(
                    body = """{"results":[{"kind":"podcast","collectionId":1,"collectionName":"Night Trains","artistName":"Amy",
                        "feedUrl":"$listed","artworkUrl600":"$copy"}]}""",
                )
                val size = pictures[path] ?: return MockResponse(code = 503)
                val png = ByteArrayOutputStream().also {
                    Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                return MockResponse.Builder().body(Buffer().write(png.toByteArray())).build()
            }
        }
        server.start()
        subscribe("https://a.com/feed", "Night Trains", own)
    }

    @After fun stop() = server.close()

    private fun subscribe(feedUrl: String, title: String, imageUrl: String) = runBlocking {
        app.dao.addShow(Show(feedUrl = feedUrl, title = title, author = "Amy", description = "", imageUrl = imageUrl), emptyList())
    }

    private fun covers() = BackupCovers(app.dao, { PodcastDirectory(OkHttpClient(), server.url("/"), "US") }, saved)

    /** Remembers no pictures, so that what it asks for shows. */
    private fun loader(covers: BackupCovers) =
        ImageLoader.Builder(app).components { add(covers) }.memoryCache(null).diskCache(null).build()

    /** The width of the picture that is shown, or null for none. */
    private suspend fun ImageLoader.width(url: String) =
        execute(ImageRequest.Builder(app).data(url).build()).image?.toBitmap()?.width

    @Test fun `a cover that doesn't load is replaced with Apple's copy, which is looked up once`() = runBlocking {
        val covers = covers()
        val loader = loader(covers)
        assertEquals(own, covers.standInFor(own))
        assertEquals(listOf(60, 60, 60), List(3) { async { loader.width(own) } }.awaitAll())
        assertEquals(1, asked.count { it == "/search" })
        assertEquals("What the notification and speakers load", copy, covers.standInFor(own))

        asked.clear()
        assertEquals(60, loader.width(own))
        assertEquals("Goes straight to the copy", listOf("/apple.png"), asked)

        asked.clear()
        assertEquals(60, loader(covers()).width(own))
        assertEquals("Still known after a restart, which tries its own first", listOf("/own.png", "/apple.png"), asked)
    }

    @Test fun `a cover that loads is left alone`() = runBlocking {
        pictures["/own.png"] = 40
        assertEquals(40, loader(covers()).width(own))
        assertEquals(listOf("/own.png"), asked)
    }

    @Test fun `goes back to its own cover when the copy is gone`() = runBlocking {
        val covers = covers()
        val loader = loader(covers)
        assertEquals(60, loader.width(own))
        pictures.clear()
        assertEquals(null, loader.width(own))
        assertEquals("Looked up again next time", emptyMap<String, Any>(), saved.all)
        pictures["/own.png"] = 40
        assertEquals(40, loader.width(own))
        assertEquals(own, covers.standInFor(own))
    }

    @Test fun `a show whose feed has moved is known by its title and author, and others stay blank`() = runBlocking {
        listed = "https://b.com/moved"
        assertEquals(60, loader(covers()).width(own))

        val other = server.url("/other.png").toString()
        subscribe("https://a.com/other", "Day Trains", other)
        val loader = loader(covers())
        asked.clear()
        repeat(2) { assertEquals(null, loader.width(other)) }
        assertEquals("Asked once for a show that isn't listed", 1, asked.count { it == "/search" })
        assertEquals("Not a show's cover", null, loader.width(server.url("/episode.png").toString()))
        assertEquals(1, asked.count { it == "/search" })
    }
}
