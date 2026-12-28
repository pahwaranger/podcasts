package io.github.pahwaranger.podcasts.data

import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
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
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import kotlinx.coroutines.flow.Flow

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
    /** Show notes as the feed wrote them, usually HTML. */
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
    /** How big the feed says the audio is, or null if it doesn't. Ads inserted at download time come on top of it. */
    val feedBytes: Long? = null,
)

/** Everything that marking an episode as played changes, so that it can be undone. */
data class PlayedState(val id: Long, val positionMs: Long, val played: Boolean, val playedAt: Long?)

data class EpisodeWithShow(
    @Embedded val episode: Episode,
    val showTitle: String,
    val showImageUrl: String?,
    val showFeedUrl: String,
)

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
    /** The ads in this copy. Null until it is searched for them, and empty if none were found. */
    val ads: List<AdBreak>? = null,
)

/** A run of ads in a downloaded episode. */
data class AdBreak(val startMs: Long, val endMs: Long)

class Converters {
    @TypeConverter fun adsToText(ads: List<AdBreak>?): String? = ads?.joinToString(",") { "${it.startMs}-${it.endMs}" }

    @TypeConverter fun adsFromText(text: String?): List<AdBreak>? = text?.split(",")?.filter { it.isNotEmpty() }?.map {
        AdBreak(it.substringBefore("-").toLong(), it.substringAfter("-").toLong())
    }
}

data class DownloadRow(@Embedded val row: EpisodeWithShow, @Embedded(prefix = "download_") val download: Download)

@Dao
interface PodcastDao {
    /** The shows you subscribe to. */
    @Query("SELECT * FROM shows WHERE subscribed ORDER BY title COLLATE NOCASE")
    fun shows(): Flow<List<Show>>

    @Query("SELECT * FROM shows WHERE subscribed")
    suspend fun allShows(): List<Show>

    @Query("SELECT * FROM shows WHERE id = :id")
    fun show(id: Long): Flow<Show?>

    /** Finds a show by its feed, whether the link says http or https. */
    @Query("SELECT * FROM shows WHERE feedUrl IN ('https://' || :feedKey, 'http://' || :feedKey) LIMIT 1")
    suspend fun showByFeedKey(feedKey: String): Show?

    /** Everything a show has published, newest first. Leaves the full notes out, because lists don't show them. */
    @Query(
        "SELECT id, showId, guid, title, '' AS notes, summary, audioUrl, publishedAt, durationMs, positionMs, played, " +
            "lastPlayedAt, playedAt, feedBytes FROM episodes WHERE showId = :showId ORDER BY publishedAt DESC, id",
    )
    fun catalogue(showId: Long): Flow<List<Episode>>

    @Query("SELECT id FROM episodes WHERE showId = :showId AND (guid = :guid OR audioUrl = :audioUrl) LIMIT 1")
    suspend fun findEpisode(showId: Long, guid: String, audioUrl: String): Long?

    @Query("UPDATE shows SET subscribed = :subscribed WHERE id = :id")
    suspend fun setSubscribed(id: Long, subscribed: Boolean)

    /** Forgets shows you only looked at. Any you listened to, marked, queued or downloaded from stay. */
    @Query(
        "DELETE FROM shows WHERE NOT subscribed AND NOT EXISTS " +
            "(SELECT 1 FROM episodes e WHERE e.showId = shows.id AND (e.lastPlayedAt IS NOT NULL OR e.played " +
            "OR e.id IN (SELECT episodeId FROM queue) OR e.id IN (SELECT episodeId FROM downloads)))",
    )
    suspend fun forgetPreviews()

