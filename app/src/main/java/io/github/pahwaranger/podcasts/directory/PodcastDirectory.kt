package io.github.pahwaranger.podcasts.directory

import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.EpisodeWithShow
import io.github.pahwaranger.podcasts.data.SUMMARY_LENGTH
import io.github.pahwaranger.podcasts.data.feedKey
import io.github.pahwaranger.podcasts.data.feedUrl
import io.github.pahwaranger.podcasts.feed.parseFeedDate
import io.github.pahwaranger.podcasts.feed.plainText
import java.io.IOException
import java.util.Collections
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject

/** [rank] is its place in the chart, if that is where it was found. */
data class FoundShow(val feedUrl: String, val title: String, val author: String, val imageUrl: String?, val rank: Int? = null)

/** An episode the directory knows about. It may belong to a show that isn't stored in the app yet. */
data class FoundEpisode(
    val feedUrl: String,
    val guid: String,
    val title: String,
    val notes: String,
    val audioUrl: String,
    val publishedAt: Long,
    val durationMs: Long?,
    val showTitle: String,
    /** The show's cover, if it is known. The directory gives an episode only its own. */
    val showImageUrl: String?,
    val imageUrl: String? = null,
    /** The directory's id for the show. */
    val showId: Long = 0,
    /** Who makes the show, if it is known. */
    val showAuthor: String = "",
) {
    /** The episode's cover, if it isn't just the show's, which is what the directory gives an episode without one. */
    val ownImageUrl get() = imageUrl.takeIf { showImageUrl != null && it != showImageUrl }

    /** With what is known about its [show]. */
    fun of(show: FoundShow?) = copy(showImageUrl = show?.imageUrl, showAuthor = show?.author.orEmpty())

    fun toEpisode() = Episode(
        showId = 0, guid = guid, title = title, notes = notes, summary = plainText(notes).take(SUMMARY_LENGTH),
        audioUrl = audioUrl, publishedAt = publishedAt, durationMs = durationMs, imageUrl = imageUrl,
    )

    /** As a list shows it, with your place in it if it is [stored]. */
    fun toRow(stored: Episode? = null): EpisodeWithShow {
        val episode = toEpisode()
        return EpisodeWithShow(
            if (stored == null) episode else episode.copy(
                id = stored.id, durationMs = stored.durationMs ?: durationMs, positionMs = stored.positionMs, played = stored.played,
            ),
            showTitle, showImageUrl, feedUrl,
        )
    }
}

/** Finds the stored episode that one from the directory is, among [rows]. */
class StoredEpisodes(rows: List<EpisodeWithShow>) {
    private val byGuid = rows.groupBy { it.episode.guid }
    private val byAudio = rows.associateBy { it.episode.audioUrl }

    /**
     * The directory and the feed can disagree on the audio address, when either adds tracking to it. Some feeds only number
     * their episodes, so the same guid must also have the same show, or the same title if the show's feed has moved.
     */
    fun find(found: FoundEpisode): Episode? = (
        byGuid[found.guid]?.firstOrNull { feedKey(it.showFeedUrl) == feedKey(found.feedUrl) || it.episode.title == found.title }
            ?: byAudio[found.audioUrl]
        )?.episode
}

data class Found(val shows: List<FoundShow> = emptyList(), val episodes: List<FoundEpisode> = emptyList()) {
    val isEmpty get() = shows.isEmpty() && episodes.isEmpty()
}

/** The top of the chart as far as it has been looked up, which is [reached] places, and the directory's ids for the shows after that. */
data class Popular(val found: Found, val left: List<Long>, val reached: Int = 0)

/**
 * Finds shows in the Apple Podcasts directory, which needs no key or account.
 *
 * Apple allows about 20 requests a minute, so answers are kept for as long as the app runs.
 */
