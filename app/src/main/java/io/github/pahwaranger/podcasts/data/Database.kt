package io.github.pahwaranger.podcasts.data

import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.DatabaseView
import androidx.room.DeleteColumn
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.AutoMigrationSpec
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

@Entity(tableName = "shows", indices = [Index("feedUrl", unique = true)])
data class Show(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val feedUrl: String,
    val title: String,
    val author: String,
    val description: String,
    val imageUrl: String?,
    /** False for a show you have only looked at. It is stored so that its episodes can be opened and played. */
    @ColumnInfo(defaultValue = "1") val subscribed: Boolean = true,
    /** Whether to download its new episodes as they come out. */
    @ColumnInfo(defaultValue = "0") val autoDownload: Boolean = false,
    /** Whether to queue its new episodes as they come out. */
    @ColumnInfo(defaultValue = "0") val autoQueue: Boolean = false,
    /** How many episodes its feed lists that aren't stored, because of the [EpisodeLimit]. */
    @ColumnInfo(defaultValue = "0") val leftOut: Int = 0,
)

/** Finds the history of the stored episode with this [StoredEpisode.id]. */
private const val ENTRY =
    "showId = (SELECT showId FROM episodes WHERE id = :id) AND guid = (SELECT guid FROM episodes WHERE id = :id)"

