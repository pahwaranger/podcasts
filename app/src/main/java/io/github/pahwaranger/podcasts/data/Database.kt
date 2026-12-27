package io.github.pahwaranger.podcasts.data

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
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "shows", indices = [Index("feedUrl", unique = true)])
data class Show(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val feedUrl: String,
    val title: String,
    val author: String,
    val description: String,
    val imageUrl: String?,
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
)

@Dao
interface PodcastDao {
    @Query("SELECT * FROM shows ORDER BY title COLLATE NOCASE")
    fun shows(): Flow<List<Show>>

    @Query("SELECT * FROM shows")
    suspend fun allShows(): List<Show>

    @Query("SELECT * FROM shows WHERE feedUrl = :feedUrl")
    suspend fun showByFeed(feedUrl: String): Show?

    /** The Home feed: unplayed episodes, newest first. */
    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl FROM episodes e JOIN shows s ON s.id = e.showId " +
            "WHERE NOT e.played ORDER BY e.publishedAt DESC, e.id LIMIT 200",
    )
    fun newEpisodes(): Flow<List<EpisodeWithShow>>

    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl FROM episodes e JOIN shows s ON s.id = e.showId " +
            "WHERE e.id = :id",
    )
    fun episode(id: Long): Flow<EpisodeWithShow?>

    /** What the mini player offers to resume after the app restarts. */
    @Query(
        "SELECT e.*, s.title AS showTitle, s.imageUrl AS showImageUrl FROM episodes e JOIN shows s ON s.id = e.showId " +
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

    @Update suspend fun updateShow(show: Show)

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

    @Transaction
    suspend fun addShow(show: Show, episodes: List<Episode>): Long {
        val id = insertShow(show)
        mergeEpisodes(id, episodes)
        return id
    }

    @Transaction
    suspend fun refreshShow(show: Show, episodes: List<Episode>) {
        updateShow(show)
        mergeEpisodes(show.id, episodes)
    }
}

@Database(entities = [Show::class, Episode::class], version = 1)
abstract class PodcastDatabase : RoomDatabase() {
    abstract fun podcasts(): PodcastDao
}
