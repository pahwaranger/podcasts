package io.github.pahwaranger.podcasts.update

import android.content.SharedPreferences
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

enum class UpdateStep { IDLE, CHECKING, CHECKED, CHECK_FAILED, DOWNLOADING, INSTALLING, INSTALL_FAILED }

/** [available] is the newest version, if it is newer than this one. */
data class UpdateState(val available: String? = null, val step: UpdateStep = UpdateStep.IDLE) {
    val busy get() = step == UpdateStep.CHECKING || step == UpdateStep.DOWNLOADING || step == UpdateStep.INSTALLING
}

/** Hands an update to Android. Tests swap in one that only remembers it. */
interface Installer {
    /** Whether Android lets the app update itself without asking each time. */
    val allowed: Boolean

    /**
     * Android ends the app when this works. If not, [Updater.failed] or [Updater.declined] hears about it. With [byHand], Android
     * may ask on the screen. Otherwise it is off if Android wants to ask.
     */
    suspend fun install(apk: File, byHand: Boolean)
}

/** Gives the updater the internet. */
interface Connection {
    /** Throws [IOException] if there is no connection to use. */
    suspend fun <T> use(work: suspend (OkHttpClient) -> T): T
}

class AnyConnection(private val http: OkHttpClient) : Connection {
    override suspend fun <T> use(work: suspend (OkHttpClient) -> T) = work(http)
}

/**
 * Keeps the app up to date from the project's releases on GitHub.
 *
 * Android itself refuses an update that isn't signed with the key of the installed app, or that is older.
 */
class Updater(
    /** What the app's files are called on GitHub, before the version. */
    private val app: String,
    private val installed: String,
    private val list: () -> String,
    private val connection: Connection,
    /** Holds the update between downloading and installing it. */
    private val folder: File,
    private val store: SharedPreferences,
    private val auto: () -> AutoUpdate,
    private val installer: Installer,
    /** Whether ending the app now would disturb someone. */
    private val inUse: () -> Boolean,
    /** Tells the user about a version that won't install by itself. */
    private val tell: (version: String) -> Unit,
    private val scope: CoroutineScope,
) {
    /** Whether Android lets updates install by themselves. */
    val mayInstall get() = installer.allowed

    private val current = Version.of(installed) ?: Version(0, 0, 0)
    private val one = Mutex()
    private val _state = MutableStateFlow(UpdateState(store.getString(AVAILABLE, null)?.takeIf(::isNewer)))
    val state: StateFlow<UpdateState> = _state

    private fun isNewer(name: String) = Version.of(name)?.let { it > current } == true

    /** Looks for a newer version, to show it. */
    fun check() = unlessBusy(UpdateStep.CHECKING) {
        try {
            found(connection.use(::read))
            step(UpdateStep.CHECKED)
        } catch (_: IOException) {
            step(UpdateStep.CHECK_FAILED)
        }
    }

    /** Installs the newest version, whatever is set, because someone asked for it. */
    fun update() = unlessBusy(UpdateStep.DOWNLOADING) {
        try {
            val apk = connection.use { http -> found(read(http))?.let { download(it, http) } }
            if (apk == null) return@unlessBusy step(UpdateStep.CHECKED)
            step(UpdateStep.INSTALLING)
            installer.install(apk, byHand = true)
        } catch (_: IOException) {
            step(UpdateStep.INSTALL_FAILED)
        }
    }

    private fun unlessBusy(first: UpdateStep, work: suspend () -> Unit) {
        if (_state.value.busy) return
        step(first)
        scope.launch { one.withLock { work() } }
    }

    /** Installs what may install by itself, and tells about the rest. Returns false if it is worth trying again soon. */
    suspend fun runInBackground(): Boolean = one.withLock {
        try {
            connection.use { http -> runWith(http) }
        } catch (_: IOException) {
            false
        }
    }

    private suspend fun runWith(http: OkHttpClient): Boolean {
        val releases = read(http)
        found(releases)
        val plan = Plan.of(releases, current, auto())
        val install = plan.install?.takeIf { installer.allowed }
        (plan.offer ?: plan.install.takeIf { install == null })?.let { offer(it.name) }
        if (install == null) return true
        if (inUse()) return false
        val apk = download(install, http)
        // The download took a while.
        if (inUse()) return false
        installer.install(apk, byHand = false)
        return true
    }

    /** Android wants a tap after all. */
    fun needsTap() {
        step(UpdateStep.IDLE)
        _state.value.available?.let(::offer)
    }

    fun declined() = step(UpdateStep.IDLE)

    fun failed() = step(UpdateStep.INSTALL_FAILED)

    private fun step(step: UpdateStep) = _state.update { it.copy(step = step) }

    /** Only once for each version. */
    private fun offer(version: String) {
        if (store.getString(TOLD, null) == version) return
        store.edit { putString(TOLD, version) }
        tell(version)
    }

    /** Remembers the newest version among [releases] and returns it, or null if this is the newest. */
    private fun found(releases: List<Release>): Release? {
        val newest = releases.filter { it.version > current }.maxByOrNull { it.version }
        _state.update { it.copy(available = newest?.name) }
        store.edit { putString(AVAILABLE, newest?.name) }
        return newest
    }

    private suspend fun read(http: OkHttpClient): List<Release> = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(list()).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            Releases.read(response.body.string(), app)
        }
    }

    /** Skips the download if the file is still here from last time. */
    private suspend fun download(release: Release, http: OkHttpClient): File = withContext(Dispatchers.IO) {
        val done = File(folder, "${release.name}.apk")
        folder.listFiles().orEmpty().filter { it != done }.forEach { it.delete() }
        if (done.exists()) return@withContext done
        folder.mkdirs()
        val part = File(folder, "${release.name}.part")
        val digest = MessageDigest.getInstance("SHA-256")
        http.newCall(Request.Builder().url(release.url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            part.outputStream().use { out ->
                val apk = response.body.byteStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = apk.read(buffer)
                    if (count < 0) break
                    out.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                }
            }
        }
        val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
        if (part.length() != release.size || (release.sha256 != null && release.sha256 != sha256)) {
            part.delete()
            throw IOException("The download is damaged")
        }
        if (!part.renameTo(done)) throw IOException("Can't keep the download")
        done
    }

    companion object {
        const val RELEASES = "https://api.github.com/repos/pahwaranger/podcasts/releases?per_page=100"
        private const val AVAILABLE = "update_available"
        private const val TOLD = "update_told"
    }
}
