package io.github.pahwaranger.podcasts.wear

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.pahwaranger.podcasts.update.Connection
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

/** Looks for a new version of the watch app twice a day, while the watch charges. */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.Main) {
        val app = applicationContext as WatchApp
        // The app may only just have started for this, and not know yet which versions you want.
        val library = withTimeoutOrNull(10_000) { app.model.library.filterNotNull().first() }
        if (library != null && app.updater.runInBackground()) Result.success() else Result.retry()
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS)
                .setInitialDelay(1, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiresCharging(true).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("update-app", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

/** Over the phone's Bluetooth connection, an update would take far too long. */
class WifiConnection(private val app: WatchApp) : Connection {
    private class Done<T>(val value: T)

    override suspend fun <T> use(work: suspend (OkHttpClient) -> T): T =
        (onWifi(app) { Done(work(app.httpOver(it))) } ?: throw IOException("There is no Wi-Fi")).value
}