/** What a feed says about an episode. What you did with it is in [History], because that outlives this. */
@Entity(
    tableName = "episodes",
    foreignKeys = [ForeignKey(Show::class, ["id"], ["showId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("showId", "guid", unique = true), Index("publishedAt")],
)
data class StoredEpisode(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val showId: Long,
    val guid: String,
    val title: String,
    val notes: String,
    val summary: String,
    val audioUrl: String,
    val publishedAt: Long,
    val durationMs: Long?,
    val imageUrl: String?,
    @ColumnInfo(defaultValue = "1") val inInbox: Boolean,
)

/**
 * What you played, started or marked as played. An entry stays when its episode is deleted, and belongs to it again once it
 * is stored again, such as after you come back to a show. A show with an entry can't be deleted, so that its id stays the same.
 */
@Entity(
    tableName = "history",
    primaryKeys = ["showId", "guid"],
    foreignKeys = [ForeignKey(Show::class, ["id"], ["showId"])],
    indices = [Index("lastPlayedAt")],
)
data class History(
    val showId: Long,
    val guid: String,
    val title: String,
    val publishedAt: Long,
    val durationMs: Long?,
    val positionMs: Long,
    val played: Boolean,
    val lastPlayedAt: Long?,
    val playedAt: Long?,
)

/** What [Episode] reads. */
private const val EPISODES_HEARD =
    "SELECT e.id, e.showId, e.guid, e.title, e.notes, e.summary, e.audioUrl, e.publishedAt, IFNULL(h.durationMs, e.durationMs) AS durationMs, " +
        "IFNULL(h.positionMs, 0) AS positionMs, IFNULL(h.played, 0) AS played, h.lastPlayedAt, h.playedAt, e.imageUrl, e.inInbox " +
        "FROM episodes e LEFT JOIN history h ON h.showId = e.showId AND h.guid = e.guid"

/** A stored episode with what you did with it. */
@DatabaseView(EPISODES_HEARD, viewName = "episodes_heard")
data class Episode(
    val id: Long = 0,
    val showId: Long,
    val guid: String,
    val title: String,
    /**
     * Show notes as the feed wrote them, usually HTML. They are most of the database, so only some episodes have them
     * here (see [PodcastDao.mergeEpisodes]). When this is empty and the [summary] isn't, the feed has the rest.
     */
    val notes: String,
    /** The notes as plain text, for lists. */
    val summary: String,
    val audioUrl: String,
    val publishedAt: Long,
    val durationMs: Long?,
    val positionMs: Long = 0,
    val played: Boolean = false,
    /** When it was last listened to, or null if never. */
    val lastPlayedAt: Long? = null,
    /** When it was finished or marked as played, or null if it isn't played. */
    val playedAt: Long? = null,
    /** Its own cover, if it has one. */
    val imageUrl: String? = null,
    /** Whether Home lists it for as long as it isn't played. Clearing the inbox or queueing the episode turns this off. */
    val inInbox: Boolean = true,
) {
    /** Whether it has notes that aren't stored. */
    val lacksNotes get() = notes.isEmpty() && summary.isNotEmpty()

    fun stored() = StoredEpisode(id, showId, guid, title, notes, summary, audioUrl, publishedAt, durationMs, imageUrl, inInbox)
}

/** How many episodes a show brings to the inbox when you subscribe. */
const val FIRST_IN_INBOX = 3

/** How long a summary can be. A longer one is cut off there. */
const val SUMMARY_LENGTH = 300

/** How a feed calls a stored episode. */
data class StoredGuid(val id: Long, val guid: String)

/** What tells an episode apart when its feed gives it another guid. */
data class Known(val guid: String, val title: String, val publishedAt: Long)

/** An episode you heard of a show that you don't subscribe to. */
data class HeardElsewhere(val showId: Long, val guid: String, val title: String)

/** History goes back a week, or this many episodes if that is more. */
const val LEAST_HISTORY = 10

/** Also decides how long an episode that you heard stays stored, so that History can open and play it. */
const val HISTORY_MS = 7 * 24 * 3_600_000L

/**
 * The episodes that stay whether or not their feed lists them, and whether or not you subscribe: those that are queued,
 * downloaded, on Home or in History, and the one in the player. History doesn't count what is above it on the same page.
 */
private const val KEPT =
    "id IN (SELECT episodeId FROM queue) OR id IN (SELECT episodeId FROM downloads) " +
        "OR id IN (SELECT e.id FROM episodes_heard e JOIN shows s ON s.id = e.showId WHERE e.inInbox AND NOT e.played AND s.subscribed) " +
        "OR id IN (SELECT id FROM episodes_heard WHERE lastPlayedAt > :now - $HISTORY_MS) " +
        "OR id IN (SELECT id FROM episodes_heard WHERE lastPlayedAt IS NOT NULL AND id NOT IN (SELECT episodeId FROM queue) " +
        "ORDER BY lastPlayedAt DESC, id LIMIT $LEAST_HISTORY + 1) " +
        "OR id IN (SELECT id FROM episodes_heard WHERE lastPlayedAt IS NOT NULL AND NOT played ORDER BY lastPlayedAt DESC LIMIT 1)"

/** How many of a show's episodes are [stored] and [leftOut], and how many [bytes] the text of a stored one takes up on average. */
data class Stock(val showId: Long, val title: String, val imageUrl: String?, val subscribed: Boolean, val stored: Int, val leftOut: Int, val bytes: Double) {
    val all: Int get() = stored + leftOut
}

/** An episode's place in its show, and whether it [canGo] if there are enough newer ones. */
data class Place(val showId: Long, val canGo: Boolean)

/** When a show's latest unplayed episode came out. */
data class LatestUnplayed(val showId: Long, val publishedAt: Long)

/** Everything that marking an episode as played changes, so that it can be undone. */
data class PlayedState(val id: Long, val positionMs: Long, val played: Boolean, val playedAt: Long?)

data class EpisodeWithShow(
    @Embedded val episode: Episode,
    val showTitle: String,
    val showImageUrl: String?,
    val showFeedUrl: String,
) {
    /** The picture a list shows for it: the [episode]'s own or the show's, or the other one if that is missing. */
    fun cover(ofEpisode: Boolean): String? = if (ofEpisode) episode.imageUrl ?: showImageUrl else showImageUrl ?: episode.imageUrl
}

/** An episode's place in the queue. The lowest position plays first. */
@Entity(
    tableName = "queue",
    foreignKeys = [ForeignKey(StoredEpisode::class, ["id"], ["episodeId"], onDelete = ForeignKey.CASCADE)],
)
data class Queued(@PrimaryKey val episodeId: Long, val position: Long)

enum class DownloadState { WAITING, DONE, FAILED, NO_SPACE }

@Entity(
    tableName = "downloads",
    foreignKeys = [ForeignKey(StoredEpisode::class, ["id"], ["episodeId"], onDelete = ForeignKey.CASCADE)],
)
data class Download(
    @PrimaryKey val episodeId: Long,
    val state: DownloadState = DownloadState.WAITING,
    /** True for a download that must not use up mobile data. */
    val wifiOnly: Boolean = false,
    val addedAt: Long,
    val finishedAt: Long? = null,
    /** Tries in a row that got nowhere. */
    val failures: Int = 0,
    /**
     * How much of this copy "Trim silence" leaves out at normal speed. Null until it is measured, and 0 if it can't be.
     * It belongs to the download, because each copy of an episode can have different adverts.
     */
    val trimmedMs: Long? = null,
)

data class DownloadRow(@Embedded val row: EpisodeWithShow, @Embedded(prefix = "download_") val download: Download)

@Dao
interface PodcastDao {
    /** The shows you subscribe to. */
    @Query("SELECT * FROM shows WHERE subscribed ORDER BY title COLLATE NOCASE")
    fun shows(): Flow<List<Show>>

    @Query("SELECT * FROM shows WHERE imageUrl = :imageUrl LIMIT 1")
    suspend fun showWithCover(imageUrl: String): Show?

    @Query("SELECT * FROM shows WHERE subscribed")
    suspend fun allShows(): List<Show>

    /** Also those you don't subscribe to. */
    @Query("SELECT * FROM shows")
    suspend fun storedShows(): List<Show>

    @Query("SELECT * FROM shows WHERE id = :id")
    fun show(id: Long): Flow<Show?>

    /** Finds a show by its feed, whether the link says http or https. */
    @Query("SELECT * FROM shows WHERE feedUrl IN ('https://' || :feedKey, 'http://' || :feedKey) LIMIT 1")
    suspend fun showByFeedKey(feedKey: String): Show?

    /** Everything a show has published, newest first. Leaves the full notes out, because lists don't show them. */
    @Query(
        "SELECT id, showId, guid, title, '' AS notes, summary, audioUrl, publishedAt, durationMs, positionMs, played, " +
            "lastPlayedAt, playedAt, imageUrl, inInbox FROM episodes_heard WHERE showId = :showId ORDER BY publishedAt DESC, id",
    )
    fun catalogue(showId: Long): Flow<List<Episode>>

    @Query("SELECT id FROM episodes WHERE showId = :showId AND (guid = :guid OR audioUrl = :audioUrl) LIMIT 1")
    suspend fun findEpisode(showId: Long, guid: String, audioUrl: String): Long?

    @Query("UPDATE shows SET subscribed = :subscribed WHERE id = :id")
    suspend fun setSubscribed(id: Long, subscribed: Boolean)

    /** Leaves only a show's latest episodes in the inbox, without those that are queued. */
    @Query(
        "UPDATE episodes SET inInbox = id IN (SELECT id FROM episodes WHERE showId = :showId ORDER BY publishedAt DESC, id LIMIT $FIRST_IN_INBOX) " +
            "AND id NOT IN (SELECT episodeId FROM queue) " +
            "WHERE showId = :showId",
    )
    suspend fun startInbox(showId: Long)

    /** Takes all but a show's latest episodes out of the inbox. Unlike [startInbox], it never brings back what you cleared. */
    @Query(
        "UPDATE episodes SET inInbox = 0 WHERE showId = :showId AND id NOT IN " +
            "(SELECT id FROM episodes WHERE showId = :showId ORDER BY publishedAt DESC, id LIMIT $FIRST_IN_INBOX)",
    )
    suspend fun trimInbox(showId: Long)

    /** Subscribes to a show that is stored already. */
    @Transaction
    suspend fun follow(showId: Long) {
        setSubscribed(showId, true)
        startInbox(showId)
    }

    @Query("DELETE FROM episodes WHERE showId IN (SELECT id FROM shows WHERE NOT subscribed) AND NOT ($KEPT)")
    suspend fun forgetUnfollowedEpisodes(now: Long)

    @Query(
        "DELETE FROM shows WHERE NOT subscribed AND NOT EXISTS (SELECT 1 FROM episodes e WHERE e.showId = shows.id) " +
            "AND NOT EXISTS (SELECT 1 FROM history h WHERE h.showId = shows.id)",
    )
    suspend fun forgetUnfollowedShows()

    /** Forgets the episodes of shows you don't subscribe to, except what you still need, and the shows that leaves with nothing. */
    @Transaction
    suspend fun forgetUnfollowed(now: Long = System.currentTimeMillis()) {
        forgetUnfollowedEpisodes(now)
        forgetUnfollowedShows()
    }

    /** What Home lists: the unplayed episodes of your shows that you haven't cleared, newest first. */
    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl, s.feedUrl AS showFeedUrl FROM episodes_heard e JOIN shows s ON s.id = e.showId " +
            "WHERE e.inInbox AND NOT e.played AND s.subscribed ORDER BY e.publishedAt DESC, e.id LIMIT 200",
    )
    fun inbox(): Flow<List<EpisodeWithShow>>

    /** The unplayed episodes of your shows, in the inbox or not, newest first. */
    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl, s.feedUrl AS showFeedUrl FROM episodes_heard e JOIN shows s ON s.id = e.showId " +
            "WHERE NOT e.played AND s.subscribed ORDER BY e.publishedAt DESC, e.id LIMIT 200",
    )
    suspend fun unplayed(): List<EpisodeWithShow>

    @Query("SELECT showId, MAX(publishedAt) AS publishedAt FROM episodes_heard WHERE NOT played GROUP BY showId")
    fun latestUnplayed(): Flow<List<LatestUnplayed>>

    /** Everything in the inbox, also what is too far down for [inbox]. */
    @Query("SELECT e.id FROM episodes_heard e JOIN shows s ON s.id = e.showId WHERE e.inInbox AND NOT e.played AND s.subscribed")
    suspend fun inboxIds(): List<Long>

    @Query("UPDATE episodes SET inInbox = :inInbox WHERE id IN (:ids)")
    suspend fun setInInboxAtOnce(ids: List<Long>, inInbox: Boolean)

    /** In parts, because older phones take at most 999 values in one go. */
    @Transaction
    suspend fun setInInbox(ids: List<Long>, inInbox: Boolean) = ids.chunked(900).forEach { setInInboxAtOnce(it, inInbox) }

    /** Empties the inbox, and returns what was in it. */
    @Transaction
    suspend fun clearInbox(): List<Long> = inboxIds().also { setInInbox(it, false) }

    /** Every episode you have played or started, of any show. Leaves the full notes out, like [catalogue]. */
    @Query(
        "SELECT e.id, e.showId, e.guid, e.title, '' AS notes, e.summary, e.audioUrl, e.publishedAt, e.durationMs, e.positionMs, e.played, " +
            "e.lastPlayedAt, e.playedAt, e.imageUrl, e.inInbox, s.title AS showTitle, s.imageUrl AS showImageUrl, s.feedUrl AS showFeedUrl " +
            "FROM episodes_heard e JOIN shows s ON s.id = e.showId WHERE e.played OR e.positionMs > 0",
    )
    fun heard(): Flow<List<EpisodeWithShow>>

    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl, s.feedUrl AS showFeedUrl FROM episodes_heard e JOIN shows s ON s.id = e.showId " +
            "WHERE e.id = :id",
    )
    fun episode(id: Long): Flow<EpisodeWithShow?>

    /** Gives an episode a cover, unless it has one. */
    @Query("UPDATE episodes SET imageUrl = :imageUrl WHERE id = :id AND imageUrl IS NULL")
    suspend fun addCover(id: Long, imageUrl: String)

    /** The last episode you played, finished or not. */
    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl, s.feedUrl AS showFeedUrl FROM episodes_heard e JOIN shows s ON s.id = e.showId " +
            "WHERE e.lastPlayedAt IS NOT NULL ORDER BY e.lastPlayedAt DESC LIMIT 1",
    )
    fun lastPlayed(): Flow<EpisodeWithShow?>

    /** What the mini player offers while nothing is loaded: the last episode you played, or the top of the queue if you finished that one. */
    fun toResume(): Flow<EpisodeWithShow?> =
        combine(lastPlayed(), queue()) { last, queue -> if (last?.episode?.played == true) queue.firstOrNull() else last }.distinctUntilChanged()

    /** What you listened to after [since], the latest first. */
    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl, s.feedUrl AS showFeedUrl FROM episodes_heard e JOIN shows s ON s.id = e.showId " +
            "WHERE e.lastPlayedAt > :since ORDER BY e.lastPlayedAt DESC, e.id LIMIT 500",
    )
    fun history(since: Long): Flow<List<EpisodeWithShow>>

    @Query("SELECT * FROM episodes_heard WHERE showId = :showId")
    suspend fun episodesOf(showId: Long): List<Episode>

    /** Gives an episode an entry in the history, unless it has one. */
    @Query(
        "INSERT OR IGNORE INTO history (showId, guid, title, publishedAt, durationMs, positionMs, played) " +
            "SELECT showId, guid, title, publishedAt, durationMs, 0, 0 FROM episodes WHERE id = :id",
    )
    suspend fun enterInHistory(id: Long)

    @Query("UPDATE history SET positionMs = :positionMs, lastPlayedAt = :now, played = 0, playedAt = NULL WHERE $ENTRY")
    suspend fun updateProgress(id: Long, positionMs: Long, now: Long)

    @Transaction
    suspend fun saveProgress(id: Long, positionMs: Long, now: Long) {
        enterInHistory(id)
        updateProgress(id, positionMs, now)
    }

    @Query("UPDATE episodes SET durationMs = :durationMs WHERE id = :id")
    suspend fun updateDuration(id: Long, durationMs: Long)

    @Query("UPDATE history SET durationMs = :durationMs WHERE $ENTRY")
    suspend fun updateHeardDuration(id: Long, durationMs: Long)

    /** The player knows the real length, which feeds often get wrong or leave out. */
    @Transaction
    suspend fun saveDuration(id: Long, durationMs: Long) {
        updateDuration(id, durationMs)
        updateHeardDuration(id, durationMs)
    }

    @Query("UPDATE history SET played = 1, positionMs = 0, lastPlayedAt = :now, playedAt = :now WHERE $ENTRY")
    suspend fun updateFinished(id: Long, now: Long)

    @Transaction
    suspend fun markFinished(id: Long, now: Long) {
        enterInHistory(id)
        updateFinished(id, now)
    }

    @Transaction
    suspend fun finishEpisode(id: Long, now: Long) {
        markFinished(id, now)
        removeFromQueue(listOf(id))
    }

    @Query("SELECT id, positionMs, played, playedAt FROM episodes_heard WHERE id = :id")
    suspend fun playedState(id: Long): PlayedState?

    @Query("SELECT id, positionMs, played, playedAt FROM episodes_heard WHERE showId = :showId AND NOT played")
    suspend fun unplayedOf(showId: Long): List<PlayedState>

    @Query("UPDATE history SET positionMs = :positionMs, played = :played, playedAt = :playedAt WHERE $ENTRY")
    suspend fun setPlayedState(id: Long, positionMs: Long, played: Boolean, playedAt: Long?)

    /** Leaves [Episode.lastPlayedAt] alone, because marking an episode isn't listening to it. */
    @Transaction
    suspend fun setPlayedStates(states: List<PlayedState>) {
        for (state in states) {
            enterInHistory(state.id)
            setPlayedState(state.id, state.positionMs, state.played, state.playedAt)
        }
        dropEmptyHistory()
    }

    /** Drops entries that say nothing, which is what is left of an episode that you only marked as played, and then unmarked. */
    @Query("DELETE FROM history WHERE NOT played AND positionMs = 0 AND lastPlayedAt IS NULL")
    suspend fun dropEmptyHistory()

    /** All of it, also of episodes that are no longer stored. */
    @Query("SELECT * FROM history ORDER BY showId, guid")
    suspend fun allHistory(): List<History>

    /** What plays next, in order. */
    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl, s.feedUrl AS showFeedUrl FROM queue q " +
            "JOIN episodes_heard e ON e.id = q.episodeId JOIN shows s ON s.id = e.showId ORDER BY q.position, e.id",
    )
    fun queue(): Flow<List<EpisodeWithShow>>

    @Query("SELECT * FROM queue")
    suspend fun queueNow(): List<Queued>

    @Query(
        "INSERT OR IGNORE INTO queue (episodeId, position) " +
            "SELECT id, (SELECT IFNULL(MAX(position), 0) + 1 FROM queue) FROM episodes WHERE id = :id",
    )
    suspend fun putLastInQueue(id: Long)

    @Query("SELECT inInbox FROM episodes WHERE id = :id")
    suspend fun isInInbox(id: Long): Boolean?

    /** Adds to the end, unless it is queued already, and takes it out of the inbox. Returns whether it was in there. */
    @Transaction
    suspend fun addToQueue(id: Long): Boolean {
        val wasInInbox = isInInbox(id) == true
        putLastInQueue(id)
        setInInbox(listOf(id), false)
        return wasInInbox
    }

    @Query("DELETE FROM queue WHERE episodeId IN (:ids)")
    suspend fun removeFromQueue(ids: List<Long>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertQueued(queued: List<Queued>)

    @Query("SELECT COUNT(*) FROM episodes WHERE id = :id")
    suspend fun isStored(id: Long): Boolean

    /** Puts episodes back where they were, unless they have been forgotten since. */
    @Transaction
    suspend fun restoreToQueue(queued: List<Queued>) = insertQueued(queued.filter { isStored(it.episodeId) })

    @Query("UPDATE queue SET position = :position WHERE episodeId = :id")
    suspend fun setQueuePosition(id: Long, position: Long)

    /** Anything queued since [ids] was read stays at the end. */
    @Transaction
    suspend fun reorderQueue(ids: List<Long>) = ids.forEachIndexed { i, id -> setQueuePosition(id, i.toLong()) }

    /** Downloads in any state, the last one asked for first. */
    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl, s.feedUrl AS showFeedUrl, " +
            "d.episodeId AS download_episodeId, d.state AS download_state, d.wifiOnly AS download_wifiOnly, " +
            "d.addedAt AS download_addedAt, d.finishedAt AS download_finishedAt, d.failures AS download_failures, " +
            "d.trimmedMs AS download_trimmedMs " +
            "FROM downloads d JOIN episodes_heard e ON e.id = d.episodeId JOIN shows s ON s.id = e.showId " +
            "ORDER BY d.addedAt DESC, e.publishedAt DESC, e.id",
    )
    fun downloads(): Flow<List<DownloadRow>>

    @Query("SELECT * FROM downloads WHERE episodeId IN (:ids)")
    suspend fun downloadsOf(ids: List<Long>): List<Download>

    @Query("SELECT * FROM downloads WHERE episodeId = :id")
    fun download(id: Long): Flow<Download?>

    @Query("SELECT * FROM downloads WHERE state = 'WAITING'")
    suspend fun waitingDownloads(): List<Download>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDownloads(downloads: List<Download>)

    /** Leaves out episodes that have been forgotten since. */
    @Transaction
    suspend fun saveDownloads(downloads: List<Download>) = insertDownloads(downloads.filter { isStored(it.episodeId) })

    @Query("DELETE FROM downloads WHERE episodeId IN (:ids)")
    suspend fun deleteDownloads(ids: List<Long>)

    /** Returns 0 if the download was cancelled in the meantime. */
    @Query("UPDATE downloads SET state = :state, finishedAt = :now, failures = :failures WHERE episodeId = :id")
    suspend fun updateDownload(id: Long, state: DownloadState, now: Long?, failures: Int = 0): Int

    /** Does nothing if the copy that finished at [finishedAt] has been removed or replaced since. */
    @Query("UPDATE downloads SET trimmedMs = :trimmedMs WHERE episodeId = :id AND finishedAt IS :finishedAt")
    suspend fun saveTrimmed(id: Long, finishedAt: Long?, trimmedMs: Long)

    @Query("UPDATE downloads SET wifiOnly = 0 WHERE state = 'WAITING'")
    suspend fun allowDownloadsOnMobileData()

    @Query("UPDATE shows SET autoDownload = :on WHERE id = :id")
    suspend fun setAutoDownload(id: Long, on: Boolean)

    @Query("UPDATE shows SET autoDownload = 0")
    suspend fun stopAutoDownloads()

    @Query("UPDATE shows SET autoQueue = :on WHERE id = :id")
    suspend fun setAutoQueue(id: Long, on: Boolean)

    @Insert suspend fun insertShow(show: Show): Long

    /**
     * Leaves [Show.subscribed] alone, since you may have changed it while the feed was loading. Writes nothing if nothing
     * is new, because every list with shows loads again after a write. Returns how many shows changed.
     */
    @Query(
        "UPDATE shows SET title = :title, author = :author, description = :description, imageUrl = :imageUrl WHERE id = :id " +
            "AND (title != :title OR author != :author OR description != :description OR imageUrl IS NOT :imageUrl)",
    )
    suspend fun updateShow(id: Long, title: String, author: String, description: String, imageUrl: String?): Int

    @Insert suspend fun insertStored(episodes: List<StoredEpisode>): List<Long>

    suspend fun insertEpisodes(episodes: List<Episode>): List<Long> = insertStored(episodes.map { it.stored() })

    @Query(
        "UPDATE episodes SET title = :title, summary = :summary, audioUrl = :audioUrl, " +
            "publishedAt = :publishedAt, imageUrl = :imageUrl WHERE id = :id",
    )
    suspend fun updateFromFeed(
        id: Long, title: String, summary: String, audioUrl: String, publishedAt: Long, imageUrl: String?,
    )

    @Query("UPDATE history SET title = :title, publishedAt = :publishedAt WHERE showId = :showId AND guid = :guid")
    suspend fun correctHistory(showId: Long, guid: String, title: String, publishedAt: Long)

    @Query("UPDATE episodes SET notes = :notes WHERE id = :id")
    suspend fun setNotes(id: Long, notes: String)

    /** A show's episodes that are downloaded or that Home lists, as [inbox] does. */
    @Query(
        "SELECT id FROM episodes WHERE showId = :showId AND (id IN (SELECT episodeId FROM downloads) OR id IN (" +
            "SELECT e.id FROM episodes_heard e JOIN shows s ON s.id = e.showId " +
            "WHERE e.inInbox AND NOT e.played AND s.subscribed ORDER BY e.publishedAt DESC, e.id LIMIT 200))",
    )
    suspend fun atHand(showId: Long): List<Long>

    /**
     * Adds what is new and corrects what changed, without touching where you are in an episode.
     *
     * Returns the ids of episodes that came out since the last time, newest first. That leaves out a show's first
     * episodes, and old ones that a feed lists again under another name. Those stay out of the inbox too, except for
     * the show's latest few.
     *
     * Stores the full notes only of episodes that are [atHand], and removes the others', which the feed still has.
     */
    @Transaction
    suspend fun mergeEpisodes(showId: Long, incoming: List<Episode>): List<Long> {
        val known = episodesOf(showId).associateBy { it.guid }
        val latest = known.values.maxOfOrNull { it.publishedAt } ?: Long.MAX_VALUE
        val unknown = incoming.filter { it.guid !in known }
        val first = (unknown + known.values).sortedByDescending { it.publishedAt }.take(FIRST_IN_INBOX).mapTo(mutableSetOf()) { it.guid }
        val added = unknown.map { it.copy(showId = showId, inInbox = it.publishedAt > latest || it.guid in first) }
        val ids = insertEpisodes(added.map { it.copy(notes = "") })
        for (new in incoming) {
            val old = known[new.guid] ?: continue
            val changed = old.title != new.title || old.summary != new.summary ||
                old.audioUrl != new.audioUrl || old.publishedAt != new.publishedAt || old.imageUrl != new.imageUrl
            if (changed) updateFromFeed(old.id, new.title, new.summary, new.audioUrl, new.publishedAt, new.imageUrl)
            if (old.title != new.title || old.publishedAt != new.publishedAt) correctHistory(showId, new.guid, new.title, new.publishedAt)
        }
        storeNotes(showId, incoming, known.values, added.zip(ids) { episode, id -> episode.guid to id }.toMap())
        return added.zip(ids).filter { (episode, _) -> episode.publishedAt > latest }
            .sortedByDescending { (episode, _) -> episode.publishedAt }.map { (_, id) -> id }
    }

    private suspend fun storeNotes(showId: Long, incoming: List<Episode>, known: Collection<Episode>, added: Map<String, Long>) {
        val atHand = atHand(showId).toSet()
        val stored = known.associateBy { it.guid }
        for (new in incoming) {
            val old = stored[new.guid]
            val id = old?.id ?: added.getValue(new.guid)
            val notes = if (id in atHand) new.notes else ""
            if (notes != old?.notes.orEmpty()) setNotes(id, notes)
        }
    }

    @Query("SELECT id, guid FROM episodes WHERE showId = :showId")
    suspend fun guidsOf(showId: Long): List<StoredGuid>

    @Query("DELETE FROM episodes WHERE id IN (:ids) AND NOT ($KEPT)")
    suspend fun forgetUnlessKept(ids: List<Long>, now: Long)

    /** Forgets the episodes that a show's feed no longer lists. A feed that lists nothing at all is more likely broken. */
    private suspend fun forgetDropped(showId: Long, feed: List<Episode>, now: Long) {
        if (feed.isEmpty()) return
        val listed = feed.mapTo(mutableSetOf()) { it.guid }
        guidsOf(showId).filter { it.guid !in listed }.map { it.id }.chunked(900).forEach { forgetUnlessKept(it, now) }
    }

    /** An episode's guid counts twice, because the index has it too. */
    @Query(
        "SELECT s.id AS showId, s.title, s.imageUrl, s.subscribed, COUNT(e.id) AS `stored`, s.leftOut, IFNULL(AVG(LENGTH(CAST(e.title AS BLOB)) + " +
            "2 * LENGTH(CAST(e.guid AS BLOB)) + LENGTH(CAST(e.summary AS BLOB)) + LENGTH(CAST(e.audioUrl AS BLOB)) + IFNULL(LENGTH(CAST(e.imageUrl AS BLOB)), 0)), 0) AS bytes " +
            "FROM shows s LEFT JOIN episodes e ON e.showId = s.id GROUP BY s.id ORDER BY s.title COLLATE NOCASE",
    )
    fun stock(): Flow<List<Stock>>

    @Query("UPDATE shows SET leftOut = :leftOut WHERE id = :id AND leftOut != :leftOut")
    suspend fun setLeftOut(id: Long, leftOut: Int)

    @Query("UPDATE shows SET leftOut = leftOut + :more WHERE id = :id")
    suspend fun addLeftOut(id: Long, more: Int)

    @Query(
        "DELETE FROM episodes WHERE showId = :showId AND id NOT IN " +
            "(SELECT id FROM episodes WHERE showId = :showId ORDER BY publishedAt DESC, id LIMIT :limit) AND NOT ($KEPT)",
    )
    suspend fun forgetOlderEpisodes(showId: Long, limit: Int, now: Long): Int

    /** Every stored episode, the newest of each show first. */
    @Query("SELECT showId, NOT ($KEPT) AS canGo FROM episodes ORDER BY showId, publishedAt DESC, id")
    fun places(now: Long): Flow<List<Place>>

    /** Forgets all but a show's latest episodes, except what you still need. Returns how many went. */
    @Transaction
    suspend fun forgetOlder(showId: Long, limit: Int, now: Long = System.currentTimeMillis()): Int =
        forgetOlderEpisodes(showId, limit, now).also { if (it > 0) addLeftOut(showId, it) }

    /**
     * What to store of a [feed]: the latest episodes, up to the [limit], and all that came out since the last time, which
     * belong in the inbox.
     */
    private suspend fun latest(showId: Long, feed: List<Episode>, limit: Int): List<Episode> {
        if (feed.size <= limit) return feed
        val last = lastPublished(showId) ?: Long.MAX_VALUE
        val latest = feed.sortedByDescending { it.publishedAt }.take(limit).mapTo(mutableSetOf()) { it.guid }
        return feed.filter { it.guid in latest || it.publishedAt > last }
    }

    @Query("SELECT MAX(publishedAt) FROM episodes WHERE showId = :showId")
    suspend fun lastPublished(showId: Long): Long?

    private suspend fun countLeftOut(showId: Long, feed: List<Episode>) {
        if (feed.isEmpty()) return
        val stored = guidsOf(showId).mapTo(mutableSetOf()) { it.guid }
        setLeftOut(showId, feed.count { it.guid !in stored })
    }

    @Query("SELECT guid, title, publishedAt FROM episodes WHERE showId = :showId UNION SELECT guid, title, publishedAt FROM history WHERE showId = :showId")
    suspend fun knownOf(showId: Long): List<Known>

    @Query("UPDATE episodes SET guid = :new WHERE showId = :showId AND guid = :old")
    suspend fun renameEpisode(showId: Long, old: String, new: String)

    @Query("UPDATE history SET guid = :new WHERE showId = :showId AND guid = :old")
    suspend fun renameHistory(showId: Long, old: String, new: String)

    /**
     * Some feeds give an episode another guid. One with the title and date of an episode that is gone is taken to be that
     * one, so that it keeps its history, and its place in the queue and the downloads.
     */
    private suspend fun followRenamed(showId: Long, feed: List<Episode>) {
        val known = knownOf(showId)
        val guids = known.mapTo(mutableSetOf()) { it.guid }
        val fresh = feed.filter { it.guid !in guids && it.publishedAt > 0 }.groupBy { it.title to it.publishedAt }
        if (known.isEmpty() || fresh.isEmpty()) return
        val listed = feed.mapTo(mutableSetOf()) { it.guid }
        val gone = known.filter { it.guid !in listed }.groupBy { it.title to it.publishedAt }
        for ((what, new) in fresh) {
            val old = gone[what]?.mapTo(mutableSetOf()) { it.guid }?.singleOrNull() ?: continue
            val guid = new.singleOrNull()?.guid ?: continue
            renameEpisode(showId, old, guid)
            renameHistory(showId, old, guid)
        }
    }

    @Query(
        "SELECT h.showId, h.guid, h.title FROM history h JOIN shows s ON s.id = h.showId " +
            "WHERE NOT s.subscribed AND s.title = :showTitle COLLATE NOCASE",
    )
    suspend fun heardUnfollowed(showTitle: String): List<HeardElsewhere>

    @Query("UPDATE shows SET feedUrl = :feedUrl WHERE id = :id")
    suspend fun moveShow(id: Long, feedUrl: String)

    /**
     * Finds a show you no longer subscribe to whose feed has moved to this one, and notes the new address. It has the same
     * name, and this feed lists an episode that you heard there.
     */
    private suspend fun followMoved(show: Show, feed: List<Episode>): Show? {
        val titles = feed.associate { it.guid to it.title }
        val old = heardUnfollowed(show.title).firstOrNull { titles[it.guid] == it.title } ?: return null
        moveShow(old.showId, show.feedUrl)
        return showByFeedKey(feedKey(show.feedUrl))
    }

    /** Adds a show, or updates the one that already has this feed. Never unsubscribes. */
    @Transaction
    suspend fun addShow(show: Show, episodes: List<Episode>, limit: Int = ALL_EPISODES): StoredShow {
        val known = showByFeedKey(feedKey(show.feedUrl)) ?: followMoved(show, episodes)
        if (known == null) {
            val id = insertShow(show)
            return StoredShow(id, mergeEpisodes(id, latest(id, episodes, limit))).also { countLeftOut(id, episodes) }
        }
        val starting = show.subscribed && !known.subscribed
        if (starting) follow(known.id)
        return StoredShow(known.id, refreshShow(show.copy(id = known.id), episodes, starting, limit = limit))
    }

    /** Subscribes to every show in the list at once, and returns the ones that are new. */
    @Transaction
    suspend fun addSubscriptions(shows: List<Show>): List<Show> = shows.mapNotNull { show ->
        val known = showByFeedKey(feedKey(show.feedUrl))
        when {
            known == null -> show.copy(id = insertShow(show))
            known.subscribed -> null
            else -> known.copy(subscribed = true).also { follow(known.id) }
        }
    }

    /**
     * [starting] if you have only just subscribed. What came out before that doesn't all belong in the inbox, and none of
     * it counts as new.
     *
     * Stores only the latest episodes, up to the [limit], besides what you still need.
     */
    @Transaction
    suspend fun refreshShow(
        show: Show, episodes: List<Episode>, starting: Boolean = false, now: Long = System.currentTimeMillis(), limit: Int = ALL_EPISODES,
    ): List<Long> {
        updateShow(show.id, show.title, show.author, show.description, show.imageUrl)
        followRenamed(show.id, episodes)
        val latest = latest(show.id, episodes, limit)
        val toStore = if (latest.size == episodes.size) episodes else {
            val stored = guidsOf(show.id).mapTo(latest.mapTo(mutableSetOf()) { it.guid }) { it.guid }
            episodes.filter { it.guid in stored }
        }
        val new = mergeEpisodes(show.id, toStore)
        if (starting) trimInbox(show.id)
        forgetDropped(show.id, latest, now)
        countLeftOut(show.id, episodes)
        return if (starting) emptyList() else new
    }
}

