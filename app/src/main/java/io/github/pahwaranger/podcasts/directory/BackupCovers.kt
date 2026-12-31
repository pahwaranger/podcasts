package io.github.pahwaranger.podcasts.directory

import android.content.SharedPreferences
import androidx.core.content.edit
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.request.SuccessResult
import io.github.pahwaranger.podcasts.data.PodcastDao
import io.github.pahwaranger.podcasts.data.Show
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Shows Apple's copy of a show's cover when the show's own doesn't load, such as when a network blocks the server that
 * it is on. The addresses of the copies are [saved], so that each show is looked up only once.
 */
class BackupCovers(
    private val dao: PodcastDao,
    private val directory: () -> PodcastDirectory,
    private val saved: SharedPreferences,
) : Interceptor {
    /** The copies that stand in for covers that failed, until the app restarts. */
    private val standIns = ConcurrentHashMap<String, String>()
    private val notListed: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    private val lookups = ConcurrentHashMap<Long, Mutex>()

    /** The address to load a show's cover from: its own, unless that failed and there is a copy. */
    fun standInFor(url: String): String = standIns[url] ?: url

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = chain.request.data as? String ?: return chain.proceed()
        // A server that can't be reached can take long to fail, so it isn't tried first every time.
        standIns[url]?.let { copy ->
            val result = chain.load(copy)
            if (result is SuccessResult) return result
            standIns.remove(url)
        }
        val own = chain.proceed()
        if (own !is ErrorResult) return own
        val show = dao.showWithCover(url) ?: return own
        val copy = copyFor(show) ?: return own
        val result = chain.load(copy)
        if (result !is SuccessResult) {
            // The copy may have moved, so it is looked up again next time.
            saved.edit { remove(show.id.toString()) }
            return own
        }
        standIns[url] = copy
        return result
    }

    private suspend fun Interceptor.Chain.load(url: String) = withRequest(request.newBuilder().data(url).build()).proceed()

    /** Several places can want the same cover at once, and Apple limits how often it can be asked. */
    private suspend fun copyFor(show: Show): String? = lookups.getOrPut(show.id) { Mutex() }.withLock {
        val key = show.id.toString()
        saved.getString(key, null)?.let { return it }
        if (show.id in notListed) return null
        val copy = try {
            directory().cover(show.feedUrl, show.title, show.author)
        } catch (_: IOException) {
            return null
        }
        if (copy == null) notListed += show.id else saved.edit { putString(key, copy) }
        copy
    }
}
