package io.github.pahwaranger.podcasts.playback

import kotlinx.coroutines.flow.StateFlow

data class PlaybackState(
    /** The episode loaded in the player, or null when nothing has been played since the app started. */
    val episodeId: Long? = null,
    /** True from the moment you press play, including while audio is still loading. */
    val playing: Boolean = false,
    val positionMs: Long = 0,
    /** Null until the player has read the audio. */
    val durationMs: Long? = null,
    val failed: Boolean = false,
    /** When the player opened the downloaded copy that it plays, or null if it streams. */
    val openedAt: Long? = null,
    /** How far into the episode the audio has loaded. */
    val loadedMs: Long = 0,
)

/** What the screens can ask of the player. Tests swap in a version that makes no sound. */
interface Playback {
    val state: StateFlow<PlaybackState>

    /** Plays an episode from where you left off. */
    fun play(episodeId: Long)
    fun pause()

    /** Moves within an episode. If it isn't loaded, its saved place changes and nothing starts playing. */
    fun seekTo(episodeId: Long, positionMs: Long)

    /** Takes the episode out of the player, if it is the one loaded. */
    fun unload(episodeId: Long)
}
