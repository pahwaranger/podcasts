package io.github.pahwaranger.podcasts.playback

import androidx.media3.common.C
import androidx.media3.common.Player
import io.github.pahwaranger.podcasts.data.AdBreak
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** Follows where the ads are in the episode that plays, and jumps over them if the settings say so. */
class AdWatcher(
    private val player: Player,
    private val scope: CoroutineScope,
    private val jumps: AdJumps,
    /** The ads in an episode, whose saved copy was opened at a time, or null if it streams. */
    private val breaksIn: (episodeId: Long, openedAt: Long?) -> Flow<List<AdBreak>>,
    /** Hears whether ads that can be skipped are playing. */
    private val say: (Boolean) -> Unit,
) : Player.Listener {
    private var item: Pair<Long, Long?>? = null
    private var breaks: List<AdBreak> = emptyList()
    private var finding: Job? = null
    private var ticking: Job? = null
    private var last: Long? = null

    override fun onEvents(player: Player, events: Player.Events) {
        val current = player.currentMediaItem
        val now = current?.mediaId?.toLongOrNull()?.let { it to current.openedAt }
        if (now != item) {
            item = now
            breaks = emptyList()
            last = null
            finding?.cancel()
            finding = now?.let { (id, openedAt) ->
                scope.launch {
                    breaksIn(id, openedAt).collect {
                        breaks = it
                        check()
                    }
                }
            }
        }
        check()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        ticking?.cancel()
        if (isPlaying) ticking = scope.launch {
            while (true) {
                check()
                delay(200)
            }
        }
    }

    fun skip() {
        val (id) = item ?: return
        val position = player.currentPosition
        val ads = breaks.at(position) ?: return
        player.seekTo(jumps.skip(id, position, ads, length()))
    }

    private fun check() {
        val id = item?.first
        if (id == null || player.playbackState == Player.STATE_ENDED) return say(false)
        val position = player.currentPosition
        val target = jumps.automatic(id, last, position, breaks, length())
        last = target ?: position
        if (target != null) player.seekTo(target)
        say(target == null && breaks.at(position) != null)
    }

    private fun length() = player.duration.takeIf { it != C.TIME_UNSET }
}
