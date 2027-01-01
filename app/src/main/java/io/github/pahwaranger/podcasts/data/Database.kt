package io.github.pahwaranger.podcasts.data

import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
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
)

@Entity(
    tableName = "episodes",
    foreignKeys = [ForeignKey(Show::class, ["id"], ["showId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("showId", "guid", unique = true), Index("publishedAt")],
)
data class Episode(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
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
    @ColumnInfo(defaultValue = "1") val inInbox: Boolean = true,
) {
    /** Whether it has notes that aren't stored. */
    val lacksNotes get() = notes.isEmpty() && summary.isNotEmpty()
}

/** How many episodes a show brings to the inbox when you subscribe. */
const val FIRST_IN_INBOX = 3

/** How long a summary can be. A longer one is cut off there. */
const val SUMMARY_LENGTH = 300

/** How a feed calls a stored episode. */
data class StoredGuid(val id: Long, val guid: String)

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
    foreignKeys = [ForeignKey(Episode::class, ["id"], ["episodeId"], onDelete = ForeignKey.CASCADE)],
)
data class Queued(@PrimaryKey val episodeId: Long, val position: Long)

enum class DownloadState { WAITING, DONE, FAILED, NO_SPACE }

@Entity(
    tableName = "downloads",
    foreignKeys = [ForeignKey(Episode::class, ["id"], ["episodeId"], onDelete = ForeignKey.CASCADE)],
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
            "lastPlayedAt, playedAt, imageUrl, inInbox FROM episodes WHERE showId = :showId ORDER BY publishedAt DESC, id",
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

    /** Forgets shows you only looked at. Any you listened to, marked, queued or downloaded from stay. */
    @Query(
        "DELETE FROM shows WHERE NOT subscribed AND NOT EXISTS " +
            "(SELECT 1 FROM episodes e WHERE e.showId = shows.id AND (e.lastPlayedAt IS NOT NULL OR e.played " +
            "OR e.id IN (SELECT episodeId FROM queue) OR e.id IN (SELECT episodeId FROM downloads)))",
    )
    suspend fun forgetPreviews()

    /** What Home lists: the unplayed episodes of your shows that you haven't cleared, newest first. */
    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl, s.feedUrl AS showFeedUrl FROM episodes e JOIN shows s ON s.id = e.showId " +
            "WHERE e.inInbox AND NOT e.played AND s.subscribed ORDER BY e.publishedAt DESC, e.id LIMIT 200",
    )
    fun inbox(): Flow<List<EpisodeWithShow>>

    /** The unplayed episodes of your shows, in the inbox or not, newest first. */
    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl, s.feedUrl AS showFeedUrl FROM episodes e JOIN shows s ON s.id = e.showId " +
            "WHERE NOT e.played AND s.subscribed ORDER BY e.publishedAt DESC, e.id LIMIT 200",
    )
    suspend fun unplayed(): List<EpisodeWithShow>

    @Query("SELECT showId, MAX(publishedAt) AS publishedAt FROM episodes WHERE NOT played GROUP BY showId")
    fun latestUnplayed(): Flow<List<LatestUnplayed>>

    /** Everything in the inbox, also what is too far down for [inbox]. */
    @Query("SELECT e.id FROM episodes e JOIN shows s ON s.id = e.showId WHERE e.inInbox AND NOT e.played AND s.subscribed")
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
            "FROM episodes e JOIN shows s ON s.id = e.showId WHERE e.played OR e.positionMs > 0",
    )
    fun heard(): Flow<List<EpisodeWithShow>>

    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl, s.feedUrl AS showFeedUrl FROM episodes e JOIN shows s ON s.id = e.showId " +
            "WHERE e.id = :id",
    )
    fun episode(id: Long): Flow<EpisodeWithShow?>

    /** Gives an episode a cover, unless it has one. */
    @Query("UPDATE episodes SET imageUrl = :imageUrl WHERE id = :id AND imageUrl IS NULL")
    suspend fun addCover(id: Long, imageUrl: String)

    /** What the mini player offers to resume after the app restarts. */
    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl, s.feedUrl AS showFeedUrl FROM episodes e JOIN shows s ON s.id = e.showId " +
            "WHERE e.lastPlayedAt IS NOT NULL AND NOT e.played ORDER BY e.lastPlayedAt DESC LIMIT 1",
    )
    fun lastPlayed(): Flow<EpisodeWithShow?>

    /** What you listened to after [since], the latest first. */
    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl, s.feedUrl AS showFeedUrl FROM episodes e JOIN shows s ON s.id = e.showId " +
            "WHERE e.lastPlayedAt > :since ORDER BY e.lastPlayedAt DESC, e.id LIMIT 500",
    )
    fun history(since: Long): Flow<List<EpisodeWithShow>>

    @Query("SELECT * FROM episodes WHERE showId = :showId")
    suspend fun episodesOf(showId: Long): List<Episode>

    @Query("UPDATE episodes SET positionMs = :positionMs, lastPlayedAt = :now, played = 0, playedAt = NULL WHERE id = :id")
    suspend fun saveProgress(id: Long, positionMs: Long, now: Long)

    /** The player knows the real length, which feeds often get wrong or leave out. */
    @Query("UPDATE episodes SET durationMs = :durationMs WHERE id = :id")
    suspend fun saveDuration(id: Long, durationMs: Long)

    @Query("UPDATE episodes SET played = 1, positionMs = 0, lastPlayedAt = :now, playedAt = :now WHERE id = :id")
    suspend fun markFinished(id: Long, now: Long)

    @Transaction
    suspend fun finishEpisode(id: Long, now: Long) {
        markFinished(id, now)
        removeFromQueue(listOf(id))
    }

    @Query("SELECT id, positionMs, played, playedAt FROM episodes WHERE id = :id")
    suspend fun playedState(id: Long): PlayedState?

    @Query("SELECT id, positionMs, played, playedAt FROM episodes WHERE showId = :showId AND NOT played")
    suspend fun unplayedOf(showId: Long): List<PlayedState>

    @Query("UPDATE episodes SET positionMs = :positionMs, played = :played, playedAt = :playedAt WHERE id = :id")
    suspend fun setPlayedState(id: Long, positionMs: Long, played: Boolean, playedAt: Long?)

    /** Leaves [Episode.lastPlayedAt] alone, because marking an episode isn't listening to it. */
    @Transaction
    suspend fun setPlayedStates(states: List<PlayedState>) =
        states.forEach { setPlayedState(it.id, it.positionMs, it.played, it.playedAt) }

    /** What plays next, in order. */
    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl, s.feedUrl AS showFeedUrl FROM queue q " +
            "JOIN episodes e ON e.id = q.episodeId JOIN shows s ON s.id = e.showId ORDER BY q.position, e.id",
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
            "FROM downloads d JOIN episodes e ON e.id = d.episodeId JOIN shows s ON s.id = e.showId " +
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

    @Insert suspend fun insertEpisodes(episodes: List<Episode>): List<Long>

    @Query(
        "UPDATE episodes SET title = :title, summary = :summary, audioUrl = :audioUrl, " +
            "publishedAt = :publishedAt, imageUrl = :imageUrl WHERE id = :id",
    )
    suspend fun updateFromFeed(
        id: Long, title: String, summary: String, audioUrl: String, publishedAt: Long, imageUrl: String?,
    )

    @Query("UPDATE episodes SET notes = :notes WHERE id = :id")
    suspend fun setNotes(id: Long, notes: String)

    /** A show's episodes that are downloaded or that Home lists, as [inbox] does. */
    @Query(
        "SELECT id FROM episodes WHERE showId = :showId AND (id IN (SELECT episodeId FROM downloads) OR id IN (" +
            "SELECT e.id FROM episodes e JOIN shows s ON s.id = e.showId " +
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

    /** Leaves those that are queued or downloaded, and the one in the player. */
    @Query(
        "DELETE FROM episodes WHERE id IN (:ids) AND id NOT IN (SELECT episodeId FROM queue) " +
            "AND id NOT IN (SELECT episodeId FROM downloads) AND id NOT IN " +
            "(SELECT id FROM episodes WHERE lastPlayedAt IS NOT NULL AND NOT played ORDER BY lastPlayedAt DESC LIMIT 1)",
    )
    suspend fun forgetUnlessKept(ids: List<Long>)

    /** Forgets the episodes that a show's feed no longer lists. A feed that lists nothing at all is more likely broken. */
    private suspend fun forgetDropped(showId: Long, feed: List<Episode>) {
        if (feed.isEmpty()) return
        val listed = feed.mapTo(mutableSetOf()) { it.guid }
        guidsOf(showId).filter { it.guid !in listed }.map { it.id }.chunked(900).forEach { forgetUnlessKept(it) }
    }

    /** Adds a show, or updates the one that already has this feed. Never unsubscribes. */
    @Transaction
    suspend fun addShow(show: Show, episodes: List<Episode>): StoredShow {
        val known = showByFeedKey(feedKey(show.feedUrl))
        if (known == null) {
            val id = insertShow(show)
            return StoredShow(id, mergeEpisodes(id, episodes))
        }
        val starting = show.subscribed && !known.subscribed
        if (starting) follow(known.id)
        return StoredShow(known.id, refreshShow(show.copy(id = known.id), episodes, starting))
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

    /** [starting] if you have only just subscribed. What came out before that doesn't all belong in the inbox. */
    @Transaction
    suspend fun refreshShow(show: Show, episodes: List<Episode>, starting: Boolean = false): List<Long> {
        updateShow(show.id, show.title, show.author, show.description, show.imageUrl)
        return mergeEpisodes(show.id, episodes).also {
            forgetDropped(show.id, episodes)
            if (starting) trimInbox(show.id)
        }
    }
}

/** A show's id, and its episodes that came out since it was last checked. */
data class StoredShow(val id: Long, val newEpisodes: List<Long>)

@Database(
    entities = [Show::class, Episode::class, Queued::class, Download::class],
    version = 10,
    autoMigrations = [
        AutoMigration(1, 2), AutoMigration(2, 3), AutoMigration(3, 4), AutoMigration(4, 5), AutoMigration(5, 6),
        AutoMigration(6, 7), AutoMigration(7, 8, DropAds::class), AutoMigration(8, 9), AutoMigration(9, 10),
    ],
)
abstract class PodcastDatabase : RoomDatabase() {
    abstract fun podcasts(): PodcastDao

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
