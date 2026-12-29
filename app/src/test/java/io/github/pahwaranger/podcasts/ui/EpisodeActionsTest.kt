package io.github.pahwaranger.podcasts.ui

import io.github.pahwaranger.podcasts.data.AdBreak
import io.github.pahwaranger.podcasts.data.AdChoice
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EpisodeActionsTest {
    private val found = listOf(AdBreak(60_000, 90_000))

    private fun marked(ads: List<AdBreak>? = found, state: DownloadState = DownloadState.DONE, choice: AdChoice = AdChoice.BUTTON) =
        EpisodeActions(
            null, emptySet(), mapOf(1L to Download(1, state, addedAt = 1, ads = ads)), emptyMap(), {}, {}, {}, {}, adChoice = choice,
        ).status(1).ads

    @Test fun marksAdsInDownloads() {
        assertEquals(found, marked())
        assertEquals(found, marked(choice = AdChoice.SKIP))
        assertEquals(emptyList<AdBreak>(), marked(emptyList()))
    }

    @Test fun saysNothingBeforeTheSearchOrIfAdsShouldPlay() {
        assertNull(marked(null))
        assertNull(marked(state = DownloadState.WAITING))
        assertNull(marked(choice = AdChoice.PLAY))
    }
}
