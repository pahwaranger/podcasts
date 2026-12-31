package io.github.pahwaranger.podcasts.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.FakeInstaller
import io.github.pahwaranger.podcasts.releases
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UpdaterTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val server = MockWebServer()
    private val installer = FakeInstaller()
    private val told = mutableListOf<String>()
    private val apk = "the new app"
    private var digest = sha256(apk)
    private var published = arrayOf<String>()
    private var downloads = 0
    private var offline = false
    private val wifi = object : Connection {
        var on = true
        override suspend fun <T> use(work: suspend (OkHttpClient) -> T) = if (on) work(OkHttpClient()) else throw IOException()
    }

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (offline) return MockResponse(code = 503)
                if (request.url.encodedPath == "/releases") {
                    return MockResponse(body = releases(*published, size = apk.length, digest = "sha256:$digest") { server.url("/$it").toString() })
                }
                downloads++
                return MockResponse(body = apk)
            }
        }
        server.start()
    }

    @After fun stop() = server.close()

    private fun sha256(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun updater(installed: String = "0.21") = Updater(
        "podcasts", installed, { server.url("/releases").toString() }, AnyConnection(OkHttpClient()), wifi, File(context.cacheDir, "update"),
        context.getSharedPreferences("updates", Context.MODE_PRIVATE), installer, { told += it },
        CoroutineScope(Dispatchers.Default),
    )

    private fun look() = runBlocking { updater().checkInBackground() }

    @Test fun `versions compare by their numbers`() {
        assertEquals(Version(0, 21, 0), Version.of("0.21"))
        assertTrue(Version.of("0.9")!! < Version.of("0.21")!!)
        assertTrue(Version.of("0.21")!! < Version.of("0.21.1")!!)
        assertTrue(Version.of("0.21.10")!! < Version.of("1.0")!!)
        listOf("", "watch", "1.x", "1.2.3.4", "-1.2").forEach { assertNull(it, Version.of(it)) }
    }

    @Test fun `drafts, trials and other files don't count`() {
        fun release(more: String, file: String) =
            """[{"tag_name":"v9","new":{"x":1},$more"assets":[{"name":"$file","size":1,"browser_download_url":"https://a.com/a"}]}]"""
        fun found(more: String = "", file: String = "podcasts-9.0.apk") = Releases.read(release(more, file), "podcasts").map { it.name }
        assertEquals(listOf("9.0"), found())
        assertEquals(emptyList<String>(), found(more = """"draft":true,"""))
        assertEquals(emptyList<String>(), found(more = """"prerelease":true,"""))
        assertEquals(emptyList<String>(), found(file = "podcasts-9.0.txt"))
        assertEquals(listOf("9.0"), Releases.read(release("", "podcasts-watch-9.0.apk"), "podcasts-watch").map { it.name })
    }

    @Test fun `a new version is told about once, and stays on offer until it is installed`() {
        published = arrayOf("0.22", "0.23", "0.21")
        assertTrue(look())
        assertTrue(look())
        assertEquals(listOf("0.23"), told)
        assertEquals("0.23", updater("0.22").state.value.available)
        assertNull(updater("0.23").state.value.available)
        published += "1.0"
        assertTrue(look())
        assertEquals(listOf("0.23", "1.0"), told)
        assertEquals("Nothing installs by itself", 0, installer.installed.size + downloads)
    }

    @Test fun `nothing happens without a new version`() {
        published = arrayOf("0.21", "0.20")
        assertTrue(look())
        assertEquals(0, told.size)
    }

    @Test fun `without a connection it tries again`() {
        offline = true
        assertFalse(look())
        val updater = updater()
        updater.check()
        await(updater, UpdateStep.CHECK_FAILED)
    }

    @Test fun `opening the app finds a version without a word about how it went`() {
        published = arrayOf("0.22")
        val updater = updater()
        updater.failed()
        updater.checkQuietly()
        runBlocking { updater.state.first { it.available == "0.22" } }
        assertEquals("What went wrong stays on the screen", UpdateStep.INSTALL_FAILED, updater.state.value.step)
        assertEquals(0, told.size)
    }

    @Test fun `a tap downloads and installs the newest`() {
        published = arrayOf("1.0", "0.22")
        val updater = updater()
        updater.check()
        await(updater, UpdateStep.CHECKED)
        assertEquals("1.0", updater.state.value.available)
        install(updater)
        assertEquals(listOf("1.0.apk"), installer.installed)

        // Android asked, and the answer was no. The download is still there for the next try.
        updater.declined()
        assertFalse(updater.state.value.busy)
        install(updater)
        assertEquals(2, installer.installed.size)
        assertEquals(1, downloads)
    }

    @Test fun `a damaged download isn't installed`() {
        published = arrayOf("0.22")
        digest = sha256("something else")
        val updater = updater()
        updater.update()
        await(updater, UpdateStep.INSTALL_FAILED)
        assertEquals(0, installer.installed.size)
    }

    @Test fun `the watch finds a version without Wi-Fi, but needs it to update`() {
        published = arrayOf("0.22")
        wifi.on = false
        val updater = updater()
        updater.check()
        await(updater, UpdateStep.CHECKED)
        assertEquals("0.22", updater.state.value.available)
        updater.update()
        await(updater, UpdateStep.INSTALL_FAILED)
        wifi.on = true
        install(updater)
        assertEquals(listOf("0.22.apk"), installer.installed)
    }

    private fun install(updater: Updater) {
        val before = installer.installed.size
        updater.update()
        await(updater, UpdateStep.INSTALLING)
        while (installer.installed.size == before) Thread.sleep(10)
    }

    private fun await(updater: Updater, step: UpdateStep) = runBlocking { updater.state.first { it.step == step } }
}
