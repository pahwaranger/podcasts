package io.github.pahwaranger.podcasts.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.net.toFile
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.pahwaranger.podcasts.MainActivity
import io.github.pahwaranger.podcasts.PodcastsApp
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.AdBreak
import io.github.pahwaranger.podcasts.data.EpisodeWithShow
import io.github.pahwaranger.podcasts.feed.signIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** When the player opened the download it plays, or null if it streams. Travels with the episode to the screens. */
@get:OptIn(UnstableApi::class)
internal val MediaItem.openedAt: Long?
    get() = mediaMetadata.extras?.getLong(OPENED_AT)?.takeIf { it > 0 }

private const val OPENED_AT = "opened_at"

/** Keeps audio going with the app closed, and drives the notification, lock screen and headphone buttons. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = application as PodcastsApp
    private var session: MediaSession? = null
    private var saving: Job? = null

    /** Kept at hand, so the next episode starts before the phone can fall asleep. */
    private var queue: List<EpisodeWithShow> = emptyList()

    /** Whether ads that can be skipped are playing. */
    private val inAds = MutableStateFlow(false)
    private var ads: Ads? = null

    override fun onCreate() {
        super.onCreate()
        scope.launch { app.dao.queue().collect { queue = it } }
        val speech = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(speech, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setMediaSourceFactory(DefaultMediaSourceFactory(signingIn()))
            .build()
        player.addListener(Progress(player))
        ads = Ads(player).also(player::addListener)
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        session = MediaSession.Builder(this, player).setSessionActivity(openApp).setCallback(Resume()).build()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider(this).apply { setSmallIcon(R.drawable.ic_notification) },
        )
        followSettings(player)
    }

    /** Applies each choice at once, also while something plays. */
    private fun followSettings(player: ExoPlayer) {
        val settings = app.settings
        scope.launch { settings.speed.flow.collect(player::setPlaybackSpeed) }
        scope.launch { settings.trimSilence.flow.collect { player.skipSilenceEnabled = it } }
        scope.launch {
            combine(settings.skipBackSeconds.flow, settings.skipForwardSeconds.flow, inAds, ::Triple).collect { (back, forward, inAds) ->
                player.setSeekBackIncrementMs(back * 1_000L)
                player.setSeekForwardIncrementMs(forward * 1_000L)
                session?.setMediaButtonPreferences(mediaButtons(back, forward, inAds))
            }
        }
    }

    /** Skips within the episode from the notification and lock screen, in place of Android's previous and next. */
    private fun mediaButtons(back: Int, forward: Int, inAds: Boolean) =
        listOf(backButton(back), if (inAds) skipAdsButton() else forwardButton(forward))

    private fun backButton(seconds: Int) = CommandButton.Builder(
        when (seconds) {
            5 -> CommandButton.ICON_SKIP_BACK_5
            30 -> CommandButton.ICON_SKIP_BACK_30
            else -> CommandButton.ICON_SKIP_BACK_10
        },
    ).setPlayerCommand(Player.COMMAND_SEEK_BACK).setSlots(CommandButton.SLOT_BACK)
        .setDisplayName(getString(R.string.skip_back_by, seconds)).build()

    private fun forwardButton(seconds: Int) =
        CommandButton.Builder(if (seconds == 10) CommandButton.ICON_SKIP_FORWARD_10 else CommandButton.ICON_SKIP_FORWARD_30)
            .setPlayerCommand(Player.COMMAND_SEEK_FORWARD).setSlots(CommandButton.SLOT_FORWARD)
            .setDisplayName(getString(R.string.skip_forward_by, seconds)).build()

    private fun skipAdsButton() = CommandButton.Builder(CommandButton.ICON_NEXT)
        .setSessionCommand(SKIP_ADS).setSlots(CommandButton.SLOT_FORWARD)
        .setDisplayName(getString(R.string.skip_ads)).build()

    /** The player ignores a name and password in a link, so they are sent the way servers expect. */
    private fun signingIn() = ResolvingDataSource.Factory(DefaultDataSource.Factory(this)) { request ->
        val signIn = request.uri.toString().toHttpUrlOrNull()?.signIn()
        if (signIn == null) request else request.withAdditionalHeaders(mapOf("Authorization" to signIn))
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        session?.run {
            save(player)
            player.release()
            release()
        }
        session = null
        scope.cancel()
        super.onDestroy()
    }

    /** Saves on the app's own scope, so a save that has begun outlives this service. */
    private fun save(player: Player) {
        val id = player.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        if (player.playbackState == Player.STATE_ENDED) return
        val position = player.currentPosition
        val duration = player.duration.takeIf { it != C.TIME_UNSET }
        app.scope.launch { app.progress.record(id, position, duration) }
    }

    private inner class Progress(private val player: Player) : Player.Listener {
        private var finished: Long? = null

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            saving?.cancel()
            if (isPlaying) {
                saving = scope.launch {
                    while (true) {
                        save(player)
                        delay(5_000)
                    }
                }
            } else {
                save(player)
            }
        }

        /** An episode that is paused while it still loads never counted as playing, but it is the last one you chose. */
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady) save(player)
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) save(player)
            // Starting another episode leaves this one: keep the place it had reached.
            val left = oldPosition.mediaItem?.mediaId?.toLongOrNull()
            if (reason == Player.DISCONTINUITY_REASON_REMOVE && left != null && left != finished) {
                app.scope.launch { app.progress.record(left, oldPosition.positionMs, null) }
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState != Player.STATE_ENDED) {
                if (playbackState == Player.STATE_READY) finished = null
                return
            }
            val id = player.currentMediaItem?.mediaId?.toLongOrNull() ?: return
            finished = id
            saving?.cancel()
            app.scope.launch { app.progress.finish(id) }
            val asleep = app.sleepTimer.stopsHere()
            if (asleep || !app.settings.playNext.value) return
            val next = queue.firstOrNull { it.episode.id != id } ?: return
            app.progress.open(next.episode.id)
            // The player still means to play, so it carries straight on.
            player.setMediaItem(next.toMediaItem(), next.episode.positionMs)
            player.prepare()
        }

        /** Streams the rest when a download is removed while it plays. */
        override fun onPlayerError(error: PlaybackException) {
            val item = player.currentMediaItem ?: return
            val file = item.localConfiguration?.uri?.takeIf { it.scheme == "file" }?.toFile() ?: return
            if (file.exists()) return
            val position = player.currentPosition
            scope.launch {
                val row = app.dao.episode(item.mediaId.toLong()).first() ?: return@launch
                if (player.currentMediaItem?.mediaId != item.mediaId) return@launch
                player.setMediaItem(row.toMediaItem(), position)
                player.prepare()
            }
        }
    }

    /** Follows where the ads are in the episode that plays, and jumps over them if the settings say so. */
    private inner class Ads(private val player: Player) : Player.Listener {
        private var item: Pair<Long, Long?>? = null
        private var breaks: List<AdBreak> = emptyList()
        private var finding: Job? = null
        private var ticking: Job? = null
        private var last: Long? = null

        override fun onEvents(player: Player, events: Player.Events) {
            val current = player.currentMediaItem
            val now = current?.mediaId?.toLongOrNull()?.let { it to current.openedAt }
            if (now != item) {
                item = now
                breaks = emptyList()
                last = null
                finding?.cancel()
                finding = now?.let { (id, openedAt) ->
                    scope.launch {
                        app.adSkipper.breaks(id, openedAt).collect {
                            breaks = it
                            check()
                        }
                    }
                }
            }
            check()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            ticking?.cancel()
            if (isPlaying) ticking = scope.launch {
                while (true) {
                    check()
                    delay(200)
                }
            }
        }

        fun skip() {
            val (id) = item ?: return
            val position = player.currentPosition
            val ads = breaks.at(position) ?: return
            player.seekTo(app.adSkipper.skip(id, position, ads, length()))
        }

        private fun check() {
            val id = item?.first
            if (id == null || player.playbackState == Player.STATE_ENDED) return say(false)
            val position = player.currentPosition
            val target = app.adSkipper.automatic(id, last, position, breaks, length())
            last = target ?: position
            if (target != null) player.seekTo(target)
            say(target == null && breaks.at(position) != null)
        }

        private fun length() = player.duration.takeIf { it != C.TIME_UNSET }

        /** Puts "Ads" after the show's name on the lock screen, and the button to skip them beside it. */
        private fun say(ads: Boolean) {
            inAds.value = ads
            val current = player.currentMediaItem ?: return
            val show = current.mediaMetadata.albumTitle ?: return
            val line = if (ads) getString(R.string.show_ads, show) else show.toString()
            if (current.mediaMetadata.artist?.toString() == line) return
            val metadata = current.mediaMetadata.buildUpon().setArtist(line).build()
            player.replaceMediaItem(player.currentMediaItemIndex, current.buildUpon().setMediaMetadata(metadata).build())
        }
    }

    private inner class Resume : MediaSession.Callback {
        /** Also offers to skip ads, which Android's own buttons don't include. */
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(SKIP_ADS).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(commands).build()
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand != SKIP_ADS) return super.onCustomCommand(session, controller, customCommand, args)
            ads?.skip()
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        /** Screens ask for an episode by id. The audio address and saved place are looked up here. */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaItemsWithStartPosition> = scope.future {
            val id = mediaItems.firstOrNull()?.mediaId?.toLongOrNull()
            val found = id?.let { app.dao.episode(it).first() }
            startAt(requireNotNull(found) { "No such episode" })
        }

        /** Play pressed on headphones or the system's media card after the app was closed. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean,
        ): ListenableFuture<MediaItemsWithStartPosition> = scope.future {
            startAt(requireNotNull(app.dao.lastPlayed().first()) { "Nothing to resume" })
        }

        private fun startAt(row: EpisodeWithShow): MediaItemsWithStartPosition {
            app.progress.open(row.episode.id)
            return MediaItemsWithStartPosition(listOf(row.toMediaItem()), 0, row.episode.positionMs)
        }
    }

    /** Plays the download if there is one, and otherwise streams. */
    private fun EpisodeWithShow.toMediaItem(): MediaItem {
        val file = app.downloads.file(episode.id)
        val metadata = MediaMetadata.Builder()
            .setTitle(episode.title)
            .setArtist(showTitle)
            .setAlbumTitle(showTitle)
            .setArtworkUri(showImageUrl?.toUri())
            .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
        if (file != null) metadata.setExtras(Bundle().apply { putLong(OPENED_AT, System.currentTimeMillis()) })
        return MediaItem.Builder()
            .setMediaId(episode.id.toString())
            .setUri(file?.toUri() ?: episode.audioUrl.toUri())
            .setMediaMetadata(metadata.build())
            .build()
    }

    internal companion object {
        val SKIP_ADS = SessionCommand("skip_ads", Bundle.EMPTY)
    }
}
