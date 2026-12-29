package io.github.pahwaranger.podcasts.playback

import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.TestApp
import io.github.pahwaranger.podcasts.data.AdBreak
import io.github.pahwaranger.podcasts.data.AdChoice
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.Show
import java.io.File
import java.time.Duration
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

    @Test fun `ads change the lock screen's button and line, and are skipped from there`() {
        val app = ApplicationProvider.getApplicationContext<TestApp>()
        val id = runBlocking {
            val show = Show(feedUrl = "https://a.com/f", title = "S", author = "", description = "", imageUrl = null)
            val id = dao.episodesOf(dao.addShow(show, listOf(Episode(0, 0, "A", "A", "", "", "http://localhost:1/A", 1, null))).id).single().id
            // The app is still starting, and forgets downloads that are old or have no file.
            File(app.noBackupFilesDir, "episodes/$id").apply { parentFile!!.mkdirs() }.writeText("audio")
            dao.saveDownloads(listOf(Download(id, DownloadState.DONE, addedAt = 1, finishedAt = System.currentTimeMillis(), ads = listOf(AdBreak(60_000, 90_000)))))
            id
        }
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        val session = ReflectionHelpers.getField<MediaSession>(service.get(), "session")
        // Straight to the real player, because the session refuses to seek until the audio has loaded, and here it never does.
        val player = ReflectionHelpers.getField<Player>(service.get(), "player")
        val metadata = MediaMetadata.Builder().setArtist("S").setAlbumTitle("S").setExtras(Bundle().apply { putLong("opened_at", System.currentTimeMillis()) })
        player.setMediaItem(MediaItem.Builder().setMediaId("$id").setUri("http://localhost:1/A").setMediaMetadata(metadata.build()).build())

        fun forward() = session.mediaButtonPreferences.last().displayName.toString()
        fun line() = player.currentMediaItem?.mediaMetadata?.artist.toString()
        fun waitFor(button: String, line: String) {
            repeat(100) {
                shadowOf(Looper.getMainLooper()).idle()
                if (forward() == button && line() == line) return
                Thread.sleep(20)
            }
            assertEquals(button to line, forward() to line())
        }
        waitFor("Forward 30 seconds", "S")
        player.seekTo(70_000)
        waitFor("Skip ads", "S · Ads")
        ReflectionHelpers.callInstanceMethod<Unit>(ReflectionHelpers.getField<Any>(service.get(), "ads"), "skip")
        waitFor("Forward 30 seconds", "S")
        assertEquals(90_000L, player.currentPosition)
        assertEquals(70_000L, app.adSkipper.skipped.value?.fromMs)

        app.settings.ads.set(AdChoice.SKIP)
        player.seekTo(65_000)
        repeat(3) { shadowOf(Looper.getMainLooper()).idle() }
        assertEquals("Stepped back over them", 35_000L, player.currentPosition)
        player.seekTo(61_000)
        waitFor("Forward 30 seconds", "S")
        assertEquals(90_000L, player.currentPosition)
        service.destroy()
    }

    @Test fun `a stream that fails carries on from the download, if there is one by then`() {
        val app = ApplicationProvider.getApplicationContext<TestApp>()
        val id = runBlocking {
            val show = Show(feedUrl = "https://a.com/f", title = "S", author = "", description = "", imageUrl = null)
            dao.episodesOf(dao.addShow(show, listOf(Episode(0, 0, "A", "A", "", "", "http://localhost:1/A", 1, null))).id).single().id
        }
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        val player = ReflectionHelpers.getField<ExoPlayer>(service.get(), "player")
        val file = File(app.noBackupFilesDir, "episodes/$id")
        fun uri() = player.currentMediaItem?.localConfiguration?.uri
        fun waitFor(what: String, happened: () -> Boolean) {
            repeat(200) {
                // Skips the player's pauses between tries.
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
                if (happened()) return
                Thread.sleep(20)
            }
            error("Waited for $what")
        }

        player.setMediaItem(MediaItem.Builder().setMediaId("$id").setUri("http://localhost:1/A").build(), 70_000)
        player.prepare()
        player.play()
        waitFor("the stream to fail") { player.playerError != null }
        assertEquals("Nothing to turn to", "http", uri()?.scheme)

        file.apply { parentFile!!.mkdirs() }.writeText("audio")
        runBlocking { dao.saveDownloads(listOf(Download(id, DownloadState.DONE, addedAt = 1, finishedAt = System.currentTimeMillis(), trimmedMs = 0))) }
        player.prepare()
        waitFor("the download") { uri()?.scheme == "file" }
        assertEquals(file.path, uri()?.path)
        assertEquals(70_000L, player.currentPosition)
        assertEquals(true, player.playWhenReady)
        service.destroy()
    }
}
