package io.github.pahwaranger.podcasts.watch

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.TestApp
import io.github.pahwaranger.podcasts.data.AdBreak
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.Show
import java.io.File
import java.time.Duration
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** The phone's side of the connection to the watch. */
@RunWith(AndroidJUnit4::class)
class WatchLinkTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val dao = app.dao
    private lateinit var ids: List<Long>

    @Before fun fill() {
        ids = runBlocking {
            val new = System.currentTimeMillis() - 3_600_000
            val episodes = listOf("A", "B", "C").mapIndexed { i, title ->
                Episode(0, 0, title, title, "", "", "http://localhost:1/$title", new - i, 3_600_000)
            }
            val show = Show(feedUrl = "https://a.com/f", title = "Tides", author = "", description = "", imageUrl = null)
            dao.episodesOf(dao.addShow(show, episodes).id).sortedBy { it.title }.map { it.id }
        }
    }

    private inline fun <reified T> told(path: String): T? = runBlocking { app.wire.item(path).first() }?.read<T>()

    /** Databases and players answer on other threads, so this gives them time. */
    private fun await(what: String, done: () -> Boolean) {
        repeat(250) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            if (done()) return
            Thread.sleep(20)
        }
        throw AssertionError("Never: $what")
    }

    private fun ask(ask: Ask): ByteArray {
        val answer = app.scope.async { app.watch.answer(ask) }
        await("an answer to $ask") { answer.isCompleted }
        return runBlocking { answer.await() }
    }

    private fun report(at: Long, vararg places: Place, speed: Float? = null) = runBlocking {
        app.wire.put(Paths.REPORT, Report(app.settings.phoneId, at, places.toList(), speed).toBytes())
    }

    private fun episode(id: Long) = runBlocking { dao.episode(id).first()!!.episode }

    private fun queue() = runBlocking { dao.queue().first() }.map { it.episode.title }

    @Test fun `without a watch it says nothing`() {
        repeat(50) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(10) }
        assertNull(told<Library>(Paths.LIBRARY))
    }

    @Test fun `the watch hears about the queue, new episodes and shows, and where to get what it may keep`() {
        app.settings.watchEpisodes.set(1)
        runBlocking { ids.forEach { dao.addToQueue(it) } }
        app.wire.peer.value = Peer.NEAR
        await("a queue of three") { told<Library>(Paths.LIBRARY)?.queue?.size == 3 }
        val library = told<Library>(Paths.LIBRARY)!!
        assertEquals(listOf("A", "B", "C"), library.queue.map { it.title })
        assertEquals(listOf(true, true, false), library.queue.map { it.audioUrl != null })
        assertEquals(3, library.thisWeek)
        assertEquals(listOf(WatchShow(1, "Tides", 3)), library.shows)
        assertEquals(1, library.keep)
        app.settings.keepOnWatch.set(false)
        await("keeping nothing") { told<Library>(Paths.LIBRARY)?.keep == 0 }
    }

    @Test fun `the watch plays, seeks, pauses and queues on the phone`() {
        app.wire.peer.value = Peer.NEAR
        ask(Ask.Look)
        ask(Ask.Play(ids[0]))
        await("playing") { told<Now>(Paths.NOW)?.playing == true }
        assertEquals("A", told<Now>(Paths.NOW)!!.episode.title)
        ask(Ask.Pause)
        await("paused") { told<Now>(Paths.NOW)?.playing == false }
        ask(Ask.Seek(ids[0], 600_000))
        await("ten minutes in") { told<Now>(Paths.NOW)?.positionMs == 600_000L }
        ask(Ask.Speed(1.5f))
        ask(Ask.Sleep(10))
        await("the sleep timer") { told<Now>(Paths.NOW)?.run { speed == 1.5f && sleepAt != null } == true }
        ask(Ask.Queue(ids[1], true))
        await("one in the queue") { queue() == listOf("B") }
        assertEquals(listOf("A", "B", "C"), ask(Ask.Episodes(1)).read<List<WatchEpisode>>()!!.map { it.title })
    }

    @Test fun `the watch skips ads that the phone found`() {
        // Without a file, the app takes the download off the list when it starts.
        File(app.noBackupFilesDir, "episodes").apply { mkdirs() }.resolve("${ids[0]}").writeText("audio")
        runBlocking {
            // Downloaded just now, because the app deletes old ones when it starts.
            val now = System.currentTimeMillis()
            dao.saveDownloads(listOf(Download(ids[0], DownloadState.DONE, addedAt = now, finishedAt = now, ads = listOf(AdBreak(60_000, 120_000)))))
            dao.saveProgress(ids[0], 70_000, 5)
        }
        app.wire.peer.value = Peer.NEAR
        ask(Ask.Look)
        ask(Ask.Play(ids[0]))
        ask(Ask.Pause)
        await("the ads") { told<Now>(Paths.NOW)?.ads?.isNotEmpty() == true }
        ask(Ask.SkipAds)
        await("past the ads") { app.playback.state.value.positionMs == 120_000L }
    }

    @Test fun `places from the watch count if they are newer`() {
        runBlocking {
            ids.forEach { dao.addToQueue(it) }
            dao.saveProgress(ids[0], 1_000, 100)
            dao.saveProgress(ids[1], 1_000, 300)
        }
        report(
            200, Place(ids[0], 5_000, 200, durationMs = 9_000), Place(ids[1], 5_000, 200), Place(ids[2], 0, 200, finished = true), speed = 1.8f,
        )
        app.wire.peer.value = Peer.NEAR
        await("all of it") { app.settings.watchSeen.value == 200L }
        assertEquals(5_000, episode(ids[0]).positionMs)
        assertEquals(9_000L, episode(ids[0]).durationMs)
        assertEquals(1_000, episode(ids[1]).positionMs)
        assertTrue(episode(ids[2]).played)
        assertEquals(listOf("A", "B"), queue())
        assertEquals(1.8f, app.settings.speed.value)
        await("the watch knows") { told<Library>(Paths.LIBRARY)?.run { seen == 200L && queue.first().positionMs == 5_000L } == true }
        // The phone went on since. The same report must not take that back.
        runBlocking { dao.saveProgress(ids[0], 8_000, 150) }
        report(200, Place(ids[0], 5_000, 200))
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(10) }
        assertEquals(8_000, episode(ids[0]).positionMs)
    }

    @Test fun `a report made for another phone is left alone`() {
        runBlocking { app.wire.put(Paths.REPORT, Report("another", 200, listOf(Place(ids[0], 5_000, 200))).toBytes()) }
        app.wire.peer.value = Peer.NEAR
        await("a library") { told<Library>(Paths.LIBRARY) != null }
        assertEquals(0, episode(ids[0]).positionMs)
    }
}
