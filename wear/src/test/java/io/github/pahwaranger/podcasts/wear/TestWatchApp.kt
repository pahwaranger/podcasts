package io.github.pahwaranger.podcasts.wear

import io.github.pahwaranger.podcasts.playback.Loudness
import io.github.pahwaranger.podcasts.playback.Playback
import io.github.pahwaranger.podcasts.playback.PlaybackState
import io.github.pahwaranger.podcasts.update.Installer
import io.github.pahwaranger.podcasts.update.UpdateState
import io.github.pahwaranger.podcasts.watch.Ask
import io.github.pahwaranger.podcasts.watch.Library
import io.github.pahwaranger.podcasts.watch.Now
import io.github.pahwaranger.podcasts.watch.Paths
import io.github.pahwaranger.podcasts.watch.Peer
import io.github.pahwaranger.podcasts.watch.Report
import io.github.pahwaranger.podcasts.watch.Wire
import io.github.pahwaranger.podcasts.watch.read
import io.github.pahwaranger.podcasts.watch.toBytes
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** The watch app without Google's connection, a charger or sound. */
class TestWatchApp : WatchApp() {
    /** Always the same, so that a new version doesn't change the pictures. */
    override val version = "1.0.0"
    public override val wire = FakeWire()
    public override val keepJobs = FakeKeepJobs()
    public override val playback = SilentPlayback()
    public override val headphones = MutableStateFlow(true)
    public override val loudness = FakeLoudness()
    public override val installer = FakeInstaller()

    /** Apart from the updater, which has to start after a test has set it up. */
    override val updates = MutableStateFlow(UpdateState())

    /** How often the app looked for a new version because you opened it. */
    var looks = 0

    override fun lookForUpdates() = Unit
    override fun lookForUpdatesNow() { looks++ }
}

/** Plays the part of the phone. */
class FakeWire : Wire {
    override val peer = MutableStateFlow(Peer.NEAR)
    private val items = MutableStateFlow<Map<String, ByteArray>>(emptyMap())
    val asked = mutableListOf<Ask>()

    /** What the phone answers, or null if it doesn't. */
    var answer: (Ask) -> ByteArray? = { ByteArray(0) }

    override fun item(path: String) = items.map { it[path] }.distinctUntilChanged()
    override suspend fun put(path: String, bytes: ByteArray) = items.update { it + (path to bytes) }
    override suspend fun ask(bytes: ByteArray): ByteArray? {
        val ask = bytes.read<Ask>()!!
        asked += ask
        return answer(ask)
    }

    fun tell(library: Library) = items.update { it + (Paths.LIBRARY to library.toBytes()) }
    fun tell(now: Now) = items.update { it + (Paths.NOW to now.toBytes()) }
    fun picture(showId: Long, bytes: ByteArray) = items.update { it + (Paths.art(showId) to bytes) }
    val report get() = items.value[Paths.REPORT]?.read<Report>()
}

class FakeInstaller : Installer {
    override var allowed = true
    override suspend fun install(apk: File) = Unit
}

class FakeKeepJobs : KeepJobs {
    var wanted = false
    override fun start() { wanted = true }
    override fun cancel() { wanted = false }
}

class SilentPlayback : Playback {
    override val state = MutableStateFlow(PlaybackState())
    override fun play(episodeId: Long, fromMs: Long?) {
        state.value = if (state.value.episodeId == episodeId) state.value.copy(playing = true) else PlaybackState(episodeId, true, durationMs = 3_600_000)
        if (fromMs != null) seekTo(episodeId, fromMs)
    }
    override fun pause() { state.value = state.value.copy(playing = false) }
    override fun seekTo(episodeId: Long, positionMs: Long) { state.value = state.value.copy(positionMs = positionMs) }
    override fun unload(episodeId: Long) { state.value = PlaybackState() }
}

class FakeLoudness : Loudness {
    override val max = 20
    override var level = 12
}
