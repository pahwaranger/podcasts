package io.github.pahwaranger.podcasts.ui

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.TestApp
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.Show
import io.github.pahwaranger.podcasts.playback.PlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class NowPlayingTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()

    @Test fun `the bar shows what has loaded, then the download as it grows, then all of it`() {
        val id = runBlocking {
            val show = Show(feedUrl = "https://a.com/f", title = "S", author = "", description = "", imageUrl = null)
            app.dao.episodesOf(app.dao.addShow(show, listOf(Episode(0, 0, "A", "A", "", "", "http://localhost:1/A", 1, 100_000))).id).single().id
        }
        val model = PodcastsViewModel(app.dao, app.repository, app.playback, app.downloads, app.settings, app.progress, app.sleepTimer, app.adSkipper, app.watch.hasWatch)
        val watching = CoroutineScope(Dispatchers.Main.immediate)
        watching.launch { model.nowPlaying.collect {} }
        fun waitFor(onPhone: Float) {
            repeat(200) {
                shadowOf(Looper.getMainLooper()).idle()
                if (model.nowPlaying.value?.onPhone == onPhone) return
                Thread.sleep(20)
            }
            assertEquals(onPhone, model.nowPlaying.value?.onPhone)
        }
        fun save(download: Download) = runBlocking { app.dao.saveDownloads(listOf(download)) }

        app.playback.state.value = PlaybackState(id, positionMs = 10_000, durationMs = 100_000, loadedMs = 25_000)
        waitFor(0.25f)
        save(Download(id, addedAt = 1))
        app.downloads.progress.value = mapOf(id to 0.1f)
        shadowOf(Looper.getMainLooper()).idle()
        waitFor(0.25f)
        app.downloads.progress.value = mapOf(id to 0.6f)
        waitFor(0.6f)
        save(Download(id, DownloadState.DONE, addedAt = 1, finishedAt = 2, trimmedMs = 0))
        app.downloads.progress.value = emptyMap()
        waitFor(1f)
        runBlocking { app.dao.deleteDownloads(listOf(id)) }
        waitFor(0.25f)
        app.playback.state.value = PlaybackState(id, positionMs = 10_000, durationMs = null, loadedMs = 50_000)
        waitFor(0.5f)
        watching.cancel()
    }
}
