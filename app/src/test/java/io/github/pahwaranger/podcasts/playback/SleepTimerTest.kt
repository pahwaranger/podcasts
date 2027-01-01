package io.github.pahwaranger.podcasts.playback

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerTest {
    private class Player : Playback {
        override val state = MutableStateFlow(PlaybackState(1, playing = true))
        override fun play(episodeId: Long, fromMs: Long?) { state.value = PlaybackState(episodeId, playing = true) }
        override fun pause() { state.value = state.value.copy(playing = false) }
        override fun seekTo(episodeId: Long, positionMs: Long) = Unit
        override fun unload(episodeId: Long) = Unit
    }

    private val player = Player()

    /** How long the phone was asleep, when waiting stands still but the clock doesn't. */
    private var asleep = 0L
    private val TestScope.timer get() = SleepTimer(player, backgroundScope) { currentTime + asleep }

    @Test fun `pauses when the time is up`() = runTest {
        val timer = timer
        timer.start(30)
        advanceTimeBy(30 * 60_000L)
        assertTrue(player.state.value.playing)
        runCurrent()
        assertFalse(player.state.value.playing)
        assertEquals(null, timer.state.value)
    }

    @Test fun `starting again replaces the time, and turning it off lets playing go on`() = runTest {
        val timer = timer
        timer.start(5)
        timer.start(10)
        advanceTimeBy(6 * 60_000L)
        assertTrue(player.state.value.playing)
        timer.cancel()
        advanceTimeBy(60 * 60_000L)
        assertTrue(player.state.value.playing)
    }

    @Test fun `an old timer doesn't cut short what you play the next day`() = runTest {
        val timer = timer
        timer.start(30)
        advanceTimeBy(60_000)
        player.pause()
        runCurrent()
        asleep = 8 * 3_600_000L
        player.play(1)
        runCurrent()
        assertEquals(null, timer.state.value)
        advanceTimeBy(60 * 60_000L)
        assertTrue(player.state.value.playing)
    }

    @Test fun `the end of an episode counts once, and only when asked for`() = runTest {
        val timer = timer
        assertFalse(timer.stopsHere())
        timer.start(30)
        assertFalse(timer.stopsHere())
        timer.startUntilEndOfEpisode()
        assertTrue(timer.stopsHere())
        assertFalse(timer.stopsHere())
        advanceTimeBy(60 * 60_000L)
        assertTrue(player.state.value.playing)
    }
}
