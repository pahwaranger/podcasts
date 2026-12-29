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
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ConnectionResult
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.pahwaranger.podcasts.MainActivity
import io.github.pahwaranger.podcasts.PodcastsApp
import io.github.pahwaranger.podcasts.R
import io.github.pahwaranger.podcasts.data.AdBreak
import io.github.pahwaranger.podcasts.data.EpisodeWithShow
import io.github.pahwaranger.podcasts.data.PlayedState
import io.github.pahwaranger.podcasts.feed.signIn
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** When the player opened the download it plays, or null if it streams. Travels with the episode to the screens. */
@get:OptIn(UnstableApi::class)
internal val MediaItem.openedAt: Long?
    get() = mediaMetadata.extras?.getLong(OPENED_AT)?.takeIf { it > 0 }

private const val OPENED_AT = "opened_at"

/** Keeps audio going with the app closed, and drives the notification, lock screen, headphone buttons and car. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = application as PodcastsApp
    private var session: MediaLibrarySession? = null
    private lateinit var player: ExoPlayer
    private var saving: Job? = null

    /** Kept at hand, so the next episode starts before the phone can fall asleep. */
    private var queue: List<EpisodeWithShow> = emptyList()

    /** The episode in the player. */
    private val current = MutableStateFlow<Long?>(null)
    private val library by lazy { CarLibrary(this, app.dao, current) }

    /** Whether ads that can be skipped are playing. */
    private val inAds = MutableStateFlow(false)
    private var ads: Ads? = null

    override fun onCreate() {
        super.onCreate()
        val speech = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()
        player = ExoPlayer.Builder(this)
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
        val shown = SessionPlayer(player, ::pick) { if (inAds.value) ads?.skip() else player.seekForward() }
        session = MediaLibrarySession.Builder(this, shown, Requests()).setSessionActivity(openApp).build()
        scope.launch {
            app.dao.queue().collect {
                queue = it
                shown.queue = it.map(::queueItem)
            }
        }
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
            combine(
                combine(settings.skipBackSeconds.flow, settings.skipForwardSeconds.flow, ::Pair), inAds, settings.speed.flow,
                app.adSkipper.skipped, carConnected(this@PlaybackService),
            ) { (back, forward), inAds, speed, skipped, inCar ->
                player.setSeekBackIncrementMs(back * 1_000L)
                player.setSeekForwardIncrementMs(forward * 1_000L)
                mediaButtons(back, forward, inAds) + if (inCar) carButtons(speed, undo = skipped != null) else emptyList()
            }.collect { session?.setMediaButtonPreferences(it) }
        }
    }

    /** Extra buttons on the car's player. The lock screen has them too while the phone is connected to a car. */
    private fun carButtons(speed: Float, undo: Boolean) = listOfNotNull(
        if (undo) undoButton() else null,
        speedIcon(speed).setSessionCommand(CHANGE_SPEED).setSlots(CommandButton.SLOT_OVERFLOW)
            .setDisplayName(getString(R.string.speed, speed)).build(),
        CommandButton.Builder(CommandButton.ICON_CHECK_CIRCLE_UNFILLED)
            .setSessionCommand(MARK_PLAYED).setSlots(CommandButton.SLOT_OVERFLOW)
            .setDisplayName(getString(R.string.mark_played)).build(),
    )

    /** Our own numbers, because the ready-made ones are so narrow that they look squished in a car. */
    private fun speedIcon(speed: Float): CommandButton.Builder {
        val icon = when ((speed * 10).roundToInt()) {
            5 -> R.drawable.ic_speed_05
            8 -> R.drawable.ic_speed_08
            10 -> R.drawable.ic_speed_10
            12 -> R.drawable.ic_speed_12
            15 -> R.drawable.ic_speed_15
            18 -> R.drawable.ic_speed_18
            20 -> R.drawable.ic_speed_20
            else -> return CommandButton.Builder(CommandButton.ICON_PLAYBACK_SPEED)
        }
        return CommandButton.Builder(CommandButton.ICON_UNDEFINED).setCustomIconResId(icon)
    }

    /** Offered for a moment after ads were skipped. */
    private fun undoButton() = CommandButton.Builder(CommandButton.ICON_UNDEFINED).setCustomIconResId(R.drawable.ic_undo)
        .setSessionCommand(UNDO_SKIP).setSlots(CommandButton.SLOT_OVERFLOW)
        .setDisplayName(getString(R.string.undo)).build()

    /** Goes back to where ads were skipped, and plays them. */
    private fun undoSkip() {
        val skipped = app.adSkipper.undo() ?: return
        if (skipped.episodeId == current.value) player.seekTo(skipped.fromMs)
    }

    /** Goes to the next faster speed, and from the fastest back to normal. */
    private fun changeSpeed() {
        val speed = app.settings.speed
        speed.set(CAR_SPEEDS.firstOrNull { it > speed.value + 0.05f } ?: CAR_SPEEDS.first())
    }

    /** Marks what is playing as played, like the phone's menu does, and carries on with the queue. */
    private fun markPlayed() {
        val id = current.value ?: return
        app.progress.close(id)
        val next = nextAfter(id)
        if (next != null) {
            load(next)
        } else {
            player.stop()
            player.clearMediaItems()
        }
        app.scope.launch {
            app.dao.removeFromQueue(listOf(id))
            app.dao.setPlayedStates(listOf(PlayedState(id, 0, true, System.currentTimeMillis())))
        }
    }

    /** What plays when an episode is over, or null to stop there. */
    private fun nextAfter(id: Long) = if (app.settings.playNext.value) queue.firstOrNull { it.episode.id != id } else null

    /** Puts an episode in the player where you left it. If the player means to play, it carries straight on. */
    private fun load(row: EpisodeWithShow) {
        app.progress.open(row.episode.id)
        player.setMediaItem(row.toMediaItem(), row.episode.positionMs)
        player.prepare()
    }

    /** An episode chosen from the car's queue. */
    private fun pick(id: Long) {
        load(queue.firstOrNull { it.episode.id == id } ?: return)
        player.play()
    }

    /** An episode as the car's queue lists it. It is never played itself: [pick] looks it up. */
    private fun queueItem(row: EpisodeWithShow) = MediaItem.Builder().setMediaId(row.episode.id.toString()).setMediaMetadata(
        MediaMetadata.Builder().setTitle(row.episode.title).setArtist(row.showTitle)
            .setArtworkUri(ShowArt.uri(this, row.episode.showId)).build(),
    ).build()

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

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            current.value = mediaItem?.mediaId?.toLongOrNull()
        }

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
            if (app.sleepTimer.stopsHere()) return
            load(nextAfter(id) ?: return)
        }

        /** Streams the rest when a download is removed while it plays, and turns to a download that came while it streamed. */
        override fun onPlayerError(error: PlaybackException) {
            val item = player.currentMediaItem ?: return
            val uri = item.localConfiguration?.uri ?: return
            val other = if (uri.scheme == "file") !uri.toFile().exists() else app.downloads.file(item.mediaId.toLong()) != null
            if (!other) return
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

    /** Answers the screens, the system and the car. */
    private inner class Requests : MediaLibrarySession.Callback {
        private val watched = mutableSetOf<String>()

        /** Other apps on the phone may see what plays, as before, but not your shows. */
        override fun onConnectAsync(
            session: MediaSession, controller: MediaSession.ControllerInfo,
        ): ListenableFuture<ConnectionResult> {
            val result = ConnectionResult.AcceptedResultBuilder(session, controller)
            if (controller.isTrusted || session.isAutoCompanionController(controller)) {
                val commands = ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                    // Without this, a car offers a search that finds nothing.
                    .remove(SessionCommand.COMMAND_CODE_LIBRARY_SEARCH)
                    .add(SKIP_ADS).add(UNDO_SKIP).add(CHANGE_SPEED).add(MARK_PLAYED).build()
                result.setAvailableSessionCommands(commands).setAvailablePlayerCommands(ConnectionResult.DEFAULT_PLAYER_COMMANDS)
            } else {
                result.setAvailableSessionCommands(ConnectionResult.DEFAULT_UNTRUSTED_SESSION_COMMANDS)
            }
            return Futures.immediateFuture(result.build())
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand) {
                SKIP_ADS -> ads?.skip()
                UNDO_SKIP -> undoSkip()
                CHANGE_SPEED -> changeSpeed()
                MARK_PLAYED -> markPlayed()
                else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(LibraryResult.ofItem(library.root, null))

        override fun onGetItem(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = scope.future {
            library.item(mediaId).first()?.let { LibraryResult.ofItem(it, null) }
                ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }

        override fun onGetChildren(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val items = library.children(parentId)?.first()
            if (items == null) LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            else LibraryResult.ofItemList(items.chunked(pageSize).getOrElse(page) { emptyList() }, params)
        }

        /** Tells the car when a list that it shows changes. One change can touch several tables, so this waits for the last. */
        @kotlin.OptIn(FlowPreview::class)
        override fun onSubscribe(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> {
            val lists = library.children(parentId)
            if (lists != null && watched.add(parentId)) scope.launch {
                lists.map(CarLibrary::outline).distinctUntilChanged().drop(1).debounce(300).collect {
                    session.notifyChildrenChanged(parentId, it.size, null)
                }
            }
            return super.onSubscribe(session, browser, parentId, params)
        }

        /** Screens ask for an episode by id, and people by voice. The audio address and saved place are looked up here. */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaItemsWithStartPosition> = scope.future {
            val asked = mediaItems.firstOrNull()
            val spoken = asked?.requestMetadata?.searchQuery
            val found = if (spoken != null) app.dao.spoken(spoken)
            else asked?.mediaId?.toLongOrNull()?.let { app.dao.episode(it).first() }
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

    companion object {
        val SKIP_ADS = SessionCommand("skip_ads", Bundle.EMPTY)

        /** The buttons that only a car shows. */
        val UNDO_SKIP = SessionCommand("undo_skip", Bundle.EMPTY)
        val CHANGE_SPEED = SessionCommand("change_speed", Bundle.EMPTY)
        val MARK_PLAYED = SessionCommand("mark_played", Bundle.EMPTY)

        private val CAR_SPEEDS = listOf(1f, 1.2f, 1.5f, 1.8f, 2f)
    }
}
