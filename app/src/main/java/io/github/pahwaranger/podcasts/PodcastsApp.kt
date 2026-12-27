package io.github.pahwaranger.podcasts

import android.app.Application
import androidx.room.Room
import io.github.pahwaranger.podcasts.data.PodcastDatabase
import io.github.pahwaranger.podcasts.data.PodcastRepository
import io.github.pahwaranger.podcasts.playback.Playback
import io.github.pahwaranger.podcasts.playback.ProgressRecorder
import io.github.pahwaranger.podcasts.playback.ServicePlayback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient

/** Builds the app's shared parts. Tests replace the ones marked open. */
open class PodcastsApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    protected open val database by lazy {
        Room.databaseBuilder(this, PodcastDatabase::class.java, "podcasts.db").build()
    }
    val dao by lazy { database.podcasts() }
    val progress by lazy { ProgressRecorder(dao) }
    val repository by lazy { PodcastRepository(dao, OkHttpClient()) }
    open val playback: Playback by lazy { ServicePlayback(this, scope, progress) }
}
