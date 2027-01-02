package io.github.pahwaranger.podcasts.playback

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.MatrixCursor
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.test.FakeImageLoaderEngine
import com.google.common.util.concurrent.ListenableFuture
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.TestApp
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.Show
import java.io.File
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers

/** Asks the real service for what Android Auto asks it for. */
@RunWith(AndroidJUnit4::class)
class CarTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val dao = app.dao
    private val service = Robolectric.buildService(PlaybackService::class.java).create()
    private val session: MediaSession = ReflectionHelpers.getField(service.get(), "session")
    private val changed = mutableListOf<String>()
    private val car: MediaBrowser = MediaBrowser.Builder(app, session.token).setListener(
        object : MediaBrowser.Listener {
            override fun onChildrenChanged(
                browser: MediaBrowser, parentId: String, itemCount: Int,
                params: LibraryParams?,
            ) { changed += parentId }
        },
    ).buildAsync().result()

    @After fun close() {
        car.release()
        service.destroy()
    }

    /** The answer comes over the main thread, which this keeps going. */
    private fun <T> ListenableFuture<T>.result(): T {
        waitFor { isDone }
        return get()
    }

    private fun waitFor(what: () -> Boolean) {
        repeat(250) {
            shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS)
            if (what()) return
            Thread.sleep(20)
        }
        assertTrue("Waited too long", what())
    }

    private val minute = 60_000L

    /** Titles A, B and so on, the first one newest. */
    private fun subscribe(show: String, vararg titles: String): Map<String, Long> = runBlocking {
        val now = System.currentTimeMillis()
        val episodes = titles.mapIndexed { i, it ->
            Episode(0, 0, it, it, "", "", "http://localhost:1/$it", now - (i + 1) * 60 * minute, 60 * minute)
        }
        val feed = Show(feedUrl = "https://a.com/$show", title = show, author = "", description = "", imageUrl = null)
        dao.episodesOf(dao.addShow(feed, episodes).id).associate { it.title to it.id }
    }

    /** With a file, and recent, because the app starts by forgetting other downloads. */
    private fun download(id: Long) = runBlocking {
        val now = System.currentTimeMillis()
        File(app.noBackupFilesDir, "episodes").apply { mkdirs() }.resolve("$id").writeText("audio")
        dao.saveDownloads(listOf(Download(id, DownloadState.DONE, addedAt = now, finishedAt = now)))
    }

    private fun list(parent: String) = car.getChildren(parent, 0, Int.MAX_VALUE, null).result().value!!

    private val MediaItem.title get() = mediaMetadata.title.toString()
    private val MediaItem.about get() = mediaMetadata.subtitle?.toString()
    private val MediaItem.group get() = mediaMetadata.extras!!.getString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE)

    /** Those that aren't Android's own. */
    private fun buttons() = session.mediaButtonPreferences.mapNotNull { it.sessionCommand?.customAction }

    private val auto by lazy { Robolectric.buildContentProvider(AndroidAuto::class.java).create("androidx.car.app.connection").get() }

    private fun connect(state: Int) {
        auto.state = state
        app.sendBroadcast(Intent("androidx.car.app.connection.action.CAR_CONNECTION_UPDATED"))
    }

    private fun playing() = car.currentMediaItem?.mediaId?.toLongOrNull()

    private fun play(id: Long) {
        car.setMediaItem(MediaItem.Builder().setMediaId("$id").build())
        car.prepare()
        waitFor { playing() == id && session.player.currentMediaItem?.mediaId == "$id" }
    }

    @Test fun `the car shows four tabs, and no search`() {
        val root = car.getLibraryRoot(null).result().value!!
        assertEquals(listOf("Home", "Queue", "Shows", "Downloads"), list(root.mediaId).map { it.title })
        assertFalse(car.isSessionCommandAvailable(SessionCommand.COMMAND_CODE_LIBRARY_SEARCH))
    }

    @Test fun `Home lists what you started, then the rest, without what you played`() {
        val ids = subscribe("S", "A", "B", "C")
        runBlocking {
            dao.saveProgress(ids.getValue("B"), 15 * minute, 1)
            dao.markFinished(ids.getValue("C"), 2)
        }
        val home = list(CarLibrary.HOME)
        assertEquals(listOf("B" to "Continue listening", "A" to "New episodes"), home.map { it.title to it.group })
        assertEquals(listOf("S • 45 min left", "S • 1 hr"), home.map { it.about })
        assertEquals(0.25, home[0].mediaMetadata.extras!!.getDouble(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE), 0.001)
    }

    @Test fun `with no shows, the car says where to get them`() {
        for (tab in listOf(CarLibrary.HOME, CarLibrary.SHOWS)) assertEquals(listOf("No shows yet"), list(tab).map { it.title })
        assertEquals(listOf("No downloads"), list(CarLibrary.DOWNLOADS).map { it.title })
    }

    @Test fun `a show says how much is new, and lists all its episodes`() {
        val ids = subscribe("S", "A", "B")
        runBlocking { dao.markFinished(ids.getValue("B"), 1) }
        val show = list(CarLibrary.SHOWS).single()
        assertEquals("S" to "1 new", show.title to show.about)
        val episodes = list(show.mediaId)
        assertEquals(listOf("A" to "1 hour ago • 1 hr", "B" to "2 hours ago • 1 hr"), episodes.map { it.title to it.about })
        assertEquals(
            MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED,
            episodes[1].mediaMetadata.extras!!.getInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS),
        )
    }

    @Test fun `Downloads lists only what has finished downloading`() {
        val ids = subscribe("S", "A", "B")
        download(ids.getValue("A"))
        runBlocking { dao.saveDownloads(listOf(Download(ids.getValue("B"), DownloadState.FAILED, addedAt = System.currentTimeMillis()))) }
        val row = list(CarLibrary.DOWNLOADS).single()
        assertEquals("A" to "On your phone", row.title to row.group)
        assertTrue(row.mediaMetadata.extras!!.containsKey(MediaConstants.EXTRAS_KEY_DOWNLOAD_STATUS))
    }

    @Test fun `a list that the car shows is loaded again when it changes, but not as you listen`() {
        val ids = subscribe("S", "A", "B")
        runBlocking { dao.saveProgress(ids.getValue("A"), minute, 1) }
        car.subscribe(CarLibrary.HOME, null).result()
        waitFor { changed.isNotEmpty() }
        changed.clear()
        runBlocking { dao.saveProgress(ids.getValue("A"), 2 * minute, 2) }
        repeat(30) { shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS); Thread.sleep(20) }
        assertEquals(emptyList<String>(), changed)
        runBlocking { dao.markFinished(ids.getValue("A"), 3) }
        waitFor { changed == listOf(CarLibrary.HOME) }
    }

    @Test fun `next and previous skip within the episode`() {
        val ids = subscribe("S", "A", "B")
        runBlocking {
            dao.addToQueue(ids.getValue("B"))
            dao.saveProgress(ids.getValue("A"), 5 * minute, 1)
        }
        play(ids.getValue("A"))
        val player: Player = session.player
        assertEquals(5 * minute, player.currentPosition)
        player.seekToNext()
        assertEquals(5 * minute + 30_000, player.currentPosition)
        player.seekToPrevious()
        assertEquals(5 * minute + 20_000, player.currentPosition)
        assertEquals("${ids["A"]}", player.currentMediaItem!!.mediaId)
    }

    /** Silence that really plays, unlike the other files here. */
    private fun silence(seconds: Int): ByteArray {
        val size = 16_000 * seconds
        return ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN).put("RIFF".toByteArray()).putInt(36 + size)
            .put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(8_000).putInt(16_000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(size).array()
    }

    @Test fun `a car that asks for repeat doesn't keep the queue from going on`() {
        val ids = subscribe("S", "A", "B")
        for (id in ids.values) {
            download(id)
            File(app.noBackupFilesDir, "episodes/$id").writeBytes(silence(seconds = 1))
            runBlocking { dao.addToQueue(id) }
        }
        play(ids.getValue("A"))
        // Bluetooth asks the session, whatever it says it can do.
        session.player.repeatMode = Player.REPEAT_MODE_ALL
        session.player.shuffleModeEnabled = true
        assertFalse(car.isCommandAvailable(Player.COMMAND_SET_REPEAT_MODE))
        assertFalse(car.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE))
        car.play()
        waitFor { playing() == ids["B"] }
        waitFor { runBlocking { dao.episode(ids.getValue("A")).first()!!.episode.played } }
    }

    private fun titles() = (0 until car.mediaItemCount).map { car.getMediaItemAt(it).title }

    @Test fun `the car's queue stays in order, and plays what you choose`() {
        val ids = subscribe("S", "A", "B", "C", "D")
        runBlocking { for (title in listOf("A", "B", "C")) dao.addToQueue(ids.getValue(title)) }
        runBlocking { dao.saveProgress(ids.getValue("A"), 5 * minute, 1) }
        play(ids.getValue("B"))
        waitFor { car.mediaItemCount == 3 }
        assertEquals(listOf("A", "B", "C"), titles())
        assertEquals(1, car.currentMediaItemIndex)
        assertEquals(listOf("A", "B", "C"), list(CarLibrary.QUEUE).map { it.title })

        car.seekToDefaultPosition(2)
        waitFor { playing() == ids["C"] && car.currentMediaItemIndex == 2 }
        car.seekToDefaultPosition(0)
        waitFor { playing() == ids["A"] && car.currentMediaItemIndex == 0 }
        assertEquals(listOf("A", "B", "C"), titles())

        // Moving what plays doesn't interrupt it.
        runBlocking { dao.reorderQueue(listOf("B", "C", "A").map(ids::getValue)) }
        waitFor { titles() == listOf("B", "C", "A") && car.currentMediaItemIndex == 2 }
        assertEquals(ids["A"], playing())
        assertEquals(5 * minute, car.currentPosition)

        // One that isn't queued comes first, and leaves the queue as it is.
        play(ids.getValue("D"))
        waitFor { titles() == listOf("D", "B", "C", "A") }
        assertEquals(listOf("B", "C", "A"), list(CarLibrary.QUEUE).map { it.title })
        car.seekToDefaultPosition(1)
        waitFor { playing() == ids["B"] }
    }

    @Test fun `an empty queue says so in the car`() {
        assertEquals(listOf("Nothing queued"), list(CarLibrary.QUEUE).map { it.title })
    }

    @Test fun `after an episode from the middle, the top of the queue plays`() {
        val ids = subscribe("S", "A", "B", "C")
        runBlocking { for (title in listOf("A", "B", "C")) dao.addToQueue(ids.getValue(title)) }
        play(ids.getValue("B"))
        waitFor { car.mediaItemCount == 3 }
        car.sendCustomCommand(PlaybackService.MARK_PLAYED, Bundle.EMPTY).result()
        waitFor { playing() == ids["A"] && titles() == listOf("A", "C") }
    }

    @Test fun `the top of the queue waits, paused, if it may not play by itself`() {
        val ids = subscribe("S", "A", "B")
        app.settings.playNext.set(false)
        runBlocking { dao.addToQueue(ids.getValue("A")) }
        play(ids.getValue("B"))
        car.play()
        waitFor { car.playWhenReady && car.mediaItemCount == 2 }
        app.casting.finished.tryEmit(ids.getValue("B"))
        waitFor { playing() == ids["A"] && !car.playWhenReady }
        assertNull("Not played yet", runBlocking { dao.episode(ids.getValue("A")).first()!!.episode.lastPlayedAt })
    }

    @Test fun `an episode that leaves the player makes way for what is left of the queue`() {
        val ids = subscribe("S", "A", "B", "C")
        runBlocking { for (title in listOf("A", "B", "C")) dao.addToQueue(ids.getValue(title)) }
        play(ids.getValue("A"))
        waitFor { car.mediaItemCount == 3 }
        fun leave(title: String) = car.sendCustomCommand(
            ServicePlayback.LEAVE, Bundle().apply { putLong(ServicePlayback.EPISODE, ids.getValue(title)) },
        ).result()
        leave("B")
        assertEquals("Only if it is the one in the player", ids["A"], playing())
        runBlocking { dao.removeFromQueue(listOf("A", "B").map(ids::getValue)) }
        leave("A")
        waitFor { playing() == ids["C"] }
        runBlocking { dao.removeFromQueue(listOf(ids.getValue("C"))) }
        leave("C")
        waitFor { playing() == null }
    }

    @Test fun `playing by voice finds a show or an episode, and carries on when no name is given`() {
        val daily = subscribe("The Daily", "A", "B")
        val trail = subscribe("Trail Talk", "Packing light")
        runBlocking { dao.markFinished(daily.getValue("A"), 1) }
        fun say(words: String) {
            val request = MediaItem.RequestMetadata.Builder().setSearchQuery(words).build()
            car.setMediaItem(MediaItem.Builder().setRequestMetadata(request).build())
        }
        say("daily")
        waitFor { playing() == daily["B"] }
        say("Packing Light!")
        waitFor { playing() == trail["Packing light"] }
        runBlocking { dao.saveProgress(daily.getValue("B"), minute, Long.MAX_VALUE) }
        say("")
        waitFor { playing() == daily["B"] }
        assertNull(runBlocking { dao.spoken("something else") })
    }

    @Test fun `the speed button goes round, and changes the phone's setting`() {
        val speeds = (1..5).map {
            car.sendCustomCommand(PlaybackService.CHANGE_SPEED, Bundle.EMPTY).result()
            app.settings.speed.value
        }
        assertEquals(listOf(1.2f, 1.5f, 1.8f, 2f, 1f), speeds)
    }

    @Test fun `speed and mark as played are offered only while connected to a car`() {
        waitFor { session.mediaButtonPreferences.size == 2 }
        assertEquals(emptyList<String>(), buttons())

        connect(2)
        waitFor { buttons() == listOf("change_speed", "mark_played") }
        fun icon() = session.mediaButtonPreferences.first { it.sessionCommand == PlaybackService.CHANGE_SPEED }.iconResId
        assertEquals(R.drawable.ic_speed_10, icon())
        app.settings.speed.set(1.2f)
        waitFor { icon() == R.drawable.ic_speed_12 }
        connect(0)
        waitFor { buttons().isEmpty() }
    }

    @OptIn(DelicateCoilApi::class)
    @Test fun `the car gets a show's picture, and nothing for a show without one`() {
        val engine = FakeImageLoaderEngine.Builder().intercept("https://a.com/art.png", ColorImage(0xFF336699.toInt(), 50, 50)).build()
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(app).components { add(engine) }.build())
        val (with, without) = runBlocking {
            listOf("https://a.com/art.png", null).mapIndexed { i, url ->
                dao.addShow(Show(feedUrl = "https://a.com/$i", title = "S$i", author = "", description = "", imageUrl = url), emptyList()).id
            }
        }
        val picture = app.contentResolver.openInputStream(ShowArt.uri(app, with))!!.use(BitmapFactory::decodeStream)
        assertEquals(50, picture.width)
        assertThrows(FileNotFoundException::class.java) { app.contentResolver.openInputStream(ShowArt.uri(app, without)) }
        SingletonImageLoader.reset()
    }

    @Test fun `marking as played goes on to the next in the queue, and stops after the last`() {
        val ids = subscribe("S", "A", "B")
        runBlocking { dao.addToQueue(ids.getValue("B")) }
        play(ids.getValue("A"))
        waitFor { car.mediaItemCount == 2 }
        car.sendCustomCommand(PlaybackService.MARK_PLAYED, Bundle.EMPTY).result()
        waitFor { playing() == ids["B"] }
        car.sendCustomCommand(PlaybackService.MARK_PLAYED, Bundle.EMPTY).result()
        waitFor { playing() == null }
        waitFor { runBlocking { dao.queue().first().isEmpty() && ids.values.all { dao.episode(it).first()!!.episode.played } } }
    }
}

/** Tells apps whether the phone is connected to a car, as Android Auto does. */
class AndroidAuto : ContentProvider() {
    @Volatile var state = 0

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?) =
        MatrixCursor(arrayOf("CarConnectionState")).apply { addRow(arrayOf(state)) }

    override fun onCreate() = true
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}