    /** The unplayed episodes of your shows, newest first. */
    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl, s.feedUrl AS showFeedUrl FROM episodes e JOIN shows s ON s.id = e.showId " +
            "WHERE NOT e.played AND s.subscribed ORDER BY e.publishedAt DESC, e.id LIMIT 200",
    )
    fun newEpisodes(): Flow<List<EpisodeWithShow>>

    /** Like [newEpisodes], with the played ones among them. */
    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl, s.feedUrl AS showFeedUrl FROM episodes e JOIN shows s ON s.id = e.showId " +
            "WHERE s.subscribed ORDER BY e.publishedAt DESC, e.id LIMIT 200",
    )
    fun latestEpisodes(): Flow<List<EpisodeWithShow>>

    /** Whether any episode of your shows is played. */
    @Query("SELECT EXISTS (SELECT 1 FROM episodes e JOIN shows s ON s.id = e.showId WHERE e.played AND s.subscribed)")
    fun anyPlayed(): Flow<Boolean>

    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl, s.feedUrl AS showFeedUrl FROM episodes e JOIN shows s ON s.id = e.showId " +
            "WHERE e.id = :id",
    )
    fun episode(id: Long): Flow<EpisodeWithShow?>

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

    /** Adds to the end, unless it is queued already. */
    @Query("INSERT OR IGNORE INTO queue (episodeId, position) SELECT :id, IFNULL(MAX(position), 0) + 1 FROM queue")
    suspend fun addToQueue(id: Long)

    @Query("DELETE FROM queue WHERE episodeId IN (:ids)")
    suspend fun removeFromQueue(ids: List<Long>)

    /** Puts episodes back where they were. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreToQueue(queued: List<Queued>)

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
            "d.trimmedMs AS download_trimmedMs, d.ads AS download_ads " +
            "FROM downloads d JOIN episodes e ON e.id = d.episodeId JOIN shows s ON s.id = e.showId " +
            "ORDER BY d.addedAt DESC, e.publishedAt DESC, e.id",
    )
    fun downloads(): Flow<List<DownloadRow>>

    @Query("SELECT * FROM downloads WHERE episodeId IN (:ids)")
    suspend fun downloadsOf(ids: List<Long>): List<Download>

    @Query("SELECT * FROM downloads WHERE episodeId = :id")
    fun download(id: Long): Flow<Download?>

    /** Finished downloads that can be searched for ads and haven't been. */
    @Query(
        "SELECT d.episodeId FROM downloads d JOIN episodes e ON e.id = d.episodeId " +
            "WHERE d.state = 'DONE' AND d.ads IS NULL AND e.feedBytes IS NOT NULL ORDER BY d.addedAt DESC",
    )
    fun unsearchedDownloads(): Flow<List<Long>>

    @Query("SELECT * FROM downloads WHERE state = 'WAITING'")
    suspend fun waitingDownloads(): List<Download>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveDownloads(downloads: List<Download>)

    @Query("DELETE FROM downloads WHERE episodeId IN (:ids)")
    suspend fun deleteDownloads(ids: List<Long>)

    /** Returns 0 if the download was cancelled in the meantime. */
    @Query("UPDATE downloads SET state = :state, finishedAt = :now, failures = :failures WHERE episodeId = :id")
    suspend fun updateDownload(id: Long, state: DownloadState, now: Long?, failures: Int = 0): Int

    /** Does nothing if the copy that finished at [finishedAt] has been removed or replaced since. */
    @Query("UPDATE downloads SET trimmedMs = :trimmedMs WHERE episodeId = :id AND finishedAt IS :finishedAt")
    suspend fun saveTrimmed(id: Long, finishedAt: Long?, trimmedMs: Long)

    /** Does nothing if that copy is gone, like [saveTrimmed]. */
    @Query("UPDATE downloads SET ads = :ads WHERE episodeId = :id AND finishedAt IS :finishedAt")
    suspend fun saveAds(id: Long, finishedAt: Long?, ads: List<AdBreak>)

    @Query("UPDATE downloads SET wifiOnly = 0 WHERE state = 'WAITING'")
    suspend fun allowDownloadsOnMobileData()

    @Query("UPDATE shows SET autoDownload = :on WHERE id = :id")
    suspend fun setAutoDownload(id: Long, on: Boolean)

    @Query("UPDATE shows SET autoDownload = 0")
    suspend fun stopAutoDownloads()

    @Query("UPDATE shows SET autoQueue = :on WHERE id = :id")
    suspend fun setAutoQueue(id: Long, on: Boolean)

    @Insert suspend fun insertShow(show: Show): Long

    /** Leaves [Show.subscribed] alone, since you may have changed it while the feed was loading. */
    @Query("UPDATE shows SET title = :title, author = :author, description = :description, imageUrl = :imageUrl WHERE id = :id")
    suspend fun updateShow(id: Long, title: String, author: String, description: String, imageUrl: String?)

    @Insert suspend fun insertEpisodes(episodes: List<Episode>): List<Long>

    @Query(
        "UPDATE episodes SET title = :title, notes = :notes, summary = :summary, audioUrl = :audioUrl, " +
            "publishedAt = :publishedAt, feedBytes = :feedBytes WHERE id = :id",
    )
    suspend fun updateFromFeed(
        id: Long, title: String, notes: String, summary: String, audioUrl: String, publishedAt: Long, feedBytes: Long?,
    )

    /**
     * Adds what is new and corrects what changed, without touching where you are in an episode.
     *
     * Returns the ids of episodes that came out since the last time, newest first. That leaves out a show's first
     * episodes, and old ones that a feed lists again under another name.
     */
    @Transaction
    suspend fun mergeEpisodes(showId: Long, incoming: List<Episode>): List<Long> {
        val known = episodesOf(showId).associateBy { it.guid }
        val latest = known.values.maxOfOrNull { it.publishedAt } ?: Long.MAX_VALUE
        val added = incoming.filter { it.guid !in known }.map { it.copy(showId = showId) }
        val ids = insertEpisodes(added)
        for (new in incoming) {
            val old = known[new.guid] ?: continue
            val changed = old.title != new.title || old.notes != new.notes ||
                old.audioUrl != new.audioUrl || old.publishedAt != new.publishedAt || old.feedBytes != new.feedBytes
            if (changed) updateFromFeed(old.id, new.title, new.notes, new.summary, new.audioUrl, new.publishedAt, new.feedBytes)
        }
        return added.zip(ids).filter { (episode, _) -> episode.publishedAt > latest }
            .sortedByDescending { (episode, _) -> episode.publishedAt }.map { (_, id) -> id }
    }

    /** Adds a show, or updates the one that already has this feed. Never unsubscribes. */
    @Transaction
    suspend fun addShow(show: Show, episodes: List<Episode>): StoredShow {
        val known = showByFeedKey(feedKey(show.feedUrl))
        if (known == null) {
            val id = insertShow(show)
            return StoredShow(id, mergeEpisodes(id, episodes))
        }
        if (show.subscribed) setSubscribed(known.id, true)
        return StoredShow(known.id, refreshShow(show.copy(id = known.id), episodes))
    }

    /** Subscribes to every show in the list at once, and returns the ones that are new. */
    @Transaction
    suspend fun addSubscriptions(shows: List<Show>): List<Show> = shows.mapNotNull { show ->
        val known = showByFeedKey(feedKey(show.feedUrl))
        when {
            known == null -> show.copy(id = insertShow(show))
            known.subscribed -> null
            else -> known.copy(subscribed = true).also { setSubscribed(known.id, true) }
        }
    }

    @Transaction
    suspend fun refreshShow(show: Show, episodes: List<Episode>): List<Long> {
        updateShow(show.id, show.title, show.author, show.description, show.imageUrl)
        return mergeEpisodes(show.id, episodes)
    }
}

/** A show's id, and its episodes that came out since it was last checked. */
data class StoredShow(val id: Long, val newEpisodes: List<Long>)

@Database(
    entities = [Show::class, Episode::class, Queued::class, Download::class],
    version = 7,
    autoMigrations = [
        AutoMigration(1, 2), AutoMigration(2, 3), AutoMigration(3, 4), AutoMigration(4, 5), AutoMigration(5, 6),
        AutoMigration(6, 7),
    ],
)
@TypeConverters(Converters::class)
abstract class PodcastDatabase : RoomDatabase() {
    abstract fun podcasts(): PodcastDao
}
