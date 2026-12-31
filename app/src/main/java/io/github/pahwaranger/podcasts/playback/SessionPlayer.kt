package io.github.pahwaranger.podcasts.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * The player as cars, headphones and the lock screen see it.
 *
 * The real player holds only the episode that is playing. This one lists the queue after it, so that a car can show it.
 * Next and previous skip within the episode, because a steering wheel has no other buttons for that.
 * It can't repeat or shuffle. A car can ask for that by itself over Bluetooth, and then an episode would never be over.
 */
@OptIn(UnstableApi::class)
class SessionPlayer(player: Player, private val onPick: (Long) -> Unit) : ForwardingSimpleBasePlayer(player) {
    /** The queue. The episode that is playing may be in it, and is left out. */
    var queue: List<MediaItem> = emptyList()
        set(value) {
            if (field == value) return
            field = value
            invalidateState()
        }

    private var backMs = C.DEFAULT_SEEK_BACK_INCREMENT_MS
    private var forwardMs = C.DEFAULT_SEEK_FORWARD_INCREMENT_MS

    /** How far the skip buttons go. Kept here because a speaker's own can't be changed. */
    fun setSkips(back: Long, forward: Long) {
        backMs = back
        forwardMs = forward
        invalidateState()
    }

    private fun skip(ms: Long) {
        val end = player.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
        player.seekTo((player.currentPosition + ms).coerceIn(0, end))
    }

    private fun upNext(): List<MediaItem> {
        val current = player.currentMediaItem ?: return emptyList()
        return queue.filter { it.mediaId != current.mediaId }
    }

    override fun getState(): State {
        val real = super.getState()
        val able = real.availableCommands.buildUpon()
            .removeAll(Player.COMMAND_SET_REPEAT_MODE, Player.COMMAND_SET_SHUFFLE_MODE).build()
        val state = real.buildUpon().setAvailableCommands(able)
            .setSeekBackIncrementMs(backMs).setSeekForwardIncrementMs(forwardMs).build()
        val playing = state.playlist.singleOrNull() ?: return state
        val commands = state.availableCommands.buildUpon()
            .addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS).build()
        val next = upNext().map { MediaItemData.Builder("next ${it.mediaId}").setMediaItem(it).build() }
        return state.buildUpon().setAvailableCommands(commands).setPlaylist(listOf(playing) + next).build()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_FORWARD -> skip(forwardMs)
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_BACK -> skip(-backMs)
            Player.COMMAND_SEEK_TO_MEDIA_ITEM -> when {
                mediaItemIndex > 0 -> upNext().getOrNull(mediaItemIndex - 1)?.let { onPick(it.mediaId.toLong()) }
                // Choosing the episode that is playing from the list must not start it over.
                positionMs != C.TIME_UNSET -> player.seekTo(positionMs)
            }
            else -> return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        }
        return Futures.immediateVoidFuture()
    }
}
