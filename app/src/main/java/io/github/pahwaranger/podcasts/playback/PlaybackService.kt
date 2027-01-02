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
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.PlayerTransferState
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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Keeps audio going with the app closed, and drives the notification, lock screen, headphone buttons and car. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = application as PodcastsApp
    private var session: MediaLibrarySession? = null
    /** Plays on the phone, or on the speaker you cast to. */
    private lateinit var player: Player

    /** What was playing when the connection to a speaker broke, to go on with if it comes back. */
    private var cutOff = false

    /** The episode that is over. Its last place must not be saved, because that would make it unplayed. */
    private var finished: Long? = null
    private var saving: Job? = null

    /** Addresses of the copies that were downloaded, for a speaker. Null for one that isn't known or didn't play. */
    private val copies = mutableMapOf<Long, String?>()

    /** The last episode in the player. A speaker that fails forgets it. */
    private var latest: Long? = null

    /** Kept at hand, so the next episode starts before the phone can fall asleep. */
    private var queue: List<EpisodeWithShow> = emptyList()

    /** The episode in the player. */
    private val current = MutableStateFlow<Long?>(null)
    private val library by lazy { CarLibrary(this, app.dao) }

    override fun onCreate() {
        super.onCreate()
        val speech = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()
        val phone = ExoPlayer.Builder(this)
            .setAudioAttributes(speech, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setMediaSourceFactory(DefaultMediaSourceFactory(signingIn()))
            .build()
        player = app.casting.join(phone, ::handOver)
        player.addListener(Progress(player))
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val shown = SessionPlayer(player, ::pick)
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
        followSettings(phone, shown)
        scope.launch { app.casting.finished.collect(::ended) }
        followSpeaker()
    }

    /** Finds copies for the speaker before they are needed, and does without if one doesn't play. */
    private fun followSpeaker() {
        val casting = app.casting.speaker.map { it != null }.distinctUntilChanged()
        scope.launch {
            combine(casting, current, app.dao.queue()) { on, id, queue -> if (on) id to queue else null to queue }.collectLatest { (id, queue) ->
                if (id == null) return@collectLatest
                app.dao.episode(id).first()?.let { findCopy(it) }
                queue.firstOrNull { it.episode.id != id }?.let { findCopy(it) }
            }
        }
        scope.launch { casting.collect { on -> if (!on) copies.clear() } }
        scope.launch {
            app.casting.speaker.map { it?.failed == true }.distinctUntilChanged().filter { it }.collect {
                val id = latest ?: return@collect
                if (copies[id] == null) return@collect
                copies[id] = null
                app.dao.episode(id).first()?.let(::load)
            }
        }
    }

    /** A show can send a speaker other adverts than are in the download, and then the place in one is wrong in the other. */
    private suspend fun findCopy(row: EpisodeWithShow) {
        val id = row.episode.id
        if (id in copies || app.downloads.file(id) == null) return
        copies[id] = app.downloads.copy(row.episode.audioUrl)
    }

    /** Carries on in the same place on a speaker, or back on the phone. */
    private fun handOver(move: HandOver) {
        val state = PlayerTransferState.fromPlayer(move.from)
        val items = state.mediaItems.map { if (move.toSpeaker) it.forSpeaker(copies[it.mediaId.toLongOrNull()]) else it.forPhone() }
        val playing = state.playWhenReady
        // A lost connection must not make the phone play out loud.
        val play = move.toSpeaker && (playing || (move.returning && cutOff))
        state.buildUpon().setMediaItems(items).setPlayWhenReady(play)
            .setPlaybackParameters(PlaybackParameters(speedOn(move.toSpeaker))).build().setToPlayer(move.to)
        cutOff = !move.toSpeaker && playing
        if (cutOff) move.ifYouLeft {
            cutOff = false
            player.play()
        }
    }

    private fun speedOn(speaker: Boolean) = app.settings.speed.value.let { if (speaker) it.coerceAtMost(FASTEST_ON_SPEAKER) else it }

    private fun MediaItem.forPhone(): MediaItem {
        val file = mediaId.toLongOrNull()?.let(app.downloads::file) ?: return this
        return buildUpon().setUri(file.toUri()).setMimeType(null).build()
    }

    /** Applies each choice at once, also while something plays. */
    private fun followSettings(phone: ExoPlayer, shown: SessionPlayer) {
        val settings = app.settings
        scope.launch { settings.speed.flow.collect { player.setPlaybackSpeed(speedOn(player.onSpeaker)) } }
        scope.launch { settings.trimSilence.flow.collect { phone.skipSilenceEnabled = it } }
        scope.launch {
            combine(
                settings.skipBackSeconds.flow, settings.skipForwardSeconds.flow, settings.speed.flow, carConnected(this@PlaybackService),
            ) { back, forward, speed, inCar ->
                shown.setSkips(back * 1_000L, forward * 1_000L)
                mediaButtons(back, forward) + if (inCar) carButtons(speed) else emptyList()
            }.collect { session?.setMediaButtonPreferences(it) }
        }
    }

    /** Extra buttons on the car's player. The lock screen has them too while the phone is connected to a car. */
    private fun carButtons(speed: Float) = listOf(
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

    /** Goes to the next faster speed, and from the fastest back to normal. */
    private fun changeSpeed() {
        val speed = app.settings.speed
        speed.set(CAR_SPEEDS.firstOrNull { it > speed.value + 0.05f } ?: CAR_SPEEDS.first())
    }

    /** Marks what is playing as played, like the phone's menu does, and carries on with the queue. */
    private fun markPlayed() {
        val id = current.value ?: return
        app.progress.close(id)
        leave(id)
        app.scope.launch {
            app.dao.removeFromQueue(listOf(id))
            app.dao.setPlayedStates(listOf(PlayedState(id, 0, true, System.currentTimeMillis())))
        }
    }

    /** The queue goes on from its top, or the player closes. */
    private fun leave(id: Long) {
        if (moveOn(id, app.settings.playNext.value)) return
        player.stop()
        player.clearMediaItems()
    }

    /**
     * Puts the top of the queue in the player in place of [id], wherever that was in the queue. Unless it may [play], it waits
     * there, paused. Returns false if there is nothing to go on with. A speaker can't hold an episode that waits.
     */
    private fun moveOn(id: Long, play: Boolean): Boolean {
        val next = queue.firstOrNull { it.episode.id != id } ?: return false
        if (!play) {
            if (player.onSpeaker) return false
            player.pause()
        }
        load(next)
        return true
    }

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
    private fun mediaButtons(back: Int, forward: Int) = listOf(backButton(back), forwardButton(forward))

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

    /** Notes that an episode is over, and goes on to the next. */
    private fun ended(id: Long) {
        finished = id
        saving?.cancel()
        app.scope.launch { app.progress.finish(id) }
        val stops = app.sleepTimer.stopsHere()
        if (!moveOn(id, app.settings.playNext.value && !stops)) player.clearMediaItems()
    }

    /** Saves on the app's own scope, so a save that has begun outlives this service. */
    private fun save(player: Player) {
        val id = player.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        if (player.playbackState == Player.STATE_ENDED) return
        // A speaker that has stopped no longer knows the place.
        if (player.onSpeaker && player.playbackState == Player.STATE_IDLE) return
        val position = player.currentPosition
        // While it loads, it says 0 before it goes to the place it was given.
        if (player.onSpeaker && player.playbackState == Player.STATE_BUFFERING && position == 0L) return
        val duration = player.duration.takeIf { it != C.TIME_UNSET }
        app.scope.launch { app.progress.record(id, position, duration) }
    }

    private inner class Progress(private val player: Player) : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            current.value = mediaItem?.mediaId?.toLongOrNull()
            latest = current.value ?: latest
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
            // A speaker that empties its list has gone back to the start.
            if (player.onSpeaker && oldPosition.positionMs == 0L) return
            val left = oldPosition.mediaItem?.mediaId?.toLongOrNull()
            if (reason == Player.DISCONTINUITY_REASON_REMOVE && left != null && left != finished) {
                app.scope.launch { app.progress.record(left, oldPosition.positionMs, null) }
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState != Player.STATE_ENDED) {
                if (playbackState != Player.STATE_READY) return
                finished = null
                // A speaker starts every episode at normal speed.
                val speed = speedOn(player.onSpeaker)
                if (player.onSpeaker && player.playbackParameters.speed != speed) player.setPlaybackSpeed(speed)
                // An episode that was paused while it loaded.
                if (player.onSpeaker) save(player)
                return
            }
            val id = player.currentMediaItem?.mediaId?.toLongOrNull() ?: return
            ended(id)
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
                    .add(CHANGE_SPEED).add(MARK_PLAYED).add(ServicePlayback.LEAVE).build()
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
                CHANGE_SPEED -> changeSpeed()
                MARK_PLAYED -> markPlayed()
                ServicePlayback.LEAVE -> scope.launch {
                    // Several episodes may have left it just now.
                    queue = app.dao.queue().first()
                    val id = args.getLong(ServicePlayback.EPISODE)
                    if (current.value == id) leave(id)
                }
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
            requireNotNull(found) { "No such episode" }
            if (player.onSpeaker) findCopy(found)
            startAt(found, startPositionMs)
        }

        /** Play pressed on headphones or the system's media card after the app was closed. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean,
        ): ListenableFuture<MediaItemsWithStartPosition> = scope.future {
            startAt(requireNotNull(app.dao.toResume().first()) { "Nothing to resume" })
        }

        /** Starts where you left off, unless a place was asked for. */
        private fun startAt(row: EpisodeWithShow, askedMs: Long = C.TIME_UNSET): MediaItemsWithStartPosition {
            app.progress.open(row.episode.id)
            val place = if (askedMs == C.TIME_UNSET) row.episode.positionMs else askedMs
            return MediaItemsWithStartPosition(listOf(row.toMediaItem()), 0, place)
        }
    }

    /** Plays the download if there is one, and otherwise streams. A speaker always streams. */
    private fun EpisodeWithShow.toMediaItem(): MediaItem {
        val file = app.downloads.file(episode.id)
        val metadata = MediaMetadata.Builder()
            .setTitle(episode.title)
            .setArtist(showTitle)
            .setArtworkUri(showImageUrl?.let(app.covers::standInFor)?.toUri())
            .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
        val item = MediaItem.Builder()
            .setMediaId(episode.id.toString())
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(episode.audioUrl.toUri()).build())
            .setUri(file?.toUri() ?: episode.audioUrl.toUri())
            .setMediaMetadata(metadata.build())
            .build()
        return if (player.onSpeaker) item.forSpeaker(copies[episode.id]) else item
    }

    companion object {
        /** The buttons that only a car shows. */
        val CHANGE_SPEED = SessionCommand("change_speed", Bundle.EMPTY)
        val MARK_PLAYED = SessionCommand("mark_played", Bundle.EMPTY)

        private val CAR_SPEEDS = listOf(1f, 1.2f, 1.5f, 1.8f, 2f)
    }
}
