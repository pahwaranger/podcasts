package io.github.pahwaranger.podcasts.data

import io.github.pahwaranger.podcasts.directory.FoundEpisode
import io.github.pahwaranger.podcasts.feed.FeedParser
import io.github.pahwaranger.podcasts.feed.ListedShow
import io.github.pahwaranger.podcasts.feed.NotAFeedException
import io.github.pahwaranger.podcasts.feed.ParsedFeed
import io.github.pahwaranger.podcasts.feed.plainText
import io.github.pahwaranger.podcasts.feed.signInTo
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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

    /** A private feed that wants a name and password, or that turned them down. */
    data object NeedsSignIn : SubscribeResult
    data object Unreachable : SubscribeResult
}

/** How many shows couldn't be reached or read, with their titles, and how many episodes came out since the last time. */
data class Refreshed(val failed: Int, val new: Int, val failedShows: List<String> = emptyList())

/** The stored show, or what went wrong. */
data class Opened(val showId: Long?, val problem: SubscribeResult?)

class PodcastRepository(
    private val dao: PodcastDao,
    private val http: OkHttpClient,
    /** Told about episodes that came out since a show was last checked, newest first. */
    private val onNewEpisodes: suspend (showId: Long, episodes: List<Long>) -> Unit = { _, _ -> },
    private val limit: EpisodeLimit? = null,
) {
    /** The shows you subscribe to, as [feedKey]s, so that lists from elsewhere can mark them. */
    val subscribed: Flow<Set<String>> = dao.shows().map { shows -> shows.mapTo(mutableSetOf()) { feedKey(it.feedUrl) } }

    /** What the feed that was opened last says about its episodes, by guid. People often look at several of a show's. */
    private class FeedNotes(val feedKey: String, val notes: Map<String, String>)
    @Volatile private var opened: FeedNotes? = null

    suspend fun subscribe(link: String): SubscribeResult {
        val url = feedUrl(link) ?: return SubscribeResult.InvalidLink
        val known = dao.showByFeedKey(feedKey(url.toString()))
        if (known != null) {
            if (known.subscribed) return SubscribeResult.AlreadySubscribed(known.title)
            // It was opened or unsubscribed from earlier, so what is stored will do until [catchUp].
            dao.follow(known.id)
            return SubscribeResult.Subscribed(known.title)
        }
        return load(url, subscribe = true).problem ?: SubscribeResult.Subscribed(
            checkNotNull(dao.showByFeedKey(feedKey(url.toString()))).title,
        )
    }

    suspend fun unsubscribe(showId: Long) = dao.setSubscribed(showId, false)

    /** Takes back [unsubscribe], which leaves the inbox as it was. */
    suspend fun resubscribe(showId: Long) = dao.setSubscribed(showId, true)

    suspend fun showFor(link: String): Show? = feedUrl(link)?.let { dao.showByFeedKey(feedKey(it.toString())) }

    /** Reads a show's feed and stores what it says, without subscribing. */
    suspend fun open(link: String): Opened {
        val url = feedUrl(link) ?: return Opened(null, SubscribeResult.InvalidLink)
        return load(url, subscribe = false)
    }

    /**
     * Stores an episode that the directory found, along with its show, and returns its id. Feeds often drop old
     * episodes that the directory still knows, so one that is missing from its feed is stored as the directory has it.
     *
     * The feed of a show you don't subscribe to isn't checked again for an episode that is stored already. It may have
     * been stored without its cover, so the directory's fills in.
     *
     * Its full notes are stored too, if its feed was just read.
     */
    suspend fun open(found: FoundEpisode): Long? = store(found)?.also { id ->
        found.ownImageUrl?.let { dao.addCover(id, it) }
        val row = dao.episode(id).first()
        if (row != null && row.episode.lacksNotes) justRead(row)?.let { dao.setNotes(id, it) }
    }

    private suspend fun store(found: FoundEpisode): Long? {
        suspend fun stored(showId: Long) = dao.findEpisode(showId, found.guid, found.audioUrl)
        val known = showFor(found.feedUrl)?.id
        known?.let { stored(it) }?.let { return it }
        val showId = open(found.feedUrl).showId ?: known ?: return null
        stored(showId)?.let { return it }
        dao.mergeEpisodes(showId, listOf(found.toEpisode()))
        // The feed doesn't have it, so its notes can't be loaded later.
        return stored(showId)?.also { dao.setNotes(it, found.notes) }
    }

    /** Subscribes to all the listed shows straight away and returns the new ones. Their episodes come with [refresh]. */
    suspend fun import(listed: List<ListedShow>): List<Show> = dao.addSubscriptions(
        listed.map { Show(feedUrl = it.feedUrl, title = it.title, author = "", description = "", imageUrl = null) },
    )

    /** Loads what a show has published since it was stored, once you have subscribed. */
    suspend fun catchUp(link: String) {
        showFor(link)?.takeIf { it.subscribed }?.let { refresh(listOf(it), starting = true) }
    }

    /**
     * The full notes of an episode that is stored without them, from its feed. Null if the feed doesn't have it any more.
     *
     * @throws IOException if the feed can't be reached or read.
     */
    suspend fun loadNotes(row: EpisodeWithShow): String? {
        justRead(row)?.let { return it }
        val url = row.showFeedUrl.toHttpUrlOrNull() ?: return null
        val feed = try { fetch(url) } catch (e: NotAFeedException) { throw IOException(e) }
        remember(url, feed)
        return justRead(row)
    }

    /** Stores an episode's full notes, if it lacks them, so that they are there without a connection. Lets it be if they can't be loaded. */
    suspend fun keepNotes(episodeId: Long) {
        val row = dao.episode(episodeId).first()?.takeIf { it.episode.lacksNotes } ?: return
        try { loadNotes(row)?.let { dao.setNotes(episodeId, it) } } catch (_: IOException) { }
    }

    private suspend fun remember(url: HttpUrl, feed: ParsedFeed) = withContext(Dispatchers.Default) {
        opened = FeedNotes(feedKey(url.toString()), feed.episodes.associate { it.guid to it.notes })
    }

    private fun justRead(row: EpisodeWithShow): String? =
        opened?.takeIf { it.feedKey == feedKey(row.showFeedUrl) }?.notes?.get(row.episode.guid)

    /**
     * Older versions stored the full notes of every episode. Reading the feeds again removes those that can be loaded
     * again. Returns whether that worked for at least some, or there was nothing to do.
     */
    suspend fun dropOldNotes(): Boolean = dao.storedShows().let { it.isEmpty() || refresh(it).failed < it.size }

    suspend fun refreshAll(): Refreshed = refresh(dao.allShows())

    /**
     * Checks the shows for new episodes. [starting] if you have only just subscribed to them.
     */
    suspend fun refresh(shows: List<Show>, starting: Boolean = false): Refreshed = coroutineScope {
        val slots = Semaphore(6)
        shows.map { show ->
            async {
                slots.withPermit {
                    try {
                        val url = show.feedUrl.toHttpUrlOrNull() ?: return@withPermit null
                        val feed = fetch(url)
                        val new = dao.refreshShow(feed.toShow(show.feedUrl).copy(id = show.id), feed.toEpisodes(url), starting, limit = limitOf(show.id))
                        if (new.isNotEmpty()) onNewEpisodes(show.id, new)
                        new.size
                    } catch (_: NotAFeedException) {
                        null
                    } catch (_: IOException) {
                        null
                    }
                }
            }
        }.awaitAll().let { new ->
            limit?.apply()
            val failed = shows.filterIndexed { i, _ -> new[i] == null }.map { it.title }
            Refreshed(failed = failed.size, new = new.sumOf { it ?: 0 }, failedShows = failed)
        }
    }

    private fun limitOf(showId: Long?) = if (limit == null || (showId != null && showId in limit.whole)) ALL_EPISODES else limit.current

    /**
     * Stores all episodes of a show, whatever the limit, until [hideOlder] and the next refresh after that. Returns false
     * if its feed can't be read.
     */
    suspend fun showOlder(show: Show): Boolean {
        limit?.whole?.add(show.id)
        return (refresh(listOf(show)).failed == 0).also { if (!it) hideOlder(show.id) }
    }

    /** Leaves them stored for now, because you may have just pressed play on one. */
    fun hideOlder(showId: Long) { limit?.whole?.remove(showId) }

    /** Loads the episodes that a higher limit has room for. */
    suspend fun fillUp() {
        val current = limit?.current ?: return
        val short = dao.stock().first().filter { it.subscribed && it.leftOut > 0 && it.stored < current }.mapTo(mutableSetOf()) { it.showId }
        if (short.isNotEmpty()) refresh(dao.allShows().filter { it.id in short })
    }

    private suspend fun load(url: HttpUrl, subscribe: Boolean): Opened {
        val feed = try {
            fetch(url)
        } catch (_: NotAFeedException) {
            return Opened(null, SubscribeResult.NotAPodcast)
        } catch (_: NeedsSignInException) {
            return Opened(null, SubscribeResult.NeedsSignIn)
        } catch (_: IOException) {
            return Opened(null, SubscribeResult.Unreachable)
        }
        remember(url, feed)
        val known = dao.showByFeedKey(feedKey(url.toString()))?.id
        val stored = dao.addShow(feed.toShow(url.toString()).copy(subscribed = subscribe), feed.toEpisodes(url), limitOf(known))
        limit?.applySoon()
        if (stored.newEpisodes.isNotEmpty()) onNewEpisodes(stored.id, stored.newEpisodes)
        return Opened(stored.id, null)
    }

    private suspend fun fetch(url: HttpUrl): ParsedFeed = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (response.code == 401) throw NeedsSignInException()
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            FeedParser.parse(response.body.byteStream())
        }
    }

    private fun ParsedFeed.toShow(feedUrl: String) =
        Show(feedUrl = feedUrl, title = title, author = author, description = description, imageUrl = imageUrl)

    /** Not on the main thread, because some shows have thousands of episodes and the screen would stand still. */
    private suspend fun ParsedFeed.toEpisodes(feedUrl: HttpUrl) = withContext(Dispatchers.Default) {
        episodes.map {
            Episode(
                showId = 0,
                guid = it.guid,
                title = it.title,
                notes = it.notes,
                summary = plainText(it.notes).take(SUMMARY_LENGTH),
                audioUrl = feedUrl.signInTo(it.audioUrl),
                publishedAt = it.publishedAt,
                durationMs = it.durationMs,
                imageUrl = it.imageUrl,
            )
        }
    }
}

private class NeedsSignInException : IOException("HTTP 401")

/** A feed's address without http or https, because the same feed is often listed both ways. */
fun feedKey(feedUrl: String): String = feedUrl.substringAfter("://")

/** Accepts what people paste: missing "https://", the old "feed:" prefix, stray spaces. */
fun feedUrl(link: String): HttpUrl? {
    val bare = link.trim().replace(Regex("^(feed|itpc|pcast):(//)?", RegexOption.IGNORE_CASE), "")
    if (bare.isEmpty() || bare.any(Char::isWhitespace)) return null
    val url = (if ("://" in bare) bare else "https://$bare").toHttpUrlOrNull() ?: return null
    return url.takeIf { it.host == "localhost" || '.' in it.host || ':' in it.host }
}
