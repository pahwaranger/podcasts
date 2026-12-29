package io.github.pahwaranger.podcasts.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** When the player opened the saved copy it plays, or null if it streams. Travels with the episode to the screens. */
@get:OptIn(UnstableApi::class)
val MediaItem.openedAt: Long?
    get() = mediaMetadata.extras?.getLong(OPENED_AT)?.takeIf { it > 0 }

/** For the extras of an episode that plays from a saved copy opened now. */
fun openedNow() = Bundle().apply { putLong(OPENED_AT, System.currentTimeMillis()) }

private const val OPENED_AT = "opened_at"

/** Talks to the app's own playback [service]. Everything runs on [scope], which must use the main thread. */
class ServicePlayback(
    private val context: Context,
    private val scope: CoroutineScope,
    private val service: Class<*>,
    /** False to leave the service off until something plays, or until it calls [follow] itself. */
    connected: Boolean = true,
    /** Saves the place in an episode that isn't loaded. */
    private val record: suspend (episodeId: Long, positionMs: Long) -> Unit,
) : Playback {
    private val _state = MutableStateFlow(PlaybackState())
    override val state: StateFlow<PlaybackState> = _state

    private val connecting = Mutex()
    private var controller: MediaController? = null

    init {
        // Audio may already be playing from before the screens were opened.
        if (connected) follow()
    }

    /** Keeps [state] in step with the service from now on. */
    fun follow() = withPlayer { publish(it) }

    override fun play(episodeId: Long) = withPlayer { player ->
        if (player.currentMediaItem?.mediaId != episodeId.toString() || player.playbackState == Player.STATE_ENDED) {
            player.setMediaItem(MediaItem.Builder().setMediaId(episodeId.toString()).build())
        }
        player.prepare()
        player.play()
    }

    override fun pause() = withPlayer { it.pause() }

    override fun seekTo(episodeId: Long, positionMs: Long) = withPlayer { player ->
        if (player.currentMediaItem?.mediaId == episodeId.toString()) {
            player.seekTo(positionMs)
            publish(player)
        } else {
            scope.launch { record(episodeId, positionMs) }
        }
    }

    override fun unload(episodeId: Long) {
        if (state.value.episodeId != episodeId) return
        withPlayer { player ->
            if (player.currentMediaItem?.mediaId == episodeId.toString()) {
                player.stop()
                player.clearMediaItems()
            }
        }
    }

    private fun withPlayer(action: (Player) -> Unit) {
        scope.launch { action(connect()) }
    }

    private suspend fun connect(): MediaController = connecting.withLock {
        controller?.takeIf { it.isConnected } ?: run {
            val token = SessionToken(context, ComponentName(context, service))
            MediaController.Builder(context, token).buildAsync().await().also { new ->
                controller = new
                new.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) = publish(player)
                })
                scope.launch {
                    while (isActive && new.isConnected) {
                        if (new.isPlaying) publish(new)
                        delay(500)
                    }
                }
            }
        }
    }

    private fun publish(player: Player) {
        val id = player.currentMediaItem?.mediaId?.toLongOrNull()
        val ended = player.playbackState == Player.STATE_ENDED
        _state.value = if (id == null || ended) {
            PlaybackState()
        } else {
            PlaybackState(
                episodeId = id,
                playing = player.playWhenReady && player.playbackState != Player.STATE_IDLE,
                positionMs = player.currentPosition,
                durationMs = player.duration.takeIf { it != C.TIME_UNSET },
                failed = player.playerError != null,
                openedAt = player.currentMediaItem?.openedAt,
                loadedMs = player.bufferedPosition,
            )
        }
    }
}
