package io.github.pahwaranger.podcasts.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.FakeInstaller
import io.github.pahwaranger.podcasts.releases
import java.io.File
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
    private var inUse: () -> Boolean = { false }
    private var auto = AutoUpdate.MINOR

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
        "podcasts", installed, { server.url("/releases").toString() }, AnyConnection(OkHttpClient()), File(context.cacheDir, "update"),
        context.getSharedPreferences("updates", Context.MODE_PRIVATE), { auto }, installer, { inUse() }, { told += it },
        CoroutineScope(Dispatchers.Default),
    )

    private fun run(updater: Updater = updater()) = runBlocking { updater.runInBackground() }

    private fun plan(auto: AutoUpdate, vararg names: String): Pair<String?, String?> {
        val list = Releases.read(releases(*names), "podcasts")
        return Plan.of(list, Version(0, 21, 0), auto).run { install?.name to offer?.name }
    }

    @Test fun `versions compare by their numbers`() {
        assertEquals(Version(0, 21, 0), Version.of("0.21"))
        assertTrue(Version.of("0.9")!! < Version.of("0.21")!!)
        assertTrue(Version.of("0.21")!! < Version.of("0.21.1")!!)
        assertTrue(Version.of("0.21.10")!! < Version.of("1.0")!!)
        listOf("", "watch", "1.x", "1.2.3.4", "-1.2").forEach { assertNull(it, Version.of(it)) }
    }

    @Test fun `each choice installs its own kind of version and offers the rest`() {
        val all = arrayOf("1.0", "0.23", "0.22.1", "0.21.2", "0.21.1", "0.21", "0.20")
        assertEquals("1.0" to null, plan(AutoUpdate.MAJOR, *all))
        assertEquals("0.23" to "1.0", plan(AutoUpdate.MINOR, *all))
        assertEquals("0.21.2" to "1.0", plan(AutoUpdate.PATCH, *all))
        assertEquals(null to "1.0", plan(AutoUpdate.OFF, *all))
        assertEquals("The watch app's version doesn't count", null to null, plan(AutoUpdate.MAJOR, "0.21", "0.20"))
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

    @Test fun `a new version installs by itself, and nobody is told`() {
        published = arrayOf("0.22", "0.21")
        assertTrue(run())
        assertEquals(listOf("0.22.apk" to false), installer.installed)
        assertEquals(emptyList<String>(), told)
    }

    @Test fun `nothing happens without a new version`() {
        published = arrayOf("0.21", "0.20")
        assertTrue(run())
        assertEquals(0, installer.installed.size + told.size + downloads)
    }

    @Test fun `it waits while the app is in use, and doesn't download twice`() {
        published = arrayOf("0.22")
        inUse = { true }
        assertFalse(run())
        assertEquals(0, downloads)
        // Someone opens the app during the download.
        inUse = { downloads > 0 }
        assertFalse(run())
        assertEquals(0, installer.installed.size)
        inUse = { false }
        assertTrue(run())
        assertEquals(1, installer.installed.size)
        assertEquals(1, downloads)
    }

    @Test fun `a version outside the choice is told about once, and stays on offer`() {
        published = arrayOf("0.22", "0.21.1")
        auto = AutoUpdate.PATCH
        assertTrue(run())
        assertTrue(run())
        assertEquals(listOf("0.22"), told)
        assertEquals("0.21.1.apk" to false, installer.installed.last())
        assertEquals("0.22", updater("0.21.1").state.value.available)
        assertNull("Once it is installed", updater("0.22").state.value.available)
    }

    @Test fun `without Android's permission it only tells`() {
        published = arrayOf("0.22")
        installer.allowed = false
        assertTrue(run())
        assertEquals(listOf("0.22"), told)
        assertEquals(0, downloads)
    }

    @Test fun `a damaged download isn't installed`() {
        published = arrayOf("0.22")
        digest = sha256("something else")
        assertFalse(run())
        assertEquals(0, installer.installed.size)
    }

    @Test fun `without a connection it tries again`() {
        offline = true
        assertFalse(run())
        val updater = updater()
        updater.check()
        await(updater, UpdateStep.CHECK_FAILED)
    }

    @Test fun `asking for it installs the newest, whatever is set`() {
        published = arrayOf("1.0", "0.22")
        auto = AutoUpdate.OFF
        inUse = { true }
        val updater = updater()
        updater.check()
        await(updater, UpdateStep.CHECKED)
        assertEquals("1.0", updater.state.value.available)
        updater.update()
        runBlocking { updater.state.first { it.step == UpdateStep.INSTALLING } }
        while (installer.installed.isEmpty()) Thread.sleep(10)
        assertEquals(listOf("1.0.apk" to true), installer.installed)
        updater.declined()
        assertFalse(updater.state.value.busy)
    }

    private fun await(updater: Updater, step: UpdateStep) = runBlocking { updater.state.first { it.step == step } }
}
