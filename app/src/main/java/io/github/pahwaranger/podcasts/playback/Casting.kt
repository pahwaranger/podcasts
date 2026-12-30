package io.github.pahwaranger.podcasts.playback

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.core.net.toUri
import androidx.media3.cast.Cast
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.MediaRouteButton
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.google.android.gms.cast.MediaError
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** The speaker or TV that you chose. */
data class Speaker(
    val name: String,
    /** False while the phone is still reaching it. */
    val connected: Boolean = true,
    /** It couldn't play the episode. */
    val failed: Boolean = false,
)

/** Playing on speakers and TVs with Google Cast. Tests swap in a version that needs neither. */
interface Casting {
    /** Null while the phone plays by itself. */
    val speaker: StateFlow<Speaker?>

    /** The ids of episodes that the speaker played to the end. */
    val finished: SharedFlow<Long>

    /** Speakers that went away without being asked to, or that the phone never reached. */
    val lost: SharedFlow<Speaker>

    /** Called once, when the app starts. */
    fun start()

    /** Goes back to the phone. */
    fun stop()

    /**
     * A player that plays on the phone, and on the speaker while there is one.
     *
     * [handOver] moves what is playing from one to the other.
     */
    fun join(phone: ExoPlayer, handOver: (HandOver) -> Unit): Player

    /** The button that opens the list of speakers. It takes no space while this phone can't cast. */
    @Composable fun Button(modifier: Modifier)
}

/** Playback moves [from] one player [to] another. */
class HandOver(
    val from: Player,
    val to: Player,
    val toSpeaker: Boolean,
    /** The speaker was gone for a moment and is back. */
    val returning: Boolean = false,
    /** Runs its argument soon if you left the speaker yourself, and never if the connection was lost. */
    val ifYouLeft: (() -> Unit) -> Unit = {},
)

/** Google's part of it. Everything runs on the main thread, and does nothing on a phone without Google Play services. */
@OptIn(UnstableApi::class)
class GoogleCasting(private val context: Context) : Casting, SessionManagerListener<CastSession> {
    override val speaker = MutableStateFlow<Speaker?>(null)
    override val finished = MutableSharedFlow<Long>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val lost = MutableSharedFlow<Speaker>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private val main = Handler(Looper.getMainLooper())
    private val cast get() = Cast.getSingletonInstance(context)
    private var watching: Watcher? = null
    private var leaving = false
    private var returning = false

    override fun start() {
        cast.initialize()
        cast.addSessionManagerListener(this)
    }

    override fun stop() = cast.endCurrentSession(true)

    override fun join(phone: ExoPlayer, handOver: (HandOver) -> Unit): Player =
        CastPlayer.Builder(context).setLocalPlayer(phone).setTransferCallback { from, to ->
            handOver(
                HandOver(from, to, toSpeaker = to.onSpeaker, returning) { action ->
                    // The player can hear that the connection ended before this class does.
                    main.post { if (leaving) action() }
                },
            )
        }.build()

    @Composable override fun Button(modifier: Modifier) = MediaRouteButton(modifier)

    override fun onSessionStarting(session: CastSession) {
        leaving = false
        returning = false
        speaker.value = Speaker(session.name, connected = false)
    }

    override fun onSessionStarted(session: CastSession, sessionId: String) = connected(session)

    override fun onSessionStartFailed(session: CastSession, error: Int) = gone(told = true)

    override fun onSessionEnding(session: CastSession) {
        leaving = true
        gone(told = false)
    }

    /** Also comes after [onSessionEnding], when there is nothing left to say. */
    override fun onSessionEnded(session: CastSession, error: Int) = gone(told = true)

    override fun onSessionSuspended(session: CastSession, reason: Int) {
        leaving = false
        gone(told = true)
    }

    override fun onSessionResuming(session: CastSession, sessionId: String) {
        returning = true
        speaker.value = Speaker(session.name, connected = false)
    }

    override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = connected(session)

    override fun onSessionResumeFailed(session: CastSession, error: Int) = gone(told = false)

    private fun connected(session: CastSession) {
        speaker.value = Speaker(session.name)
        watching?.stop()
        watching = session.remoteMediaClient?.let(::Watcher)
    }

    private fun gone(told: Boolean) {
        val gone = speaker.value
        watching?.stop()
        watching = null
        speaker.value = null
        if (told && gone != null) lost.tryEmit(gone)
    }

    private val CastSession.name get() = castDevice?.friendlyName.orEmpty()

    /** Media3's player for speakers says only that it stopped, and not whether the episode ended or failed. */
    private inner class Watcher(private val client: RemoteMediaClient) : RemoteMediaClient.Callback() {
        private var playing: Long? = null

        init { client.registerCallback(this) }

        fun stop() = client.unregisterCallback(this)

        override fun onStatusUpdated() {
            val status = client.mediaStatus ?: return
            if (status.playerState != MediaStatus.PLAYER_STATE_IDLE) {
                playing = status.mediaInfo?.contentId?.toLongOrNull() ?: playing
                failed(false)
                return
            }
            when (status.idleReason) {
                MediaStatus.IDLE_REASON_FINISHED -> playing?.let(finished::tryEmit)
                MediaStatus.IDLE_REASON_ERROR -> failed(true)
            }
            playing = null
        }

        override fun onMediaError(error: MediaError) {
            if (client.playerState == MediaStatus.PLAYER_STATE_IDLE) failed(true)
        }

        private fun failed(failed: Boolean) = speaker.update { it?.copy(failed = failed) }
    }
}

/** Whether this plays somewhere else than on the phone. */
val Player.onSpeaker get() = deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE

/** Speakers go no faster than this. */
const val FASTEST_ON_SPEAKER = 2f

/** The same episode from the internet, because a speaker can't reach the phone's downloads. [copy] is a better address for it. */
fun MediaItem.forSpeaker(copy: String? = null): MediaItem {
    val address = requestMetadata.mediaUri ?: localConfiguration?.uri ?: return this
    val type = when (address.lastPathSegment?.substringAfterLast('.')?.lowercase()) {
        "m4a", "mp4", "m4b" -> MimeTypes.AUDIO_MP4
        "aac" -> MimeTypes.AUDIO_AAC
        "ogg", "opus" -> MimeTypes.AUDIO_OGG
        else -> MimeTypes.AUDIO_MPEG
    }
    return buildUpon().setUri(copy?.toUri() ?: address).setMimeType(type).build()
}
