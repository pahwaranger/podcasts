package io.github.pahwaranger.podcasts.wear

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.data.AdBreak
import io.github.pahwaranger.podcasts.watch.Ask
import io.github.pahwaranger.podcasts.watch.Library
import io.github.pahwaranger.podcasts.watch.Peer
import java.io.File
import java.time.Duration
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class WatchModelTest {
    private val app = ApplicationProvider.getApplicationContext<TestWatchApp>()
    private val model = app.model
    private val phone = app.wire

    @Before fun meetPhone() {
        phone.tell(sampleLibrary)
        phone.tell(sampleNow)
        settle()
    }

    private fun settle(ms: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** Puts episodes on the watch as if it had charged. */
    private fun save(vararg episodes: io.github.pahwaranger.podcasts.watch.WatchEpisode, ads: List<AdBreak> = emptyList()) {
        val folder = File(app.noBackupFilesDir, "episodes").apply { mkdirs() }
        episodes.forEach { File(folder, "${it.id}").writeText("audio") }
        app.store.saved.set(episodes.map { Saved(it, 1, ads) })
        settle()
    }

    private fun leaveHome() {
        phone.peer.value = Peer.AWAY
        settle()
    }

    @Test fun `it controls the phone, and shows at once what it asked for`() {
        assertTrue(model.now.value!!.playing)
        model.toggle()
        settle()
        assertEquals(listOf<Ask>(Ask.Pause), phone.asked)
        assertFalse(model.now.value!!.playing)
        model.skip(30)
        settle()
        assertEquals(17 * 60_000L + 30_000, model.now.value!!.positionMs)
        model.setSpeed(1.4f)
        settle()
        assertEquals(1.4f, model.now.value!!.speed)
        assertEquals(17 * 60_000L + 30_000, model.now.value!!.positionMs)
        // What the phone says counts more.
        phone.tell(sampleNow.copy(speed = 1.2f))
        settle()
        assertEquals(1.2f, model.now.value!!.speed)
    }

    @Test fun `it goes back to the truth if the phone doesn't answer`() {
        phone.answer = { null }
        model.pause()
        settle()
        assertTrue(model.now.value!!.playing)
    }

    @Test fun `it asks for what plays now and next, waits for the charger, and lets go of the rest`() {
        assertTrue(app.keepJobs.wanted)
        save(keeper, bread, moons)
        phone.tell(sampleLibrary.copy(queue = listOf(bread)))
        settle()
        assertEquals(listOf(1L, 2L), model.saved.value.map { it.episode.id })
        assertFalse(app.keepJobs.wanted)
        phone.tell(sampleLibrary.copy(keep = 0))
        settle()
        assertEquals(emptyList<Saved>(), model.saved.value)
    }

    @Test fun `without the phone it plays what is saved from where the phone was, and tells it later`() {
        save(keeper, bread)
        phone.tell(sampleNow.copy(playing = false))
        leaveHome()
        assertTrue(model.here.value)
        assertEquals("Tides", model.now.value!!.episode.show)
        assertEquals(17 * 60_000L, model.now.value!!.positionMs)
        model.toggle()
        settle()
        assertEquals(1L, app.playback.state.value.episodeId)
        assertTrue(phone.asked.none { it is Ask.Play })
        model.record(1, 30 * 60_000, 74 * 60_000)
        model.tell()
        settle()
        assertEquals(30 * 60_000L, phone.report!!.places.single().positionMs)
        assertEquals(30 * 60_000L, model.placeOf(1))

        // Back home it keeps playing here, and the phone's word on what it has seen clears the list.
        phone.peer.value = Peer.NEAR
        settle()
        assertTrue(model.here.value)
        phone.tell(sampleLibrary.copy(seen = phone.report!!.at))
        settle()
        assertTrue(app.store.report.value.places.isEmpty())
    }

    @Test fun `the phone takes over again when you come home with nothing playing`() {
        save(keeper)
        leaveHome()
        assertTrue(model.here.value)
        phone.peer.value = Peer.NEAR
        settle()
        assertFalse(model.here.value)
    }

    @Test fun `finishing an episode takes it off the queue and names the next one that is here`() {
        save(bread, moons)
        phone.tell(sampleLibrary.copy(queue = listOf(bread, frost, moons)))
        leaveHome()
        assertEquals(3L, model.nextAfter(2))
        model.finish(2)
        settle()
        assertEquals(listOf(4L, 3L), model.library.value!!.queue.map { it.id })
        assertTrue(phone.report!!.places.single().finished)
        phone.tell(sampleLibrary.copy(queue = listOf(bread, moons), playNext = false))
        settle()
        assertNull(model.nextAfter(2))
    }

    @Test fun `it waits for headphones`() {
        save(bread)
        leaveHome()
        app.headphones.value = false
        settle()
        model.play(2)
        settle()
        assertNull(app.playback.state.value.episodeId)
        assertEquals(2L, model.waiting.value)
        app.headphones.value = true
        settle()
        assertNull("The Bluetooth settings are still in front", app.playback.state.value.episodeId)
        val looking = app.scope.launch { model.look() }
        settle()
        looking.cancel()
        assertEquals(2L, app.playback.state.value.episodeId)
        assertNull(model.waiting.value)
    }

    @Test fun `moving to the watch pauses the phone, and moving back plays on there`() {
        save(keeper)
        model.moveTo(watch = true)
        settle()
        assertTrue(Ask.Pause in phone.asked)
        assertTrue(app.playback.state.value.playing)
        app.playback.seekTo(1, 40 * 60_000)
        settle()
        model.moveTo(watch = false)
        settle()
        val play = phone.asked.last() as Ask.Play
        assertEquals(1L, play.id)
        assertEquals(40 * 60_000.0, play.from!!.positionMs.toDouble(), 1_000.0)
        assertFalse(app.playback.state.value.playing)
        assertFalse(model.here.value)
    }

    @Test fun `choices made on the watch reach the phone later`() {
        save(keeper)
        leaveHome()
        model.setSpeed(1.6f)
        model.setTrimSilence(true)
        settle()
        assertEquals(1.6f, model.library.value!!.speed)
        assertEquals(1.6f, phone.report!!.speed)
        assertEquals(true, phone.report!!.trimSilence)
    }

    @Test fun `another phone starts from nothing`() {
        save(keeper)
        leaveHome()
        model.record(1, 5_000, null)
        settle()
        phone.tell(Library(phone = "new"))
        settle()
        assertTrue(app.store.report.value.places.isEmpty())
        assertEquals("new", app.store.report.value.phone)
    }

    @Test fun `ads in the saved copy can be skipped`() {
        save(keeper, ads = listOf(AdBreak(60_000, 120_000)))
        leaveHome()
        model.play(1)
        app.playback.state.value = app.playback.state.value.copy(positionMs = 61_000, openedAt = 5)
        settle()
        model.skipAds()
        settle()
        assertEquals(120_000L, app.playback.state.value.positionMs)
    }
}
