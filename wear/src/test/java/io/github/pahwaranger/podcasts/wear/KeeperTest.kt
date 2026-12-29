package io.github.pahwaranger.podcasts.wear

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.download.AudioFiles
import io.github.pahwaranger.podcasts.watch.WatchEpisode
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KeeperTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val http = OkHttpClient()
    private val folder = File(context.cacheDir, "kept")
    private val store = WatchStore(context.getSharedPreferences("keeper-test", Context.MODE_PRIVATE))
    private val jobs = FakeKeepJobs()
    private val keeper = Keeper(AudioFiles(folder, http), store, jobs, CoroutineScope(Dispatchers.Unconfined))
    private val server = MockWebServer()
    private var codes = mutableMapOf<String, Int>()
    private val requested = mutableListOf<String>()

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                requested += path
                return MockResponse(code = codes[path] ?: 200, body = "audio of $path")
            }
        }
        server.start()
    }

    @After fun stop() = server.close()

    private fun episode(id: Long) = WatchEpisode(id, 1, "E$id", "S", 0, audioUrl = server.url("/$id").toString())

    private fun save() = runBlocking(Dispatchers.IO) { keeper.save(http) }

    @Test fun `it saves what is missing in order, and no more`() {
        keeper.want(listOf(episode(2), episode(1)), emptySet())
        assertTrue(jobs.wanted)
        assertTrue(save())
        assertEquals(listOf("/2", "/1"), requested)
        assertEquals("audio of /2", keeper.file(2)!!.readText())
        assertNull(keeper.saving.value)
        assertTrue(save())
        assertEquals(2, requested.size)
        keeper.want(listOf(episode(1)), emptySet())
        assertFalse(jobs.wanted)
        assertNull(keeper.file(2))
        Thread.sleep(200)
        assertEquals(listOf("1"), folder.list()!!.toList())
    }

    @Test fun `it waits until it knows what to save`() = runBlocking {
        val saved = async(Dispatchers.IO) { keeper.save(http) }
        delay(300)
        assertFalse(saved.isCompleted)
        keeper.want(listOf(episode(1)), emptySet())
        assertTrue(saved.await())
        assertNotNull(keeper.file(1))
    }

    @Test fun `a broken connection is tried again, and a missing episode is not`() {
        codes["/1"] = 404
        codes["/2"] = 503
        keeper.want(listOf(episode(1), episode(2)), emptySet())
        assertFalse(save())
        codes.remove("/2")
        assertTrue(save())
        assertNotNull(keeper.file(2))
        assertNull(keeper.file(1))
    }

    @Test fun `the episode in the player stays, also when it left the queue`() {
        keeper.want(listOf(episode(1)), emptySet())
        save()
        keeper.want(emptyList(), setOf(1))
        assertNotNull(keeper.file(1))
    }
}
