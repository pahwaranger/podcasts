package io.github.pahwaranger.podcasts

import android.app.Application
import android.database.sqlite.SQLiteException
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.room.Room
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import io.github.pahwaranger.podcasts.data.MoveHistory
import io.github.pahwaranger.podcasts.data.PodcastDatabase
import io.github.pahwaranger.podcasts.data.PodcastRepository
import io.github.pahwaranger.podcasts.directory.BackupCovers
import io.github.pahwaranger.podcasts.directory.PodcastDirectory
import io.github.pahwaranger.podcasts.directory.RecentSearches
import io.github.pahwaranger.podcasts.download.DownloadJobs
import io.github.pahwaranger.podcasts.download.Downloads
import io.github.pahwaranger.podcasts.download.RegularCheck
import io.github.pahwaranger.podcasts.download.SilenceMeter
import io.github.pahwaranger.podcasts.download.WorkDownloadJobs
import io.github.pahwaranger.podcasts.feed.SignIn
import io.github.pahwaranger.podcasts.playback.Casting
import io.github.pahwaranger.podcasts.playback.GoogleCasting
import io.github.pahwaranger.podcasts.playback.MusicLoudness
import io.github.pahwaranger.podcasts.playback.Playback
import io.github.pahwaranger.podcasts.playback.PlaybackService
import io.github.pahwaranger.podcasts.playback.ProgressRecorder
import io.github.pahwaranger.podcasts.playback.ServicePlayback
import io.github.pahwaranger.podcasts.playback.ShowArt
import io.github.pahwaranger.podcasts.playback.SleepTimer
import io.github.pahwaranger.podcasts.update.AndroidInstaller
import io.github.pahwaranger.podcasts.update.AnyConnection
import io.github.pahwaranger.podcasts.update.Installer
import io.github.pahwaranger.podcasts.update.UpdateNotice
import io.github.pahwaranger.podcasts.update.UpdateWorker
import io.github.pahwaranger.podcasts.update.Updater
import io.github.pahwaranger.podcasts.update.Updating
import io.github.pahwaranger.podcasts.watch.GoogleWire
import io.github.pahwaranger.podcasts.watch.WatchLink
import io.github.pahwaranger.podcasts.watch.Wire
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

internal const val DATABASE = "podcasts.db"

/** Builds the app's shared parts. Tests replace the ones marked open. */
open class PodcastsApp : Application(), Updating, SingletonImageLoader.Factory {
    /** The installed version, such as "0.8". */
    open val version: String by lazy { packageManager.getPackageInfo(packageName, 0).versionName.orEmpty() }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    protected open val database by lazy {
        Room.databaseBuilder(this, PodcastDatabase::class.java, DATABASE).addMigrations(MoveHistory).build()
    }

    /** The bytes that everything in the database takes up. SQLite keeps its latest changes in files next to the main one. */
    suspend fun databaseSize() = withContext(Dispatchers.IO) {
        listOf("", "-wal", "-shm").sumOf { getDatabasePath(DATABASE + it).length() }
    }

    protected open fun measureStorage(): Storage? = Storage.of(this)

    /** Looks again every few seconds while a screen shows it, because removed audio goes only once it's too late to undo. */
    val storage: StateFlow<Storage?> by lazy {
        flow { while (true) { emit(measureStorage()); delay(3_000) } }
            .flowOn(Dispatchers.IO).stateIn(scope, SharingStarted.WhileSubscribed(), null)
    }

    val dao by lazy { database.podcasts() }
    val progress by lazy { ProgressRecorder(dao) }
    private val http by lazy { OkHttpClient.Builder().addInterceptor(SignIn).build() }
    val settings by lazy { Settings(getSharedPreferences("settings", MODE_PRIVATE)) }
    protected open val downloadJobs: DownloadJobs by lazy { WorkDownloadJobs(this) }

    protected open val silenceIn: suspend (File, (Float) -> Unit) -> Long = SilenceMeter::measure

