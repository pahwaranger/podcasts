package io.github.pahwaranger.podcasts.playback

import kotlinx.coroutines.flow.StateFlow

const val SKIP_BACK_MS = 10_000L
const val SKIP_FORWARD_MS = 30_000L

data class PlaybackState(
    /** The episode loaded in the player, or null when nothing has been played since the app started. */
    val episodeId: Long? = null,
    /** True from the moment you press play, including while audio is still loading. */
    val playing: Boolean = false,
    val positionMs: Long = 0,
    /** Null until the player has read the audio. */
    val durationMs: Long? = null,
    val failed: Boolean = false,
)

/** What the screens can ask of the player. Tests swap in a version that makes no sound. */
interface Playback {
    val state: StateFlow<PlaybackState>

    /** Plays an episode from where you left off. */
    fun play(episodeId: Long)
    fun pause()

    /** Moves within an episode. If it isn't loaded, its saved place changes and nothing starts playing. */
    fun seekTo(episodeId: Long, positionMs: Long)
}
