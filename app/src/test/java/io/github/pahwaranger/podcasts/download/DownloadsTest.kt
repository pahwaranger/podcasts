package io.github.pahwaranger.podcasts.download

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.SampleMp3
import io.github.pahwaranger.podcasts.Settings
import io.github.pahwaranger.podcasts.TestApp
import io.github.pahwaranger.podcasts.data.AdBreak
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.PlayedState
import io.github.pahwaranger.podcasts.data.PodcastDatabase
import io.github.pahwaranger.podcasts.data.PodcastRepository
import io.github.pahwaranger.podcasts.data.Show
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadsTest {
    @get:Rule val folder = TemporaryFolder()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()

    /** Not the app's own, whose downloads carry on by themselves when it starts and would take this server's answers. */
    private val database = Room.inMemoryDatabaseBuilder(app, PodcastDatabase::class.java).build()
    private val dao = database.podcasts()
    private val server = MockWebServer()
    private val jobs = Jobs()
    private var now = 1_000 * DAY
    private val downloads by lazy { Downloads(dao, OkHttpClient(), folder.root, app.settings, jobs, { _, onProgress -> silence(onProgress) }) { now } }

    /** What measuring an episode finds. */
    private var silence: suspend ((Float) -> Unit) -> Long = { 90_000 }
    private val audio = ByteArray(500_000) { (it % 251).toByte() }

    /** Notes what was asked for, and leaves the fetching to each test. */
    private class Jobs : DownloadJobs {
        val started = mutableListOf<Pair<Long, Boolean>>()
        val cancelled = mutableListOf<Long>()
        val measured = mutableListOf<Long>()
        override fun start(episodeId: Long, wifiOnly: Boolean, restart: Boolean) { started += episodeId to wifiOnly }
        override fun cancel(episodeId: Long) { cancelled += episodeId }
        override fun measure(episodeId: Long) { measured += episodeId }
        override fun checkRegularly(check: RegularCheck) = Unit
    }

    @Before fun start() = server.start()

    @After fun stop() {
        server.close()
        database.close()
    }

    private suspend fun store(vararg titles: String): List<Long> {
        val episodes = titles.map { Episode(0, 0, it, it, "", "", server.url("/$it.mp3").toString(), 1, null) }
        val show = Show(feedUrl = "https://a.com/f", title = "Tides", author = "", description = "", imageUrl = null)
        return dao.episodesOf(dao.addShow(show, episodes).id).map { it.id }
    }

    private suspend fun trimmed(id: Long) = dao.downloadsOf(listOf(id)).single().trimmedMs

    private suspend fun state(id: Long) = dao.downloadsOf(listOf(id)).firstOrNull()?.state

    private fun part(from: Int = 0, version: String? = "\"v1\"") = MockResponse.Builder()
        .code(if (from == 0) 200 else 206)
        .body(Buffer().write(audio, from, audio.size - from))
        .apply {
            if (version != null) addHeader("ETag", version)
            if (from > 0) addHeader("Content-Range", "bytes $from-${audio.size - 1}/${audio.size}")
        }

    private fun cutShort(version: String? = "\"v1\"") = part(version = version).onResponseBody(SocketEffect.CloseSocket()).build()

    private suspend fun finish(id: Long) {
        server.enqueue(part().build())
        downloads.add(listOf(id))
        assertTrue(downloads.fetch(id))
    }

    @Test fun `a download ends up on the phone, whole`() = runTest {
        val (id) = store("a")
        assertNull(downloads.file(id))
        finish(id)
        assertArrayEquals(audio, downloads.file(id)!!.readBytes())
        assertEquals(DownloadState.DONE, state(id))
        assertEquals(listOf("$id"), folder.root.list()!!.toList())
        assertEquals(emptyMap<Long, Float>(), downloads.progress.value)
    }

    @Test fun `a finished download is measured once`() = runTest {
        val (id) = store("a")
        downloads.measure(id)
        finish(id)
        assertEquals(listOf(id), jobs.measured)
        assertNull(trimmed(id))
        downloads.measure(id)
        assertEquals(90_000L, trimmed(id))
        silence = { error("Measured again") }
        downloads.measure(id)
        downloads.resume()
        assertEquals(listOf(id), jobs.measured)
    }

    @Test fun `each copy is searched for ads once, when the feed says how big it is`() = runTest {
        val (id) = store("a")
        suspend fun ads() = dao.downloads().first().single().download.ads
        val copy = SampleMp3.of(SampleMp3.show(60), SampleMp3.ads(30), SampleMp3.show(60))
        suspend fun load(audio: ByteArray) {
            server.enqueue(MockResponse.Builder().body(Buffer().write(audio)).build())
            downloads.add(listOf(id))
            downloads.fetch(id)
        }
        load(copy)
        downloads.findAds(id)
        assertNull("The feed gives no size", ads())
        assertEquals(emptyList<Long>(), dao.unsearchedDownloads().first())

        val episode = dao.episode(id).first()!!.episode
        dao.updateFromFeed(id, "a", "", "", episode.audioUrl, 1, SampleMp3.bytes(120).toLong())
        assertEquals(listOf(id), dao.unsearchedDownloads().first())
        downloads.findAds(id)
        assertEquals(listOf(AdBreak(60_000, 90_000)), ads())
        assertEquals(emptyList<Long>(), dao.unsearchedDownloads().first())

        downloads.discard(downloads.remove(listOf(id)))
        load(audio)
        assertNull("A new copy", ads())
        downloads.findAds(id)
        assertEquals(emptyList<AdBreak>(), ads())
        assertEquals(emptyList<Long>(), dao.unsearchedDownloads().first())
    }

    @Test fun `says how far along the measuring is, until it stops`() = runTest {
        val (id) = store("a")
        finish(id)
        silence = { onProgress ->
            onProgress(0.4f)
            assertEquals(mapOf(id to 0.4f), downloads.measuring.value)
            throw IOException()
        }
        downloads.measure(id)
        assertEquals(emptyMap<Long, Float>(), downloads.measuring.value)
    }

    @Test fun `episodes from before the app could measure are measured at the next start`() = runTest {
        val (id) = store("a")
        finish(id)
        jobs.measured.clear()
        downloads.resume()
        assertEquals(listOf(id), jobs.measured)
    }

    @Test fun `audio that can't be measured isn't tried forever`() = runTest {
        val (unreadable, slow) = store("a", "b")
        finish(unreadable)
        finish(slow)
        silence = { throw IOException() }
        downloads.measure(unreadable)
        silence = { error("Too slow") }
        downloads.measure(slow, giveUp = true)
        assertEquals(listOf(0L, 0L), listOf(trimmed(unreadable), trimmed(slow)))
    }

    @Test fun `a measurement doesn't count for a newer copy, and an undone removal keeps it`() = runTest {
        val (id) = store("a")
        finish(id)
        silence = {
            downloads.discard(downloads.remove(listOf(id)))
            now += 1
            finish(id)
            90_000
        }
        downloads.measure(id)
        assertNull(trimmed(id))
        silence = { 60_000 }
        downloads.measure(id)
        downloads.restore(downloads.remove(listOf(id)))
        assertEquals(60_000L, trimmed(id))
    }

    @Test fun `a broken download carries on where it stopped`() = runTest {
        val (id) = store("a")
        downloads.add(listOf(id))
        server.enqueue(cutShort())
        assertFalse(downloads.fetch(id))
        assertNull("Half an episode must not look finished", downloads.file(id))
        assertEquals(DownloadState.WAITING, state(id))
        val have = File(folder.root, "$id.part").length().toInt()
        assertTrue("Kept $have bytes", have > 0)

        server.enqueue(part(from = have).build())
        assertTrue(downloads.fetch(id))
        server.takeRequest()
        val second = server.takeRequest()
        assertEquals("bytes=$have-", second.headers["Range"])
        assertEquals("\"v1\"", second.headers["If-Range"])
        assertArrayEquals(audio, downloads.file(id)!!.readBytes())
    }

    @Test fun `a broken download starts over when the audio has changed`() = runTest {
        val (id) = store("a")
        downloads.add(listOf(id))
        server.enqueue(cutShort())
        downloads.fetch(id)
        // The server sends the whole new copy, not the rest of the old one.
        server.enqueue(part(version = "\"v2\"").build())
        assertTrue(downloads.fetch(id))
        assertArrayEquals(audio, downloads.file(id)!!.readBytes())
    }

    @Test fun `a server that can't carry on gets five tries`() = runTest {
        val (id) = store("a")
        downloads.add(listOf(id))
        repeat(Downloads.MOST_FAILURES) { server.enqueue(cutShort(version = null)) }
        assertEquals(listOf(false, false, false, false, true), List(Downloads.MOST_FAILURES) { downloads.fetch(id) })
        assertEquals(DownloadState.FAILED, state(id))
    }

    @Test fun `missing audio and web pages fail at once, and can be tried again`() = runTest {
        val (id) = store("a")
        downloads.add(listOf(id))
        server.enqueue(MockResponse(code = 404))
        assertTrue(downloads.fetch(id))
        assertEquals(DownloadState.FAILED, state(id))

        downloads.add(listOf(id))
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/html").body("Sign in").build())
        assertTrue(downloads.fetch(id))
        assertEquals(DownloadState.FAILED, state(id))

        finish(id)
        assertEquals(DownloadState.DONE, state(id))
    }

    @Test fun `a removed download can come back until it is discarded`() = runTest {
        val (id) = store("a")
        finish(id)
        val removed = downloads.remove(listOf(id))
        assertEquals(null, state(id))
        downloads.restore(removed)
        assertEquals(DownloadState.DONE, state(id))
        assertEquals(1, server.requestCount)

        downloads.discard(downloads.remove(listOf(id)))
        assertNull(downloads.file(id))
    }

    @Test fun `discarding leaves an episode that was downloaded again`() = runTest {
        val (id) = store("a")
        finish(id)
        val removed = downloads.remove(listOf(id))
        downloads.add(listOf(id))
        downloads.fetch(id)
        downloads.discard(removed)
        assertArrayEquals(audio, downloads.file(id)!!.readBytes())
    }

    @Test fun `cancelling stops the job and leaves nothing behind`() = runTest {
        val (id) = store("a")
        downloads.add(listOf(id))
        server.enqueue(cutShort())
        downloads.fetch(id)
        assertEquals(emptyList<Download>(), downloads.remove(listOf(id)))
        assertEquals(listOf(id), jobs.cancelled)
        assertEquals(0, folder.root.list()!!.size)
        assertTrue("A late job has nothing to do", downloads.fetch(id))
    }

    @Test fun `only new episodes of chosen shows download themselves`() = runTest {
        val feeds = MockWebServer().apply { start() }
        fun feed(vararg days: Int) = MockResponse(
            body = "<rss><channel><title>Tides</title>" + days.joinToString("") {
                "<item><guid>$it</guid><title>$it</title><pubDate>${"%02d".format(it)} Jan 2024 00:00:00 GMT</pubDate>" +
                    "<enclosure url='https://a.com/$it.mp3' type='audio/mpeg'/></item>"
            } + "</channel></rss>",
        )
        val repository = PodcastRepository(dao, OkHttpClient(), downloads::addNew)
        suspend fun started() = jobs.started.map { (id, _) -> dao.episode(id).first()!!.episode.title }.also { jobs.started.clear() }
        val link = feeds.url("/f").toString()

        feeds.enqueue(feed(3, 4))
        repository.subscribe(link)
        feeds.enqueue(feed(3, 4, 5))
        repository.refreshAll()
        assertEquals("The show isn't chosen", emptyList<String>(), started())

        dao.setAutoDownload(dao.allShows().single().id, true)
        feeds.enqueue(feed(2, 3, 4, 5, 6))
        // Opening the show's page finds new episodes too.
        repository.open(link)
        assertEquals("Not the old one that turned up late", listOf("6"), started())

        feeds.enqueue(feed(6, 7, 8, 9, 10, 11, 12, 13))
        repository.refreshAll()
        assertEquals(listOf("13", "12", "11", "10", "9"), started())

        dao.setAutoDownload(dao.allShows().single().id, false)
        feeds.enqueue(feed(14))
        repository.refreshAll()
        assertEquals("No longer chosen", emptyList<String>(), started())

        app.settings.autoDownloadAll.set(true)
        feeds.enqueue(feed(15))
        repository.refreshAll()
        assertEquals("Switched on for every show", listOf("15"), started())

        repository.unsubscribe(dao.allShows().single().id)
        feeds.enqueue(feed(16))
        repository.open(link)
        assertEquals("Not subscribed any more", emptyList<String>(), started())
        feeds.close()
    }

    private suspend fun queue() = dao.queue().first().map { it.episode.title }

    @Test fun `new episodes of chosen shows join the queue, the oldest first`() = runTest {
        val (old, a, b) = store("1 old", "2 a", "3 b")
        val show = dao.allShows().single().id
        dao.addToQueue(old)
        downloads.addNew(show, listOf(b, a))
        assertEquals("The show isn't chosen", listOf("1 old"), queue())

        dao.setAutoQueue(show, true)
        downloads.addNew(show, listOf(b, a))
        assertEquals(listOf("1 old", "2 a", "3 b"), queue())
        assertEquals("Queueing alone downloads nothing", emptyList<Pair<Long, Boolean>>(), jobs.started)
    }

    @Test fun `after a long break only the newest episodes join the queue`() = runTest {
        val ids = store("1", "2", "3", "4", "5", "6", "7")
        val show = dao.allShows().single().id
        dao.setAutoQueue(show, true)
        downloads.addNew(show, ids.reversed())
        assertEquals(listOf("3", "4", "5", "6", "7"), queue())
    }

    @Test fun `episodes that queue themselves download once, whichever setting asks for it`() = runTest {
        val (a, b) = store("a", "b")
        val show = dao.allShows().single().id
        dao.setAutoQueue(show, true)
        app.settings.autoDownloadQueue.set(true)
        downloads.addNew(show, listOf(a))
        assertEquals(listOf(a to true), jobs.started)
        dao.setAutoDownload(show, true)
        downloads.addNew(show, listOf(b))
        assertEquals(listOf(a to true, b to true), jobs.started)
    }

    @Test fun `queued episodes download only when that is on, and only if they aren't here`() = runTest {
        val (here, waiting, failed, new) = store("a", "b", "c", "d")
        finish(here)
        downloads.add(listOf(waiting))
        dao.saveDownloads(listOf(Download(failed, DownloadState.FAILED, addedAt = 1)))
        jobs.started.clear()
        val all = listOf(here, waiting, failed, new)
        assertEquals(emptyList<Long>(), downloads.addQueued(all))

        app.settings.autoDownloadQueue.set(true)
        assertEquals(listOf(failed, new), downloads.addQueued(all))
        assertEquals(listOf(failed to true, new to true), jobs.started)
        assertEquals(DownloadState.DONE, state(here))
    }

    @Test fun `automatic downloads wait for Wi-Fi until you allow mobile data`() = runTest {
        val (id) = store("a")
        val show = dao.allShows().single().id
        dao.setAutoDownload(show, true)
        downloads.addNew(show, listOf(id))
        assertEquals(listOf(id to true), jobs.started)
        downloads.allowMobileData()
        assertEquals(listOf(id to true, id to false), jobs.started)
    }

    @Test fun `old downloads clear themselves, unless queued`() = runTest {
        val (finished, started, queued) = store("a", "b", "c")
        listOf(finished, started, queued).forEach { finish(it) }
        dao.addToQueue(queued)
        dao.markFinished(finished, now)
        suspend fun left() = dao.downloads().first().map { it.download.episodeId }.toSet()

        now += DAY - 1
        downloads.tidy()
        assertEquals(setOf(finished, started, queued), left())
        now += 2
        downloads.tidy()
        assertEquals(setOf(started, queued), left())
        assertNull(downloads.file(finished))

        // Listening on day 29 starts the 30 days again.
        now += 28 * DAY
        dao.saveProgress(started, 5_000, now)
        now += 29 * DAY
        downloads.tidy()
        assertEquals(setOf(started, queued), left())
        now += 2 * DAY
        app.settings.keepUnfinishedDays.set(Settings.FOREVER)
        downloads.tidy()
        assertEquals(setOf(started, queued), left())
        app.settings.keepUnfinishedDays.set(30)
        downloads.tidy()
        assertEquals(setOf(queued), left())
    }

    @Test fun `marking an old download as played gives it the full time too`() = runTest {
        val (id) = store("a")
        finish(id)
        now += 5 * DAY
        dao.setPlayedStates(listOf(PlayedState(id, 0, played = true, playedAt = now)))
        downloads.tidy()
        assertEquals(1, dao.downloads().first().size)
        now += DAY + 1
        downloads.tidy()
        assertEquals(0, dao.downloads().first().size)
    }

    @Test fun `an old episode downloaded again gets its full time`() = runTest {
        val (id) = store("a")
        dao.markFinished(id, now - 100 * DAY)
        finish(id)
        downloads.tidy()
        assertEquals(DownloadState.DONE, state(id))
    }

    @Test fun `a restart carries on, and drops what doesn't match`() = runTest {
        val (waiting, lost, kept) = store("a", "b", "c")
        finish(lost)
        finish(kept)
        downloads.add(listOf(waiting))
        jobs.started.clear()
        File(folder.root, "$lost").delete()
        File(folder.root, "999").writeText("leftover")
        File(folder.root, "$waiting.part").writeText("half")

        downloads.resume()
        assertEquals(listOf(waiting to false), jobs.started)
        assertEquals(setOf(waiting, kept), dao.downloads().first().map { it.download.episodeId }.toSet())
        assertEquals(setOf("$kept", "$waiting.part"), folder.root.list()!!.toSet())
    }

    private companion object {
        const val DAY = 24 * 3_600_000L
    }
}
