package io.github.pahwaranger.podcasts.wear

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.pahwaranger.podcasts.update.Connection
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** Looks for a new version of the watch app twice a day. */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.Main) {
        if ((applicationContext as WatchApp).updater.checkInBackground()) Result.success() else Result.retry()
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS)
                .setInitialDelay(1, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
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
