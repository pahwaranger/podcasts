package io.github.pahwaranger.podcasts.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.IntentCompat
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** An application that keeps itself up to date. */
interface Updating {
    val updater: Updater

    /** Whether one of the app's screens is showing. */
    val onScreen: Boolean
}

/**
 * Installs an update of the app over itself.
 *
 * From Android 12 on, that needs no tap once you have let the app install apps, as long as the update targets a recent
 * Android version. Each new Android version raises which one, so keep targetSdk up to date. See
 * `PackageInstaller.SessionParams.setRequireUserAction` in Android's documentation.
 */
class AndroidInstaller(private val context: Context) : Installer {
    override val allowed get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && context.packageManager.canRequestPackageInstalls()

    override suspend fun install(apk: File, byHand: Boolean) = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        params.setSize(apk.length())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        try {
            // Left over from a time that Android asked and got no answer.
            installer.mySessions.forEach { installer.abandonSession(it.sessionId) }
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                session.openWrite("app", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val result = Intent(context, InstallResult::class.java).putExtra(InstallResult.BY_HAND, byHand)
                // Android adds the result to it.
                val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                session.commit(PendingIntent.getBroadcast(context, id, result, PendingIntent.FLAG_UPDATE_CURRENT or mutable).intentSender)
            }
        } catch (e: SecurityException) {
            throw IOException("Android refused the update", e)
        }
    }
}

/** Hears how an install went. When it works, that is the new version of the app, which has nothing left to do. */
class InstallResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as Updating
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> app.updater.declined()
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (question != null && app.onScreen && intent.getBooleanExtra(BY_HAND, false)) {
                    // Closing the question without an answer tells nobody, so the app is ready for another try from here on.
                    app.updater.declined()
                    context.startActivity(question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    app.updater.needsTap()
                }
            }
            else -> app.updater.failed()
        }
    }

    internal companion object {
        const val BY_HAND = "by_hand"
    }
}