/** A show's id, and its episodes that came out since it was last checked. */
data class StoredShow(val id: Long, val newEpisodes: List<Long>)

data class Space(val used: Long, val spare: Long)

@Database(
    entities = [Show::class, StoredEpisode::class, History::class, Queued::class, Download::class],
    views = [Episode::class],
    version = 12,
    autoMigrations = [
        AutoMigration(1, 2), AutoMigration(2, 3), AutoMigration(3, 4), AutoMigration(4, 5), AutoMigration(5, 6),
        AutoMigration(6, 7), AutoMigration(7, 8, DropAds::class), AutoMigration(8, 9), AutoMigration(9, 10),
        AutoMigration(11, 12),
    ],
)
abstract class PodcastDatabase : RoomDatabase() {
    abstract fun podcasts(): PodcastDao

    /** The bytes that the database needs, and those it keeps from what was removed. */
    suspend fun space(): Space = withContext(Dispatchers.IO) {
        fun ask(what: String) = openHelper.writableDatabase.query("PRAGMA $what").use { it.moveToFirst(); it.getLong(0) }
        val page = ask("page_size")
        val spare = ask("freelist_count")
        Space(used = (ask("page_count") - spare) * page, spare = spare * page)
    }

    /** Gives the space of what was removed back to the phone. SQLite would keep much of it for later. */
    suspend fun shrink() = withContext(Dispatchers.IO) {
        val database = openHelper.writableDatabase
        database.execSQL("VACUUM")
        // The result is in the log file, which counts towards the backup too, until this.
        database.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
    }
}

