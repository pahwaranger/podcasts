package io.github.pahwaranger.podcasts.playback

import io.github.pahwaranger.podcasts.Settings
import io.github.pahwaranger.podcasts.data.AdBreak
import io.github.pahwaranger.podcasts.data.AdChoice
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.PodcastDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf

/** Knows where the ads are in downloaded episodes, and gets past them. */
class AdSkipper(private val dao: PodcastDao, private val settings: Settings, scope: CoroutineScope) :
    AdJumps(scope, { settings.ads.value }) {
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
}
