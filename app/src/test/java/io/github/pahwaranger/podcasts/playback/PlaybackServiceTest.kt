package io.github.pahwaranger.podcasts.playback

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.TestApp
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.Show
import java.io.File
import java.time.Duration
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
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

    private fun episodes(vararg titles: String) = runBlocking {
        val show = Show(feedUrl = "https://a.com/f", title = "S", author = "", description = "", imageUrl = null)
        val episodes = titles.map { Episode(0, 0, it, it, "", "", "http://localhost:1/$it.m4a", 1, null) }
        dao.episodesOf(dao.addShow(show, episodes).id).sortedBy { it.title }.map { it.id }
    }

    private fun waitFor(what: String, happened: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (happened()) return
            Thread.sleep(20)
        }
        error("Waited for $what")
    }

    @Test fun `a speaker takes over in the same place, and the phone stays quiet when the connection breaks`() {
        val app = ApplicationProvider.getApplicationContext<TestApp>()
        val id = episodes("A").single()
        val file = File(app.noBackupFilesDir, "episodes/$id").apply { parentFile!!.mkdirs() }
        file.writeText("audio")
        app.settings.speed.set(3f)
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        val phone = ReflectionHelpers.getField<ExoPlayer>(service.get(), "player")
        val speaker = ExoPlayer.Builder(app).build()
        fun Player.uri() = currentMediaItem?.localConfiguration?.uri.toString()

        val session = ReflectionHelpers.getField<MediaSession>(service.get(), "session").player
        phone.setMediaItem(
            MediaItem.Builder().setMediaId("$id").setUri("file://${file.path}")
                .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(android.net.Uri.parse("http://localhost:1/A.m4a")).build()).build(),
            70_000,
        )
        session.play()

        app.casting.handOver(HandOver(phone, speaker, toSpeaker = true))
        assertEquals("A speaker can't reach the download", "http://localhost:1/A.m4a", speaker.uri())
        assertEquals("audio/mp4", speaker.currentMediaItem?.localConfiguration?.mimeType)
        assertEquals(70_000L, speaker.currentPosition)
        assertEquals("As fast as a speaker goes", 2f, speaker.playbackParameters.speed)
        assertEquals(true, speaker.playWhenReady)

        speaker.seekTo(90_000)
        app.casting.handOver(HandOver(speaker, phone, toSpeaker = false))
        assertEquals("file://${file.path}", phone.uri())
        assertEquals(90_000L, phone.currentPosition)
        assertEquals(3f, phone.playbackParameters.speed)
        assertEquals("Quiet", false, phone.playWhenReady)

        app.casting.handOver(HandOver(phone, speaker, toSpeaker = true, returning = true))
        assertEquals("Goes on when the speaker is back", true, speaker.playWhenReady)

        app.casting.handOver(HandOver(speaker, phone, toSpeaker = false, ifYouLeft = { it() }))
        assertEquals("Goes on here when you chose to", true, phone.playWhenReady)

        phone.pause()
        app.casting.handOver(HandOver(phone, speaker, toSpeaker = true, returning = true))
        assertEquals("Paused stays paused", false, speaker.playWhenReady)
        speaker.release()
        service.destroy()
    }

    @Test fun `the queue goes on when a speaker reaches the end`() {
        val app = ApplicationProvider.getApplicationContext<TestApp>()
        val (a, b) = episodes("A", "B")
        runBlocking { dao.addToQueue(b) }
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        val player = ReflectionHelpers.getField<ExoPlayer>(service.get(), "player")
        waitFor("the queue") { ReflectionHelpers.getField<List<*>>(service.get(), "queue").isNotEmpty() }
        player.setMediaItem(MediaItem.Builder().setMediaId("$a").setUri("http://localhost:1/A").build())

        app.casting.finished.tryEmit(a)
        waitFor("the next episode") { player.currentMediaItem?.mediaId == "$b" }
        waitFor("A to be played") { runBlocking { dao.episode(a).first()!!.episode.played } }
        service.destroy()
    }

    @Test fun `a speaker gets the copy that was downloaded, which another app would not get`() {
        val app = ApplicationProvider.getApplicationContext<TestApp>()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    if (request.url.encodedPath == "/A.mp3") MockResponse.Builder().code(302).setHeader("Location", "/no-adverts").build()
                    else MockResponse.Builder().setHeader("Content-Type", "audio/mpeg").body("audio").build()
            }
            server.start()
            val address = server.url("/A.mp3").toString()
            val id = runBlocking {
                val show = Show(feedUrl = "https://a.com/f", title = "S", author = "", description = "", imageUrl = null)
                dao.episodesOf(dao.addShow(show, listOf(Episode(0, 0, "A", "A", "", "", address, 1, null))).id).single().id
            }
            File(app.noBackupFilesDir, "episodes/$id").apply { parentFile!!.mkdirs() }.writeText("audio")
            val service = Robolectric.buildService(PlaybackService::class.java).create()
            val phone = ReflectionHelpers.getField<ExoPlayer>(service.get(), "player")
            val speaker = ExoPlayer.Builder(app).build()
            val copies = ReflectionHelpers.getField<Map<Long, String?>>(service.get(), "copies")
            val item = MediaItem.Builder().setMediaId("$id").setUri(address)
                .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(android.net.Uri.parse(address)).build()).build()
            phone.setMediaItem(item, 70_000)

            app.casting.speaker.value = Speaker("Kitchen", connected = false)
            waitFor("the copy") { copies[id] != null }
            app.casting.handOver(HandOver(phone, speaker, toSpeaker = true))
            assertEquals(server.url("/no-adverts").toString(), speaker.currentMediaItem?.localConfiguration?.uri.toString())

            app.casting.speaker.value = Speaker("Kitchen", failed = true)
            waitFor("the copy to be given up") { id in copies && copies[id] == null }
            app.casting.handOver(HandOver(phone, speaker, toSpeaker = true))
            assertEquals("The show's own address", address, speaker.currentMediaItem?.localConfiguration?.uri.toString())
            speaker.release()
            service.destroy()
        }
    }
}
