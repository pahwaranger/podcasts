package io.github.pahwaranger.podcasts

import android.app.Application
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.room.Room
import io.github.pahwaranger.podcasts.data.PodcastDatabase
import io.github.pahwaranger.podcasts.data.PodcastRepository
import io.github.pahwaranger.podcasts.directory.PodcastDirectory
import io.github.pahwaranger.podcasts.directory.RecentSearches
import io.github.pahwaranger.podcasts.download.DownloadJobs
import io.github.pahwaranger.podcasts.download.Downloads
import io.github.pahwaranger.podcasts.download.RegularCheck
import io.github.pahwaranger.podcasts.download.SilenceMeter
import io.github.pahwaranger.podcasts.download.WorkDownloadJobs
import io.github.pahwaranger.podcasts.feed.SignIn
import io.github.pahwaranger.podcasts.playback.AdSkipper
import io.github.pahwaranger.podcasts.playback.MusicLoudness
import io.github.pahwaranger.podcasts.playback.Playback
import io.github.pahwaranger.podcasts.playback.PlaybackService
import io.github.pahwaranger.podcasts.playback.ProgressRecorder
import io.github.pahwaranger.podcasts.playback.ServicePlayback
import io.github.pahwaranger.podcasts.playback.ShowArt
import io.github.pahwaranger.podcasts.playback.SleepTimer
import io.github.pahwaranger.podcasts.watch.GoogleWire
import io.github.pahwaranger.podcasts.watch.WatchLink
import io.github.pahwaranger.podcasts.watch.Wire
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** Builds the app's shared parts. Tests replace the ones marked open. */
open class PodcastsApp : Application() {
    /** The installed version, such as "0.8". */
    open val version: String by lazy { packageManager.getPackageInfo(packageName, 0).versionName.orEmpty() }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    protected open val database by lazy {
        Room.databaseBuilder(this, PodcastDatabase::class.java, "podcasts.db").build()
    }
    val dao by lazy { database.podcasts() }
    val progress by lazy { ProgressRecorder(dao) }
    private val http by lazy { OkHttpClient.Builder().addInterceptor(SignIn).build() }
    val settings by lazy { Settings(getSharedPreferences("settings", MODE_PRIVATE)) }
    protected open val downloadJobs: DownloadJobs by lazy { WorkDownloadJobs(this) }

    protected open val silenceIn: suspend (File, (Float) -> Unit) -> Long = SilenceMeter::measure

    /** Kept out of backups, which are too small for audio. */
    val downloads by lazy { Downloads(dao, http, File(noBackupFilesDir, "episodes"), settings, downloadJobs, silenceIn) }
    val repository by lazy { PodcastRepository(dao, http, downloads::addNew) }

    /** Tests point this at a server of their own before the directory is first used. */
    internal var directoryUrl = "https://itunes.apple.com/"
    val directory by lazy { PodcastDirectory(http, directoryUrl.toHttpUrl()) }
    val recentSearches by lazy { RecentSearches(getSharedPreferences("searches", MODE_PRIVATE)) }
    open val playback: Playback by lazy {
        ServicePlayback(this, scope, PlaybackService::class.java) { id, position -> progress.record(id, position, null) }
    }

    val adSkipper by lazy { AdSkipper(dao, settings, scope) }
    val sleepTimer by lazy { SleepTimer(playback, scope, SystemClock::elapsedRealtime) }

    protected open val wire: Wire by lazy { GoogleWire(this, GoogleWire.WATCH) }
    val watch by lazy {
        WatchLink(wire, dao, settings, { playback }, progress, downloads, adSkipper, { sleepTimer }, MusicLoudness(this), ::smallPicture, scope)
    }

    private suspend fun smallPicture(showId: Long): ByteArray? {
        val picture = ShowArt.load(this, dao.show(showId).first()?.imageUrl ?: return null, 128) ?: return null
        return ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }

    override fun onCreate() {
        super.onCreate()
        watch.start()
        scope.launch {
            if (settings.takeOldDownloadsOff()) dao.stopAutoDownloads()
            downloads.resume()
            dao.forgetPreviews()
        }
        // Also those from before the app looked for ads, once their feed has said how big they are.
        scope.launch { dao.unsearchedDownloads().distinctUntilChanged().collect { ids -> ids.forEach { downloads.findAds(it) } } }
        scope.launch {
            combine(settings.autoDownloadAll.flow, settings.wifiOnly.flow, dao.shows()) { all, wifiOnly, shows ->
                if (shows.any { all || it.autoDownload || it.autoQueue }) RegularCheck.On(wifiOnly) else RegularCheck.Off
            }.distinctUntilChanged().collect(downloadJobs::checkRegularly)
        }
    }
}
