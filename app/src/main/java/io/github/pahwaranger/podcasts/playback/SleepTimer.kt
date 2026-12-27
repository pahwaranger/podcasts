package io.github.pahwaranger.podcasts.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** When to stop playing. */
sealed interface Sleep {
    /** [at] is on the clock that [SleepTimer] was given. */
    data class After(val at: Long) : Sleep
    data object EndOfEpisode : Sleep
}

/** Pauses after a while, or keeps the next episode from starting. */
class SleepTimer(
    private val playback: Playback,
    private val scope: CoroutineScope,
    /** Counts milliseconds, also while the phone sleeps. */
    val clock: () -> Long,
) {
    private val _state = MutableStateFlow<Sleep?>(null)
    val state: StateFlow<Sleep?> = _state
    private var waiting: Job? = null

    fun start(minutes: Int) {
        cancel()
        val sleep = Sleep.After(clock() + minutes * 60_000L)
        _state.value = sleep
        waiting = scope.launch {
            launch {
                // The wait below stands still while the phone is asleep, so an old timer can outlive its time.
                playback.state.map { it.playing }.distinctUntilChanged().filter { it }.collect {
                    if (clock() >= sleep.at) cancel()
                }
            }
            delay(sleep.at - clock())
            _state.value = null
            if (playback.state.value.playing) playback.pause()
            cancel()
        }
    }

    fun startUntilEndOfEpisode() {
        cancel()
        _state.value = Sleep.EndOfEpisode
    }

    fun cancel() {
        _state.value = null
        waiting?.cancel()
        waiting = null
    }

    /** An episode ended. Returns true if playing should stop there. */
    fun stopsHere(): Boolean = (_state.value == Sleep.EndOfEpisode).also { if (it) cancel() }
}
