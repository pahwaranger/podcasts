package io.github.pahwaranger.podcasts.data

import android.database.sqlite.SQLiteException
import android.util.Log
import io.github.pahwaranger.podcasts.Settings
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** In place of a number of episodes. */
const val ALL_EPISODES = Int.MAX_VALUE

/** Android backs up nothing of an app that has more than this. */
const val BACKUP_BYTES = 25_000_000L

/** How many of each show's episodes can be stored, from the fewest to all. */
val EPISODE_LIMITS: List<Int> = (10..100 step 10) + (200..1_000 step 100) + ALL_EPISODES

/** What the database holds, and how large it would be with another limit. */
class Contents(val shows: List<Stock>, private val used: Long) {
    /** About right, because the episodes that aren't stored can be longer or shorter than the ones that are. */
    fun bytes(limit: Int): Long = used + shows.sumOf { show ->
        (minOf(show.all, limit) - show.stored) * (show.bytes * PAGES + ROW)
    }.toLong()

    /** Your podcasts, those with the most episodes first. */
    val subscribed: List<Stock> = shows.filter { it.subscribed }.sortedByDescending { it.all }

    private companion object {
        /** Measured in a database of 5,706 episodes. What isn't text takes up [ROW], and blocks aren't quite full. */
        const val PAGES = 1.1
        const val ROW = 70
    }
}

/** The stored episodes that a limit could forget. */
class Older(places: List<Place>) {
    /** How many newer ones their shows have. */
    private val newer: Map<Long, List<Int>> = places.groupBy { it.showId }.mapValues { (_, show) -> show.indices.filter { show[it].canGo } }

    /** How many would go. */
    fun count(limit: Int): Int = newer.keys.sumOf { count(limit, it) }

    /** How many of one show's would go. */
    fun count(limit: Int, showId: Long): Int = newer[showId].orEmpty().count { it >= limit }
}

/** Keeps the database small enough for Android to back it up, by storing only the latest episodes of each show. */
class EpisodeLimit(
    private val dao: PodcastDao, private val settings: Settings, private val scope: CoroutineScope,
    private val space: suspend () -> Space, private val shrink: suspend () -> Unit,
) {
    private val applying = Mutex()

    /** Shows whose older episodes are on the screen, so that all of them stay. */
    val whole: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    val current get() = (if (settings.autoEpisodeLimit.value) settings.foundEpisodeLimit else settings.episodeLimit).value

    private val counted: Flow<Contents> = dao.stock().map { Contents(it, space().used) }

    /** For the screen. Remembers the last one, so that a page you come back to looks the way you left it. */
    val contents: StateFlow<Contents?> = counted.stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    val older: Flow<Older> = flow { emitAll(dao.places(System.currentTimeMillis())) }.map(::Older).flowOn(Dispatchers.Default)

    /** The limit that applies, whoever chose it. */
    val flow: Flow<Int> = combine(settings.autoEpisodeLimit.flow, settings.foundEpisodeLimit.flow, settings.episodeLimit.flow) { auto, found, own ->
        if (auto) found else own
    }

    /** Finds the limit, if that is left to the app, and forgets what is over it. */
    suspend fun apply() = applying.withLock {
        val contents = counted.first()
        if (settings.autoEpisodeLimit.value) {
            val found = find(contents, settings.foundEpisodeLimit.value)
            if (found != settings.foundEpisodeLimit.value) settings.foundEpisodeLimit.set(found)
        }
        val limit = current
        for (show in contents.shows) if (show.stored > limit && show.showId !in whole) dao.forgetOlder(show.showId, limit)
        val (used, spare) = space()
        if (spare <= used / 20) return@withLock
        try {
            shrink()
        } catch (e: SQLiteException) {
            Log.w("EpisodeLimit", "Can't shrink the database", e)
        }
    }

    /** Does the same without keeping you waiting, such as for the word that you are subscribed. */
    fun applySoon() { scope.launch(Dispatchers.Default) { apply() } }

    companion object {
        /** Leaves room for the settings, and for the latest changes, which SQLite keeps in a file of their own. */
        private const val MOST_BYTES = 24_000_000L

        /** The limit goes up again only below this, so that it doesn't go up and down all the time. */
        private const val ROOM_AGAIN_BYTES = 23_000_000L

        fun find(contents: Contents, now: Int): Int {
            fun most(bytes: Long) = EPISODE_LIMITS.lastOrNull { contents.bytes(it) < bytes } ?: EPISODE_LIMITS.first()
            return most(MOST_BYTES).let { if (it <= now) it else maxOf(now, most(ROOM_AGAIN_BYTES)) }
        }
    }
}