/** The app no longer looks for ads, so what it noted about them goes. */
@DeleteColumn(tableName = "episodes", columnName = "feedBytes")
@DeleteColumn(tableName = "downloads", columnName = "ads")
class DropAds : AutoMigrationSpec

/**
 * Moves what you played out of the episodes into a table of its own. It all happens in one transaction, so if anything
 * goes wrong the database stays as it was.
 */
val MoveHistory = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE `history` (`showId` INTEGER NOT NULL, `guid` TEXT NOT NULL, `title` TEXT NOT NULL, `publishedAt` INTEGER NOT NULL, " +
                "`durationMs` INTEGER, `positionMs` INTEGER NOT NULL, `played` INTEGER NOT NULL, `lastPlayedAt` INTEGER, `playedAt` INTEGER, " +
                "PRIMARY KEY(`showId`, `guid`), FOREIGN KEY(`showId`) REFERENCES `shows`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )",
        )
        db.execSQL("CREATE INDEX `index_history_lastPlayedAt` ON `history` (`lastPlayedAt`)")
        val heard = "FROM episodes WHERE played OR positionMs > 0 OR lastPlayedAt IS NOT NULL"
        db.execSQL("INSERT INTO history SELECT showId, guid, title, publishedAt, durationMs, positionMs, played, lastPlayedAt, playedAt $heard")
        val (before, after) = listOf("SELECT COUNT(*) $heard", "SELECT COUNT(*) FROM history").map { count ->
            db.query(count).use { it.moveToFirst(); it.getLong(0) }
        }
        check(before == after) { "$after of $before entries of the history were moved" }

        // Older phones can't drop columns, so the rest moves to a new table. Nothing refers to the old one while this runs,
        // because Room turns foreign keys on only afterwards.
        db.execSQL(
            "CREATE TABLE `new_episodes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `showId` INTEGER NOT NULL, `guid` TEXT NOT NULL, " +
                "`title` TEXT NOT NULL, `notes` TEXT NOT NULL, `summary` TEXT NOT NULL, `audioUrl` TEXT NOT NULL, `publishedAt` INTEGER NOT NULL, " +
                "`durationMs` INTEGER, `imageUrl` TEXT, `inInbox` INTEGER NOT NULL DEFAULT 1, " +
                "FOREIGN KEY(`showId`) REFERENCES `shows`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL(
            "INSERT INTO new_episodes SELECT id, showId, guid, title, notes, summary, audioUrl, publishedAt, durationMs, imageUrl, inInbox FROM episodes",
        )
        // Downloads and the watch know an episode by its id, so the id of a deleted one is never used again.
        db.execSQL(
            "UPDATE sqlite_sequence SET seq = (SELECT seq FROM sqlite_sequence WHERE name = 'episodes') WHERE name = 'new_episodes'",
        )
        db.execSQL("DROP TABLE episodes")
        db.execSQL("ALTER TABLE new_episodes RENAME TO episodes")
        db.execSQL("CREATE UNIQUE INDEX `index_episodes_showId_guid` ON `episodes` (`showId`, `guid`)")
        db.execSQL("CREATE INDEX `index_episodes_publishedAt` ON `episodes` (`publishedAt`)")
        db.execSQL("CREATE VIEW `episodes_heard` AS " + EPISODES_HEARD)
    }
}
