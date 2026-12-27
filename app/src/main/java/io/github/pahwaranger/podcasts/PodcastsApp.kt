package io.github.pahwaranger.podcasts

import android.app.Application
import androidx.room.Room
import io.github.pahwaranger.podcasts.data.PodcastDatabase
import io.github.pahwaranger.podcasts.data.PodcastRepository
import io.github.pahwaranger.podcasts.directory.PodcastDirectory
import io.github.pahwaranger.podcasts.directory.RecentSearches
import io.github.pahwaranger.podcasts.playback.Playback
import io.github.pahwaranger.podcasts.playback.ProgressRecorder
import io.github.pahwaranger.podcasts.playback.ServicePlayback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** Builds the app's shared parts. Tests replace the ones marked open. */
open class PodcastsApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    protected open val database by lazy {
        Room.databaseBuilder(this, PodcastDatabase::class.java, "podcasts.db").build()
    }
    val dao by lazy { database.podcasts() }
    val progress by lazy { ProgressRecorder(dao) }
    private val http by lazy { OkHttpClient() }
    val repository by lazy { PodcastRepository(dao, http) }

    /** Tests point this at a server of their own before the directory is first used. */
    internal var directoryUrl = "https://itunes.apple.com/"
    val directory by lazy { PodcastDirectory(http, directoryUrl.toHttpUrl()) }
    val recentSearches by lazy { RecentSearches(getSharedPreferences("searches", MODE_PRIVATE)) }
    open val playback: Playback by lazy { ServicePlayback(this, scope, progress) }

    override fun onCreate() {
        super.onCreate()
        scope.launch { dao.forgetPreviews() }
    }
}
