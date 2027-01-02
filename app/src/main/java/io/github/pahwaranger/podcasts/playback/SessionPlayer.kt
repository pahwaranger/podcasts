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
 * The real player holds only the episode that is playing. This one lists the queue around it, so that a car can show it. An
 * episode that isn't queued comes before the queue.
 * Next and previous skip within the episode, because a steering wheel has no other buttons for that.
 * It can't repeat or shuffle. A car can ask for that by itself over Bluetooth, and then an episode would never be over.
 */
@OptIn(UnstableApi::class)
class SessionPlayer(player: Player, private val onPick: (Long) -> Unit) : ForwardingSimpleBasePlayer(player) {
    /** The queue, in order. The episode that is playing may be anywhere in it, or not at all. */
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

    /** Where the episode that is playing is in the queue, or -1. */
    private fun placeInQueue() = player.currentMediaItem.let { current -> queue.indexOfFirst { it.mediaId == current?.mediaId } }

    override fun getState(): State {
        val real = super.getState()
        val able = real.availableCommands.buildUpon()
            .removeAll(Player.COMMAND_SET_REPEAT_MODE, Player.COMMAND_SET_SHUFFLE_MODE).build()
        val state = real.buildUpon().setAvailableCommands(able)
            .setSeekBackIncrementMs(backMs).setSeekForwardIncrementMs(forwardMs).build()
        val playing = state.playlist.singleOrNull() ?: return state
        val commands = state.availableCommands.buildUpon()
            .addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS).build()
        val place = placeInQueue()
        val rows = queue.mapIndexed { i, it -> if (i == place) playing else MediaItemData.Builder("queued ${it.mediaId}").setMediaItem(it).build() }
        return state.buildUpon().setAvailableCommands(commands).setPlaylist(if (place < 0) listOf(playing) + rows else rows)
            .setCurrentMediaItemIndex(place.coerceAtLeast(0)).build()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_FORWARD -> skip(forwardMs)
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_BACK -> skip(-backMs)
            Player.COMMAND_SEEK_TO_MEDIA_ITEM -> {
                val place = placeInQueue()
                when {
                    mediaItemIndex != place.coerceAtLeast(0) ->
                        queue.getOrNull(if (place < 0) mediaItemIndex - 1 else mediaItemIndex)?.let { onPick(it.mediaId.toLong()) }
                    // Choosing the episode that is playing from the list must not start it over.
                    positionMs != C.TIME_UNSET -> player.seekTo(positionMs)
                }
            }
            else -> return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        }
        return Futures.immediateVoidFuture()
    }
}
