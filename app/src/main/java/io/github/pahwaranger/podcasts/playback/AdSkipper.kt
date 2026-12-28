package io.github.pahwaranger.podcasts.playback

import io.github.pahwaranger.podcasts.AdChoice
import io.github.pahwaranger.podcasts.Settings
import io.github.pahwaranger.podcasts.data.AdBreak
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.PodcastDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** Ads that were just skipped, which can be undone. */
data class SkippedAds(val episodeId: Long, val ads: AdBreak, val fromMs: Long, val toMs: Long)

/** The ads playing at [positionMs], if any. */
fun List<AdBreak>.at(positionMs: Long): AdBreak? = firstOrNull { positionMs in it.startMs until it.endMs }

/** Says where to go to get past the ads in downloaded episodes. The player and the screens share it, and do the moving. */
class AdSkipper(private val dao: PodcastDao, private val settings: Settings, private val scope: CoroutineScope) {
    private val _skipped = MutableStateFlow<SkippedAds?>(null)

    /** The last skip, for as long as undoing it is offered. */
    val skipped: StateFlow<SkippedAds?> = _skipped
    private var hiding: Job? = null

    /** The episode and start of ads that play after all, because skipping them was undone. */
    @Volatile private var wanted: Pair<Long, Long>? = null

    /**
     * The ads to show for an episode, which is none if the settings say to play them. [openedAt] is when the player
     * opened its downloaded copy, or null if it streams. A copy that arrived later can have its ads in other places.
     */
    fun breaks(episodeId: Long, openedAt: Long?): Flow<List<AdBreak>> {
        if (openedAt == null) return flowOf(emptyList())
        return combine(dao.download(episodeId), settings.ads.flow) { download, choice ->
            val arrived = download?.finishedAt ?: 0
            if (choice == AdChoice.PLAY || download?.state != DownloadState.DONE || arrived > openedAt) emptyList() else download.ads.orEmpty()
        }.distinctUntilChanged()
    }

    /** Notes the skip and returns the place to carry on from. */
    fun skip(episodeId: Long, positionMs: Long, ads: AdBreak, durationMs: Long?): Long {
        // Ads that go on to the end take the episode with them, even if its length is slightly off.
        val target = if (durationMs != null && durationMs - ads.endMs < ALMOST_OVER_MS) durationMs else ads.endMs
        val skip = SkippedAds(episodeId, ads, positionMs, target)
        _skipped.value = skip
        hiding?.cancel()
        hiding = scope.launch {
            delay(UNDO_MS)
            _skipped.compareAndSet(skip, null)
        }
        return target
    }

    /**
     * Where to jump to if the settings say to skip ads and [positionMs] is in some, and otherwise null. [previousMs] is
     * where the episode was just before.
     */
    fun automatic(episodeId: Long, previousMs: Long?, positionMs: Long, breaks: List<AdBreak>, durationMs: Long?): Long? {
        val ads = breaks.at(positionMs) ?: return null
        if (settings.ads.value != AdChoice.SKIP || wanted == episodeId to ads.startMs) return null
        if (previousMs != null && previousMs - positionMs <= LONGEST_STEP_MS && previousMs >= ads.endMs) {
            // A step back from just after the ads. It goes on before them, or else nobody could get past them that way.
            val before = ads.startMs - (ads.endMs - positionMs)
            return if (before >= 0 && breaks.at(before) == null) before else ads.endMs
        }
        // The player notices ads a moment after they start. That moment counts as skipped too, and undoing goes back to it.
        val from = if (positionMs - ads.startMs < JUST_STARTED_MS) ads.startMs else positionMs
        return skip(episodeId, from, ads, durationMs)
    }

    /** Takes back the last skip and returns it, to go back to where it started. Those ads then play. */
    fun undo(): SkippedAds? = _skipped.value?.also { skip ->
        wanted = skip.episodeId to skip.ads.startMs
        dismiss()
    }

    /** Stops offering to undo. */
    fun dismiss() {
        hiding?.cancel()
        _skipped.value = null
    }

    private companion object {
        const val UNDO_MS = 6_000L
        const val ALMOST_OVER_MS = 1_000L
        const val JUST_STARTED_MS = 1_000L

        /** The longest that the skip back button goes. */
        const val LONGEST_STEP_MS = 30_000L
    }
}
