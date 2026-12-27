package io.github.pahwaranger.podcasts.playback

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.TestApp
import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.Show
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers

/** The real service and player, which never get as far as sound here. */
@RunWith(AndroidJUnit4::class)
class PlaybackServiceTest {
    private val dao = ApplicationProvider.getApplicationContext<TestApp>().dao

    private fun history() = runBlocking { dao.history(0).first() }.map { it.episode.title }

    /** Saving runs on other threads, so this gives it time. */
    private fun waitForHistory(vararg titles: String) {
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            if (history() == titles.toList()) return
            Thread.sleep(20)
        }
        assertEquals(titles.toList(), history())
    }

    @Test fun `an episode paused while it loads is in the history, and stays the one to resume`() {
        val ids = runBlocking {
            val episodes = listOf("A", "B").map { Episode(0, 0, it, it, "", "", "http://localhost:1/$it", 1, null) }
            val show = Show(feedUrl = "https://a.com/f", title = "S", author = "", description = "", imageUrl = null)
            dao.episodesOf(dao.addShow(show, episodes).id).sortedBy { it.title }.map { it.id }
        }
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        val player: Player = ReflectionHelpers.getField<MediaSession>(service.get(), "session").player
        fun load(id: Long) = player.setMediaItem(MediaItem.Builder().setMediaId("$id").setUri("http://localhost:1/$id").build())

        load(ids[0])
        player.play()
        load(ids[1])
        waitForHistory("A")
        player.pause()
        waitForHistory("B", "A")
        service.destroy()
    }
}
