package io.github.pahwaranger.podcasts.data

import io.github.pahwaranger.podcasts.feed.FeedParser
import io.github.pahwaranger.podcasts.feed.NotAFeedException
import io.github.pahwaranger.podcasts.feed.ParsedFeed
import io.github.pahwaranger.podcasts.feed.plainText
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

sealed interface SubscribeResult {
    data class Subscribed(val title: String) : SubscribeResult
    data class AlreadySubscribed(val title: String) : SubscribeResult
    data object InvalidLink : SubscribeResult
    data object NotAPodcast : SubscribeResult
    data object Unreachable : SubscribeResult
}

class PodcastRepository(private val dao: PodcastDao, private val http: OkHttpClient) {
    suspend fun subscribe(link: String): SubscribeResult {
        val url = feedUrl(link) ?: return SubscribeResult.InvalidLink
        dao.showByFeed(url.toString())?.let { return SubscribeResult.AlreadySubscribed(it.title) }
        val feed = try {
            fetch(url)
        } catch (_: NotAFeedException) {
            return SubscribeResult.NotAPodcast
        } catch (_: IOException) {
            return SubscribeResult.Unreachable
        }
        dao.addShow(feed.toShow(url.toString()), feed.toEpisodes())
        return SubscribeResult.Subscribed(feed.title)
    }

    /** Checks every show for new episodes and returns how many shows couldn't be reached or read. */
    suspend fun refreshAll(): Int = coroutineScope {
        val slots = Semaphore(6)
        dao.allShows().map { show ->
            async {
                slots.withPermit {
                    try {
                        val feed = fetch(show.feedUrl.toHttpUrlOrNull() ?: return@withPermit 1)
                        dao.refreshShow(feed.toShow(show.feedUrl).copy(id = show.id), feed.toEpisodes())
                        0
                    } catch (_: NotAFeedException) {
                        1
                    } catch (_: IOException) {
                        1
                    }
                }
            }
        }.awaitAll().sum()
    }

    private suspend fun fetch(url: HttpUrl): ParsedFeed = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            FeedParser.parse(response.body.byteStream())
        }
    }

    private fun ParsedFeed.toShow(feedUrl: String) =
        Show(feedUrl = feedUrl, title = title, author = author, description = description, imageUrl = imageUrl)

    private fun ParsedFeed.toEpisodes() = episodes.map {
        Episode(
            showId = 0,
            guid = it.guid,
            title = it.title,
            notes = it.notes,
            summary = plainText(it.notes).take(300),
            audioUrl = it.audioUrl,
            publishedAt = it.publishedAt,
            durationMs = it.durationMs,
        )
    }
}

/** Accepts what people paste: missing "https://", the old "feed:" prefix, stray spaces. */
fun feedUrl(link: String): HttpUrl? {
    val bare = link.trim().replace(Regex("^(feed|itpc|pcast):(//)?", RegexOption.IGNORE_CASE), "")
    if (bare.isEmpty() || bare.any(Char::isWhitespace)) return null
    val url = (if ("://" in bare) bare else "https://$bare").toHttpUrlOrNull() ?: return null
    return url.takeIf { it.host == "localhost" || '.' in it.host || ':' in it.host }
}
