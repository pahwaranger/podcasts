package io.github.pahwaranger.podcasts.ui

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.TestApp
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.Show
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class RemoveDownloadTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()

    @Test fun `the bin removes a download that failed or waits, rather than trying it again`() {
        val ids = runBlocking {
            val show = Show(feedUrl = "https://a.com/f", title = "S", author = "", description = "", imageUrl = null)
            val episodes = listOf("A", "B", "C").map { Episode(0, 0, it, it, "", "", "http://localhost:1/$it", 1, 100_000) }
            app.dao.episodesOf(app.dao.addShow(show, episodes).id).map { it.id }
        }
        val states = listOf(DownloadState.FAILED, DownloadState.NO_SPACE, DownloadState.WAITING)
        runBlocking { app.dao.saveDownloads(ids.zip(states) { id, state -> Download(id, state, addedAt = 1) }) }
        val model = PodcastsViewModel(app.dao, app.repository, app.playback, app.downloads, app.settings, app.progress, app.sleepTimer, app.watch.hasWatch, app.casting)

        ids.forEach(model::removeDownload)

        fun left() = runBlocking { app.dao.downloads().first() }
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (left().isEmpty()) return
            Thread.sleep(20)
        }
        assertEquals(emptyList<Any>(), left())
    }
}
