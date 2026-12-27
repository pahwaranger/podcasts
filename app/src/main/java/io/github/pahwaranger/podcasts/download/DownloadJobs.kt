package io.github.pahwaranger.podcasts.download

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.pahwaranger.podcasts.PodcastsApp
import java.util.concurrent.TimeUnit

/** Whether to look for new episodes while the app is closed. */
sealed interface RegularCheck {
    data object Off : RegularCheck
    data class On(val wifiOnly: Boolean) : RegularCheck
}

/** Runs [Downloads.fetch] when there is a connection to do it on. Tests swap in one that runs it straight away. */
interface DownloadJobs {
    /** With [restart] false, leaves an episode that is already on its way alone. */
    fun start(episodeId: Long, wifiOnly: Boolean, restart: Boolean = true)
    fun cancel(episodeId: Long)
    fun checkRegularly(check: RegularCheck)
}

/** Hands the work to Android, which carries on with it when the app is closed and after the phone restarts. */
class WorkDownloadJobs(context: Context) : DownloadJobs {
    private val work = WorkManager.getInstance(context)

    override fun start(episodeId: Long, wifiOnly: Boolean, restart: Boolean) {
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(EPISODE to episodeId))
            .setConstraints(network(wifiOnly))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        val policy = if (restart) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        work.enqueueUniqueWork(name(episodeId), policy, request)
    }

    override fun cancel(episodeId: Long) { work.cancelUniqueWork(name(episodeId)) }

    override fun checkRegularly(check: RegularCheck) {
        when (check) {
            RegularCheck.Off -> work.cancelUniqueWork(CHECK)
            is RegularCheck.On -> work.enqueueUniquePeriodicWork(
                CHECK,
                ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<CheckWorker>(3, TimeUnit.HOURS).setConstraints(network(check.wifiOnly)).build(),
            )
        }
    }

    private fun name(episodeId: Long) = "download-$episodeId"

    /** "Unmetered" is Wi-Fi, or mobile data that Android knows to be unlimited. */
    private fun network(wifiOnly: Boolean) = Constraints.Builder()
        .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
        .build()

    internal companion object {
        const val EPISODE = "episode"
        private const val CHECK = "check-for-episodes"
    }
}

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PodcastsApp
        val finished = app.downloads.fetch(inputData.getLong(WorkDownloadJobs.EPISODE, 0))
        return if (finished) Result.success() else Result.retry()
    }
}

/** Looks for new episodes, which downloads those you asked for, and clears out old downloads. */
class CheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PodcastsApp
        app.repository.refreshAll()
        app.downloads.tidy()
        return Result.success()
    }
}
