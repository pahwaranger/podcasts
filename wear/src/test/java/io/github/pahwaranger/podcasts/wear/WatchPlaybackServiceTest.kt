package io.github.pahwaranger.podcasts.wear

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers

/** The real service and player, which never get as far as sound here. */
@RunWith(AndroidJUnit4::class)
class WatchPlaybackServiceTest {
    private val app = ApplicationProvider.getApplicationContext<TestWatchApp>()

    @Test fun `it follows your choices, and remembers and reports where you are`() {
        app.wire.tell(sampleLibrary.copy(speed = 1.5f, skipBackSeconds = 5))
        shadowOf(Looper.getMainLooper()).idle()
        val service = Robolectric.buildService(WatchPlaybackService::class.java).create()
        val player: Player = ReflectionHelpers.getField<MediaSession>(service.get(), "session").player
        assertEquals(1.5f, player.playbackParameters.speed)
        assertEquals(5_000, player.seekBackIncrement)
        player.setMediaItem(MediaItem.Builder().setMediaId("2").setUri("http://localhost:1/2").build())
        player.seekTo(90_000)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        assertEquals(90_000, app.model.placeOf(2))
        assertEquals(90_000L, app.wire.report!!.places.single().positionMs)
        service.destroy()
    }
}
