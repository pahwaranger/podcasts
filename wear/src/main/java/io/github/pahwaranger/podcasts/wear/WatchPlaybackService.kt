package io.github.pahwaranger.podcasts.wear

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.ListenableFuture
import io.github.pahwaranger.podcasts.feed.signIn
import io.github.pahwaranger.podcasts.playback.AdWatcher
import io.github.pahwaranger.podcasts.playback.ServicePlayback
import io.github.pahwaranger.podcasts.playback.openedNow
import io.github.pahwaranger.podcasts.watch.WatchEpisode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Plays on the watch itself. Android shows it on the watch face and in the media controls. */
@OptIn(UnstableApi::class)
class WatchPlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = application as WatchApp
    private val model get() = app.model
    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer

    override fun onCreate() {
        super.onCreate()
        val speech = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build()
        val signingIn = ResolvingDataSource.Factory(DefaultDataSource.Factory(this)) { request ->
            val signIn = request.uri.toString().toHttpUrlOrNull()?.signIn()
            if (signIn == null) request else request.withAdditionalHeaders(mapOf("Authorization" to signIn))
        }
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(speech, true)
            .setHandleAudioBecomingNoisy(true)
            // Never out loud from the wrist.
            .setSuppressPlaybackOnUnsuitableOutput(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setMediaSourceFactory(DefaultMediaSourceFactory(signingIn))
            .build()
        player.addListener(Progress())
        player.addListener(
            AdWatcher(player, scope, app.jumps, { id, openedAt ->
                if (openedAt == null) flowOf(emptyList())
                else model.saved.map { saved -> saved.firstOrNull { it.episode.id == id && it.at <= openedAt }?.ads.orEmpty() }
            }) { },
        )
        val openApp = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        session = MediaSession.Builder(this, player).setCallback(Requests()).setSessionActivity(openApp).build()
        setMediaNotificationProvider(DefaultMediaNotificationProvider(this).apply { setSmallIcon(R.drawable.ic_notification) })
        // Headphones or the media controls can start this without the screens.
        (app.playback as? ServicePlayback)?.follow()
        scope.launch {
            model.library.filterNotNull().collect {
                player.setPlaybackSpeed(it.speed)
                player.skipSilenceEnabled = it.trimSilence
                player.setSeekBackIncrementMs(it.skipBackSeconds * 1_000L)
                player.setSeekForwardIncrementMs(it.skipForwardSeconds * 1_000L)
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        save()
        model.tell()
        session?.release()
        player.release()
        session = null
        scope.cancel()
        super.onDestroy()
    }

    private fun save() {
        val id = player.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        if (player.playbackState == Player.STATE_ENDED) return
        model.record(id, player.currentPosition, player.duration.takeIf { it != C.TIME_UNSET })
    }

    private inner class Progress : Player.Listener {
        private var saving: Job? = null

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            saving?.cancel()
            if (isPlaying) saving = scope.launch {
                while (true) {
                    // The phone hears of it twice a minute, in case it loses sight of the watch.
                    repeat(6) {
                        save()
                        delay(5_000)
                    }
                    model.tell()
                }
            } else {
                save()
                model.tell()
            }
        }

        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            if (reason != Player.DISCONTINUITY_REASON_SEEK) return
            save()
            model.tell()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState != Player.STATE_ENDED) return
            val id = player.currentMediaItem?.mediaId?.toLongOrNull() ?: return
            saving?.cancel()
            // Looked up first, because finishing takes it off the queue.
            val next = model.nextAfter(id)
            model.finish(id)
            if (app.sleepTimer.stopsHere() || next == null) return
            player.setMediaItem(item(next) ?: return, model.placeOf(next))
            player.prepare()
        }
    }

    private inner class Requests : MediaSession.Callback {
        /** The screens ask for an episode by id. */
        override fun onSetMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>, startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaItemsWithStartPosition> = scope.future { startAt(mediaItems.first().mediaId.toLong()) }

        /** Play pressed on headphones or in the media controls after the app was closed. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean,
        ): ListenableFuture<MediaItemsWithStartPosition> = scope.future {
            // The app may only just have started, and not know its queue yet.
            val last = withTimeoutOrNull(5_000) { model.lastHere.filterNotNull().first() }
            startAt(requireNotNull(last) { "Nothing to resume" })
        }

        private fun startAt(id: Long) =
            MediaItemsWithStartPosition(listOf(requireNotNull(item(id)) { "No such episode" }), 0, model.placeOf(id))
    }

    /** Plays the saved copy if there is one, and otherwise streams. */
    private fun item(id: Long): MediaItem? {
        val episode: WatchEpisode = model.episode(id) ?: return null
        val file = app.keeper.file(id)
        val metadata = MediaMetadata.Builder().setTitle(episode.title).setArtist(episode.show)
            .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
        if (file != null) metadata.setExtras(openedNow())
        return MediaItem.Builder().setMediaId(id.toString()).setUri(file?.toUri() ?: episode.audioUrl?.toUri() ?: return null)
            .setMediaMetadata(metadata.build()).build()
    }
}
