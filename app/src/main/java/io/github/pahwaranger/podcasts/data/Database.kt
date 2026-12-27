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
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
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
)

data class EpisodeWithShow(
    @Embedded val episode: Episode,
    val showTitle: String,
    val showImageUrl: String?,
    val showFeedUrl: String,
)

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
            "lastPlayedAt FROM episodes WHERE showId = :showId ORDER BY publishedAt DESC, id",
    )
    fun catalogue(showId: Long): Flow<List<Episode>>

    @Query("SELECT id FROM episodes WHERE showId = :showId AND (guid = :guid OR audioUrl = :audioUrl) LIMIT 1")
    suspend fun findEpisode(showId: Long, guid: String, audioUrl: String): Long?

    @Query("UPDATE shows SET subscribed = :subscribed WHERE id = :id")
    suspend fun setSubscribed(id: Long, subscribed: Boolean)

    /** Forgets shows you only looked at. Any you listened to stay, so you can carry on with them. */
    @Query(
        "DELETE FROM shows WHERE NOT subscribed AND NOT EXISTS " +
            "(SELECT 1 FROM episodes e WHERE e.showId = shows.id AND e.lastPlayedAt IS NOT NULL)",
    )
    suspend fun forgetPreviews()

    /** The Home feed: unplayed episodes, newest first. */
    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl, s.feedUrl AS showFeedUrl FROM episodes e JOIN shows s ON s.id = e.showId " +
            "WHERE NOT e.played AND s.subscribed ORDER BY e.publishedAt DESC, e.id LIMIT 200",
    )
    fun newEpisodes(): Flow<List<EpisodeWithShow>>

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

    @Query("SELECT * FROM episodes WHERE showId = :showId")
    suspend fun episodesOf(showId: Long): List<Episode>

    @Query("UPDATE episodes SET positionMs = :positionMs, lastPlayedAt = :now, played = 0 WHERE id = :id")
    suspend fun saveProgress(id: Long, positionMs: Long, now: Long)

    /** The player knows the real length, which feeds often get wrong or leave out. */
    @Query("UPDATE episodes SET durationMs = :durationMs WHERE id = :id")
    suspend fun saveDuration(id: Long, durationMs: Long)

    @Query("UPDATE episodes SET played = 1, positionMs = 0, lastPlayedAt = :now WHERE id = :id")
    suspend fun markFinished(id: Long, now: Long)

    @Insert suspend fun insertShow(show: Show): Long

    /** Leaves [Show.subscribed] alone, since you may have changed it while the feed was loading. */
    @Query("UPDATE shows SET title = :title, author = :author, description = :description, imageUrl = :imageUrl WHERE id = :id")
    suspend fun updateShow(id: Long, title: String, author: String, description: String, imageUrl: String?)

    @Insert suspend fun insertEpisodes(episodes: List<Episode>)

    @Query(
        "UPDATE episodes SET title = :title, notes = :notes, summary = :summary, audioUrl = :audioUrl, " +
            "publishedAt = :publishedAt WHERE id = :id",
    )
    suspend fun updateFromFeed(
        id: Long, title: String, notes: String, summary: String, audioUrl: String, publishedAt: Long,
    )

    /** Adds what is new and corrects what changed, without touching where you are in an episode. */
    @Transaction
    suspend fun mergeEpisodes(showId: Long, incoming: List<Episode>) {
        val known = episodesOf(showId).associateBy { it.guid }
        insertEpisodes(incoming.filter { it.guid !in known }.map { it.copy(showId = showId) })
        for (new in incoming) {
            val old = known[new.guid] ?: continue
            val changed = old.title != new.title || old.notes != new.notes ||
                old.audioUrl != new.audioUrl || old.publishedAt != new.publishedAt
            if (changed) updateFromFeed(old.id, new.title, new.notes, new.summary, new.audioUrl, new.publishedAt)
        }
    }

    /** Adds a show, or updates the one that already has this feed. Never unsubscribes. Returns its id. */
    @Transaction
    suspend fun addShow(show: Show, episodes: List<Episode>): Long {
        val known = showByFeedKey(feedKey(show.feedUrl))
        val id = known?.id ?: insertShow(show)
        if (known != null) {
            refreshShow(show.copy(id = id), episodes)
            if (show.subscribed) setSubscribed(id, true)
        } else {
            mergeEpisodes(id, episodes)
        }
        return id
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
    suspend fun refreshShow(show: Show, episodes: List<Episode>) {
        updateShow(show.id, show.title, show.author, show.description, show.imageUrl)
        mergeEpisodes(show.id, episodes)
    }
}

@Database(entities = [Show::class, Episode::class], version = 2, autoMigrations = [AutoMigration(1, 2)])
abstract class PodcastDatabase : RoomDatabase() {
    abstract fun podcasts(): PodcastDao
}
