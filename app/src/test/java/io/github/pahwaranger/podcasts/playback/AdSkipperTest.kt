package io.github.pahwaranger.podcasts.playback

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.TestApp
import io.github.pahwaranger.podcasts.data.AdBreak
import io.github.pahwaranger.podcasts.data.AdChoice
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.Show
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AdSkipperTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val breaks = listOf(AdBreak(0, 15_000), AdBreak(300_000, 390_000), AdBreak(570_000, 599_700))
    private val length = 600_000L

    private fun TestScope.skipper(choice: AdChoice = AdChoice.SKIP): AdSkipper {
        app.settings.ads.set(choice)
        return AdSkipper(app.dao, app.settings, backgroundScope)
    }

    private fun AdSkipper.at(position: Long, previous: Long? = position - 200) = automatic(1, previous, position, breaks, length)

    @Test fun `skips by itself only if asked to`() = runTest {
        assertNull(skipper(AdChoice.BUTTON).at(300_100))
        assertNull(skipper(AdChoice.PLAY).at(300_100))
        val skipper = skipper()
        assertNull(skipper.at(299_900))
        assertNull(skipper.at(390_000))
        assertEquals(390_000L, skipper.at(300_100))
        assertEquals(SkippedAds(1, breaks[1], 300_000, 390_000), skipper.skipped.value)
        skipper.at(350_000)
        assertEquals("Moved into the middle of them", 350_000L, skipper.skipped.value?.fromMs)
        assertEquals("The first thing", 15_000L, skipper.at(0, previous = null))
    }

    @Test fun `ads that end the episode take it to its very end`() = runTest {
        assertEquals(length, skipper().at(570_100))
        assertEquals(599_700L, skipper().skip(1, 570_100, breaks[2], durationMs = null))
    }

    @Test fun `undo goes back, and lets those ads play`() = runTest {
        val skipper = skipper()
        skipper.at(300_100)
        assertEquals(300_000L, skipper.undo()?.fromMs)
        assertNull(skipper.skipped.value)
        assertNull(skipper.undo())
        assertNull(skipper.at(300_000))
        assertNull(skipper.at(350_000))
        assertNotNull("Other ads", skipper.at(570_100))
        assertNotNull("Another episode", skipper.automatic(2, 300_000, 300_200, breaks, length))
    }

    @Test fun `offers to undo for six seconds`() = runTest {
        val skipper = skipper(AdChoice.BUTTON)
        skipper.skip(1, 300_000, breaks[1], length)
        advanceTimeBy(4_000)
        // Another skip starts the time again.
        skipper.skip(1, 570_000, breaks[2], length)
        advanceTimeBy(5_900)
        assertEquals(570_000L, skipper.skipped.value?.fromMs)
        advanceTimeBy(200)
        assertNull(skipper.skipped.value)
    }

    @Test fun `stepping back from just after the ads passes over them`() = runTest {
        val skipper = skipper()
        assertEquals("4 s of the 10 were after the ads", 294_000L, skipper.at(384_000, previous = 394_000))
        assertNull(skipper.skipped.value)
        assertEquals("Nothing comes before these", 15_000L, skipper.at(10_000, previous = 20_000))
        assertEquals("Dragged from far away", 390_000L, skipper.at(384_000, previous = 500_000))
    }

    @Test fun `knows the ads of the copy that the player opened, and no other`() = runTest {
        val show = Show(feedUrl = "https://a.com/f", title = "S", author = "", description = "", imageUrl = null)
        val id = app.dao.addShow(show, listOf(Episode(0, 0, "a", "a", "", "", "http://localhost:1/a", 1, null))).let { app.dao.episodesOf(it.id).single().id }
        val skipper = skipper(AdChoice.BUTTON)
        assertEquals(emptyList<AdBreak>(), skipper.breaks(id, 100).first())
        app.dao.saveDownloads(listOf(Download(id, DownloadState.DONE, addedAt = 1, finishedAt = 50, ads = breaks)))
        assertEquals(breaks, skipper.breaks(id, 100).first())
        assertEquals("Streams", emptyList<AdBreak>(), skipper.breaks(id, null).first())
        assertEquals("Opened an earlier copy", emptyList<AdBreak>(), skipper.breaks(id, 40).first())
        app.settings.ads.set(AdChoice.PLAY)
        assertEquals(emptyList<AdBreak>(), skipper.breaks(id, 100).first())
    }
}
