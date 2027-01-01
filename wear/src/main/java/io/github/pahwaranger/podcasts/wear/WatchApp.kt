package io.github.pahwaranger.podcasts.wear

import android.app.Application
import android.content.ComponentName
import android.net.Network
import android.os.SystemClock
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.google.android.gms.wearable.WearableListenerService
import io.github.pahwaranger.podcasts.download.AudioFiles
import io.github.pahwaranger.podcasts.feed.SignIn
import io.github.pahwaranger.podcasts.playback.Loudness
import io.github.pahwaranger.podcasts.playback.MusicLoudness
import io.github.pahwaranger.podcasts.playback.Playback
import io.github.pahwaranger.podcasts.playback.ServicePlayback
import io.github.pahwaranger.podcasts.playback.SleepTimer
import io.github.pahwaranger.podcasts.update.AndroidInstaller
import io.github.pahwaranger.podcasts.update.AnyConnection
import io.github.pahwaranger.podcasts.update.Installer
import io.github.pahwaranger.podcasts.update.UpdateState
import io.github.pahwaranger.podcasts.update.Updater
import io.github.pahwaranger.podcasts.update.Updating
import io.github.pahwaranger.podcasts.watch.GoogleWire
import io.github.pahwaranger.podcasts.watch.Wire
import java.io.File
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import okhttp3.Dns
import okhttp3.OkHttpClient

/** Builds the watch app's shared parts. Tests replace the ones marked open. */
open class WatchApp : Application(), Updating {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    protected open val wire: Wire by lazy { GoogleWire(this, GoogleWire.PHONE, lookAgain = 15.seconds) }
    val store by lazy { WatchStore(getSharedPreferences("watch", MODE_PRIVATE)) }
    protected open val keepJobs: KeepJobs by lazy { WorkKeepJobs(this) }
    private val http by lazy { OkHttpClient.Builder().addInterceptor(SignIn).build() }
    private val files by lazy { AudioFiles(File(noBackupFilesDir, "episodes"), http) }
    val keeper by lazy { Keeper(files, store, keepJobs, scope) }
    open val playback: Playback by lazy {
        ServicePlayback(this, scope, WatchPlaybackService::class.java, connected = false) { id, position ->
            model.record(id, position, null)
            model.tell()
        }
    }
    val sleepTimer by lazy { SleepTimer(playback, scope, SystemClock::elapsedRealtime) }
    protected open val headphones: StateFlow<Boolean> by lazy { headphonesOf(this) }
    protected open val loudness: Loudness by lazy { MusicLoudness(this) }
    val model: WatchModel by lazy { WatchModel(wire, store, keeper, playback, sleepTimer, headphones, loudness, scope) }

    open val version: String by lazy { packageManager.getPackageInfo(packageName, 0).versionName.orEmpty() }
    protected open val installer: Installer by lazy { AndroidInstaller(this) }
    override var onScreen = false
    override val updater by lazy {
        Updater(
            "podcasts-watch", version, { Updater.RELEASES }, AnyConnection(http), WifiConnection(this), File(cacheDir, "update"), getSharedPreferences("updates", MODE_PRIVATE),
            installer,
            // Home shows it.
            tell = {},
            scope,
        )
    }

    /** What the watch face knows of new versions. */
    open val updates: StateFlow<UpdateState> get() = updater.state

    protected open fun lookForUpdates() = UpdateWorker.schedule(this)

    open fun lookForUpdatesNow() = updater.checkQuietly()

    fun httpOver(network: Network): OkHttpClient =
        http.newBuilder().socketFactory(network.socketFactory).dns(Dns { network.getAllByName(it).toList() }).build()

    override fun onCreate() {
        super.onCreate()
        lookForUpdates()
        scope.launch {
            combine(model.now, model.library) { now, library -> tileOf(now, library, System.currentTimeMillis()) }.distinctUntilChanged().drop(1)
                .collect { TileService.getUpdater(this@WatchApp).requestUpdate(PodcastsTile::class.java) }
        }
        scope.launch {
            val watchFace = ComplicationDataSourceUpdateRequester.create(this@WatchApp, ComponentName(this@WatchApp, PodcastsComplication::class.java))
            combine(model.now, model.library, updates) { now, library, update ->
                complicationOf(now, library, update.available != null, System.currentTimeMillis())
            }.distinctUntilChanged { old, new -> old.goesOnAs(new) }.drop(1).collect { watchFace.requestUpdateAll() }
        }
    }
}

/**
 * Android starts the app for this when something changes on the phone, so that the watch saves the right episodes, and the
 * tile and the watch face are up to date.
 */
class PhoneNews : WearableListenerService()