    /** Kept out of backups, which are too small for audio. */
    val downloads by lazy { Downloads(dao, http, File(noBackupFilesDir, "episodes"), settings, downloadJobs, silenceIn, { repository.keepNotes(it) }) }
    val repository: PodcastRepository by lazy { PodcastRepository(dao, http, downloads::addNew) }

    /** Tests point this at a server of their own before the directory is first used. */
    internal var directoryUrl = "https://itunes.apple.com/"
    val directory by lazy { PodcastDirectory(http, directoryUrl.toHttpUrl()) }
    val covers by lazy { BackupCovers(dao, { directory }, getSharedPreferences("covers", MODE_PRIVATE)) }
    val recentSearches by lazy { RecentSearches(getSharedPreferences("searches", MODE_PRIVATE)) }
    open val casting: Casting by lazy { GoogleCasting(this) }
    open val playback: Playback by lazy {
        ServicePlayback(this, scope, PlaybackService::class.java) { id, position -> progress.record(id, position, null) }
    }

    val sleepTimer by lazy { SleepTimer(playback, scope, SystemClock::elapsedRealtime) }

    protected open val wire: Wire by lazy { GoogleWire(this, GoogleWire.WATCH) }
    val watch by lazy {
        WatchLink(wire, dao, settings, { playback }, progress, downloads, { sleepTimer }, MusicLoudness(this), ::smallPicture, scope)
    }

    /** Like [directoryUrl], but for the app's own releases. */
    internal var releasesUrl = Updater.RELEASES
    protected open val installer: Installer by lazy { AndroidInstaller(this) }
    override val updater by lazy {
        Updater(
            "podcasts", version, { releasesUrl }, AnyConnection(http), AnyConnection(http), File(cacheDir, "update"), getSharedPreferences("updates", MODE_PRIVATE),
            installer,
            tell = { UpdateNotice.show(this, it) },
            scope,
        )
    }
    override var onScreen = false

    /** Someone tapped the notification about an update, and Settings hasn't opened for it yet. */
    val showUpdate = MutableStateFlow(false)

    protected open fun lookForUpdates() = UpdateWorker.schedule(this)

    private suspend fun smallPicture(showId: Long): ByteArray? {
        val picture = ShowArt.load(this, dao.show(showId).first()?.imageUrl ?: return null, 128) ?: return null
        return ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }

    /** Tidies up what the last run left behind, once, as the app starts. */
    lateinit var tidying: Job
        private set

    /** Comes after [tidying], and can refresh every stored show. */
    lateinit var droppingOldNotes: Job
        private set

    /** Loads every picture in the app. */
    override fun newImageLoader(context: PlatformContext) = ImageLoader.Builder(context).components { add(covers) }.build()

    /** Once, after the update that stopped storing all of them. Without a connection, it waits for the next start. */
    private suspend fun dropOldNotes() {
        if (settings.oldNotesDropped.value) return
        tidying.join()
        if (!repository.dropOldNotes()) return
        try {
            database.shrink()
        } catch (e: SQLiteException) {
            Log.w("PodcastsApp", "Can't shrink the database", e)
            return
        }
        settings.oldNotesDropped.set(true)
    }

    override fun onCreate() {
        super.onCreate()
        casting.start()
        watch.start()
        lookForUpdates()
        tidying = scope.launch {
            if (settings.takeOldDownloadsOff()) dao.stopAutoDownloads()
            downloads.resume()
            dao.forgetUnfollowed()
        }
        droppingOldNotes = scope.launch { dropOldNotes() }
        scope.launch {
            combine(settings.autoDownloadAll.flow, settings.wifiOnly.flow, dao.shows()) { all, wifiOnly, shows ->
                if (shows.any { all || it.autoDownload || it.autoQueue }) RegularCheck.On(wifiOnly) else RegularCheck.Off
            }.distinctUntilChanged().collect(downloadJobs::checkRegularly)
        }
    }
}