class PodcastDirectory(
    private val http: OkHttpClient,
    private val base: HttpUrl,
    country: String = Locale.getDefault().country,
) {
    private val country = country.takeIf { it.length == 2 && it.all(Char::isLetter) }?.lowercase(Locale.ROOT) ?: "us"
    private val answers: MutableMap<String, Found> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Found>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: Map.Entry<String, Found>) = size > 50
        },
    )

    /** Throws [IOException] when the directory can't be reached. */
    suspend fun search(text: String): Found {
        val term = text.trim().replace(Regex("\\s+"), " ").lowercase()
        return answers[term] ?: coroutineScope {
            val shows = async { read(searchUrl(term, "podcast")) }
            // Matching episodes are a bonus. Failing to get them shouldn't hide the shows.
            val episodes = async {
                try {
                    read(searchUrl(term, "podcastEpisode")).episodes
                } catch (_: IOException) {
                    null
                }
            }
            val found = withShows(Found(shows.await().shows, episodes.await().orEmpty()))
            if (episodes.await() != null) answers[term] = found
            found
        }
    }

    /** Looks up the covers and authors of the shows that the episodes belong to. Without them, the episodes' own covers will do. */
    private suspend fun withShows(found: Found): Found {
        val shows = found.shows.associateByTo(mutableMapOf()) { it.feedUrl }
        val missing = found.episodes.filter { it.feedUrl !in shows && it.showId > 0 }.map { it.showId }.distinct()
        if (missing.isNotEmpty()) {
            try {
                read(lookup(missing).build()).shows.associateByTo(shows) { it.feedUrl }
            } catch (_: IOException) {
            }
        }
        return found.copy(episodes = found.episodes.map { it.of(shows[it.feedUrl]) })
    }

    /**
     * The directory's copy of a show's cover, or null if the show isn't listed. A show whose feed has moved is known by its
     * [title] and [author]. Throws [IOException] when the directory can't be reached.
     */
    suspend fun cover(feedUrl: String, title: String, author: String): String? {
        val shows = read(searchUrl(title.lowercase(), "podcast")).shows
        val show = shows.firstOrNull { feedKey(it.feedUrl) == feedKey(feedUrl) }
            ?: shows.firstOrNull { it.title.equals(title, ignoreCase = true) && it.author.equals(author, ignoreCase = true) }
        return show?.imageUrl
    }

    /** What is popular in this country: the shows in chart order, and the latest episode of each. */
    suspend fun popular(): Popular {
        val chart = base.newBuilder().addPathSegments("$country/rss/toppodcasts/limit=$CHART/json").build()
        return more(Popular(Found(), get(chart) { DirectoryParser.chart(it) }))
    }

    /** Adds the shows that come next in the chart. */
    suspend fun more(popular: Popular): Popular {
        val ids = popular.left.take(PAGE)
        if (ids.isEmpty()) return popular
        val details = lookup(ids).addQueryParameter("entity", "podcastEpisode").addQueryParameter("limit", "1").build()
        val next = get(details) { DirectoryParser.results(it, ids, popular.reached) }
        val found = Found(
            (popular.found.shows + next.shows).distinctBy { it.feedUrl }, (popular.found.episodes + next.episodes).distinctBy { it.audioUrl },
        )
        return Popular(found, popular.left.drop(PAGE), popular.reached + ids.size)
    }

    private fun lookup(ids: List<Long>) = base.newBuilder().addPathSegment("lookup")
        .addQueryParameter("id", ids.joinToString(",")).addQueryParameter("country", country)

    private fun searchUrl(term: String, entity: String) = base.newBuilder().addPathSegment("search")
        .addQueryParameter("media", "podcast").addQueryParameter("entity", entity).addQueryParameter("term", term)
        .addQueryParameter("country", country).addQueryParameter("limit", "25").build()

    private suspend fun read(url: HttpUrl): Found = get(url) { DirectoryParser.results(it) }

    private suspend fun <T> get(url: HttpUrl, parse: (String) -> T): T = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            try {
                parse(response.body.string())
            } catch (e: JSONException) {
                throw IOException("Unexpected answer from the directory", e)
            }
        }
    }

    private companion object {
        /** The most that Apple gives. It is only a list of ids, so the shows are looked up a page at a time. */
        const val CHART = 200
        const val PAGE = 30
    }
}

/** Reads the directory's answers. Anything without a public feed is left out, because the app couldn't play it. */
object DirectoryParser {
    /** The directory's ids for the shows in a chart, best first. */
    fun chart(json: String): List<Long> {
        val feed = JSONObject(json).getJSONObject("feed")
        // A chart with one entry has it bare instead of in a list.
        val entries = feed.optJSONArray("entry")?.let { list -> (0 until list.length()).map(list::getJSONObject) }
            ?: listOfNotNull(feed.optJSONObject("entry"))
        return entries.mapNotNull {
            it.optJSONObject("id")?.optJSONObject("attributes")?.optString("im:id")?.toLongOrNull()
        }
    }

    /**
     * Shows and episodes in the order given, or in the order of [ids] when a chart decides it. Those come after the first
     * [above] places. A show that is left out keeps its place, so the ranks of the others are still the chart's.
     */
    fun results(json: String, ids: List<Long> = emptyList(), above: Int = 0): Found {
        val list = JSONObject(json).getJSONArray("results")
        val items = (0 until list.length()).map(list::getJSONObject)
            .sortedBy { ids.indexOf(it.optLong("collectionId")) }
        val (episodes, shows) = items.partition { it.optString("kind") == "podcast-episode" }
        val byId = shows.associate { it.optLong("collectionId") to show(it) }
        return Found(
            shows = shows.mapNotNull { item ->
                show(item)?.copy(rank = ids.indexOf(item.optLong("collectionId")).takeIf { it >= 0 }?.let { above + it + 1 })
            }.distinctBy { it.feedUrl },
            episodes = episodes.mapNotNull { episode(it)?.of(byId[it.optLong("collectionId")]) }.distinctBy { it.audioUrl },
        )
    }

    private fun show(item: JSONObject): FoundShow? = FoundShow(
        feedUrl = item.feed() ?: return null,
        title = item.text("collectionName") ?: item.text("trackName") ?: return null,
        author = item.text("artistName").orEmpty(),
        imageUrl = item.cover(),
    )

    private fun episode(item: JSONObject): FoundEpisode? {
        if (item.text("episodeContentType") == "video") return null
        val audio = item.text("episodeUrl") ?: return null
        return FoundEpisode(
            feedUrl = item.feed() ?: return null,
            guid = item.text("episodeGuid") ?: audio,
            title = item.text("trackName") ?: return null,
            notes = item.text("description") ?: item.text("shortDescription").orEmpty(),
            audioUrl = audio,
            publishedAt = item.text("releaseDate")?.let(::parseFeedDate) ?: 0L,
            durationMs = item.optLong("trackTimeMillis").takeIf { it > 0 },
            showTitle = item.text("collectionName").orEmpty(),
            showImageUrl = null,
            imageUrl = item.cover(),
            showId = item.optLong("collectionId"),
        )
    }

    /** The largest there is. Shows and episodes come in different sizes. */
    private fun JSONObject.cover() = text("artworkUrl600") ?: text("artworkUrl160") ?: text("artworkUrl100")

    private fun JSONObject.feed() = text("feedUrl")?.let(::feedUrl)?.toString()

    private fun JSONObject.text(name: String) = if (isNull(name)) null else optString(name).trim().ifEmpty { null }
}
