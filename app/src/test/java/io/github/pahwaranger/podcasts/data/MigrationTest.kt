package io.github.pahwaranger.podcasts.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** An update must keep the subscriptions and places already on the phone. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun `version 1 keeps its shows, subscribed, and its places`() = runTest {
        createVersion(1) {
            execSQL("INSERT INTO shows (id, feedUrl, title, author, description) VALUES (5, 'https://a.com/f', 'Tides', '', '')")
            execSQL(
                "INSERT INTO episodes (id, showId, guid, title, notes, summary, audioUrl, publishedAt, positionMs, played, lastPlayedAt) " +
                    "VALUES (9, 5, 'g', 'Keeper', '', '', '', 1, 42000, 0, 7)",
            )
        }
        val database = Room.databaseBuilder(context, PodcastDatabase::class.java, "old.db").addMigrations(MoveHistory).build()
        val dao = database.podcasts()
        dao.forgetUnfollowed()
        assertEquals(listOf(Show(5, "https://a.com/f", "Tides", "", "", null, subscribed = true)), dao.allShows())
        assertEquals(42_000L, dao.inbox().first().single().episode.positionMs)
        database.close()
    }

    @Test fun `version 2 keeps its places, with nothing queued, downloaded or set to download`() = runTest {
        createVersion(2) {
            execSQL("INSERT INTO shows (id, feedUrl, title, author, description, subscribed) VALUES (5, 'https://a.com/f', 'Tides', '', '', 1)")
            execSQL(
                "INSERT INTO episodes (id, showId, guid, title, notes, summary, audioUrl, publishedAt, positionMs, played, lastPlayedAt) " +
                    "VALUES (9, 5, 'g', 'Keeper', '', '', '', 1, 42000, 0, 7)",
            )
        }
        val database = Room.databaseBuilder(context, PodcastDatabase::class.java, "old.db").addMigrations(MoveHistory).build()
        val dao = database.podcasts()
        assertEquals(listOf(false), dao.allShows().map { it.autoDownload })
        dao.addToQueue(9)
        dao.saveDownloads(listOf(Download(9, addedAt = 1)))
        assertEquals(42_000L, dao.queue().first().single().episode.positionMs)
        assertEquals("Keeper", dao.downloads().first().single().row.episode.title)
        database.close()
    }

    @Test fun `version 3 keeps its queue, downloads and played episodes`() = runTest {
        createVersion(3) {
            execSQL("INSERT INTO shows (id, feedUrl, title, author, description, subscribed, autoDownload) VALUES (5, 'https://a.com/f', 'Tides', '', '', 1, 1)")
            for (id in 8..9) {
                execSQL(
                    "INSERT INTO episodes (id, showId, guid, title, notes, summary, audioUrl, publishedAt, positionMs, played, lastPlayedAt) " +
                        "VALUES ($id, 5, 'g$id', 'Keeper $id', '', '', '', 1, 42000, ${id - 8}, 7)",
                )
            }
            execSQL("INSERT INTO queue VALUES (8, 1)")
            execSQL("INSERT INTO downloads (episodeId, state, wifiOnly, addedAt, failures) VALUES (8, 'DONE', 0, 1, 0)")
        }
        val database = Room.databaseBuilder(context, PodcastDatabase::class.java, "old.db").addMigrations(MoveHistory).build()
        val dao = database.podcasts()
        assertEquals(listOf(true), dao.allShows().map { it.autoDownload })
        assertEquals(listOf("Keeper 8"), dao.queue().first().map { it.episode.title })
        assertEquals(listOf(8L), dao.downloads().first().map { it.download.episodeId })
        assertEquals(PlayedState(9, 42_000, played = true, playedAt = null), dao.playedState(9))
        assertEquals(2, dao.history(0).first().size)
        database.close()
    }

    @Test fun `version 4 keeps its download choices, with nothing set to queue`() = runTest {
        createVersion(4) {
            for (id in 5..6) {
                execSQL("INSERT INTO shows (id, feedUrl, title, author, description, subscribed, autoDownload) VALUES ($id, 'https://a.com/$id', 'Tides', '', '', 1, ${id - 5})")
            }
        }
        val database = Room.databaseBuilder(context, PodcastDatabase::class.java, "old.db").addMigrations(MoveHistory).build()
        val shows = database.podcasts().allShows().sortedBy { it.id }
        assertEquals(listOf(false, true), shows.map { it.autoDownload })
        assertEquals(listOf(false, false), shows.map { it.autoQueue })
        database.close()
    }

    @Test fun `version 5 keeps its downloads, not measured yet`() = runTest {
        createVersion(5) {
            execSQL("INSERT INTO shows (id, feedUrl, title, author, description) VALUES (5, 'https://a.com/f', 'Tides', '', '')")
            execSQL(
                "INSERT INTO episodes (id, showId, guid, title, notes, summary, audioUrl, publishedAt, positionMs, played) " +
                    "VALUES (9, 5, 'g', 'Keeper', '', '', '', 1, 0, 0)",
            )
            execSQL("INSERT INTO downloads (episodeId, state, wifiOnly, addedAt, finishedAt, failures) VALUES (9, 'DONE', 0, 1, 2, 0)")
        }
        val database = Room.databaseBuilder(context, PodcastDatabase::class.java, "old.db").addMigrations(MoveHistory).build()
        val kept = database.podcasts().downloads().first().single().download
        assertEquals(Download(9, DownloadState.DONE, addedAt = 1, finishedAt = 2, trimmedMs = null), kept)
        database.close()
    }

    @Test fun `version 6 keeps its downloads and places`() = runTest {
        createVersion(6) {
            execSQL("INSERT INTO shows (id, feedUrl, title, author, description) VALUES (5, 'https://a.com/f', 'Tides', '', '')")
            execSQL(
                "INSERT INTO episodes (id, showId, guid, title, notes, summary, audioUrl, publishedAt, positionMs, played) " +
                    "VALUES (9, 5, 'g', 'Keeper', '', '', '', 1, 42000, 0)",
            )
            execSQL("INSERT INTO downloads (episodeId, state, wifiOnly, addedAt, finishedAt, failures, trimmedMs) VALUES (9, 'DONE', 0, 1, 2, 0, 3)")
        }
        val database = Room.databaseBuilder(context, PodcastDatabase::class.java, "old.db").addMigrations(MoveHistory).build()
        val kept = database.podcasts().downloads().first().single()
        assertEquals(Download(9, DownloadState.DONE, addedAt = 1, finishedAt = 2, trimmedMs = 3), kept.download)
        assertEquals(42_000L, kept.row.episode.positionMs)
        database.close()
    }

    @Test fun `version 7 forgets the ads, and keeps its queue, downloads and places`() = runTest {
        createVersion(7) {
            execSQL("INSERT INTO shows (id, feedUrl, title, author, description, autoDownload) VALUES (5, 'https://a.com/f', 'Tides', '', '', 1)")
            execSQL(
                "INSERT INTO episodes (id, showId, guid, title, notes, summary, audioUrl, publishedAt, durationMs, positionMs, played, lastPlayedAt, feedBytes) " +
                    "VALUES (9, 5, 'g', 'Keeper', 'n', 's', 'a', 1, 90000, 42000, 0, 7, 1234)",
            )
            execSQL("INSERT INTO queue VALUES (9, 1)")
            execSQL(
                "INSERT INTO downloads (episodeId, state, wifiOnly, addedAt, finishedAt, failures, trimmedMs, ads) " +
                    "VALUES (9, 'DONE', 0, 1, 2, 0, 3, '0-60000')",
            )
        }
        val database = Room.databaseBuilder(context, PodcastDatabase::class.java, "old.db").addMigrations(MoveHistory).build()
        val dao = database.podcasts()
        val kept = dao.downloads().first().single()
        assertEquals(Download(9, DownloadState.DONE, addedAt = 1, finishedAt = 2, trimmedMs = 3), kept.download)
        assertEquals(Episode(9, 5, "g", "Keeper", "n", "s", "a", 1, 90_000, 42_000, lastPlayedAt = 7), kept.row.episode)
        assertEquals(listOf(9L), dao.queue().first().map { it.episode.id })
        assertEquals(listOf(true), dao.allShows().map { it.autoDownload })
        database.close()
    }

    @Test fun `version 8 keeps its episodes, whose covers come with the next refresh`() = runTest {
        createVersion(8) {
            execSQL("INSERT INTO shows (id, feedUrl, title, author, description, imageUrl) VALUES (5, 'https://a.com/f', 'Tides', '', '', 'show.png')")
            execSQL(
                "INSERT INTO episodes (id, showId, guid, title, notes, summary, audioUrl, publishedAt, positionMs, played) " +
                    "VALUES (9, 5, 'g', 'Keeper', 'n', 's', 'a', 1, 42000, 0)",
            )
        }
        val database = Room.databaseBuilder(context, PodcastDatabase::class.java, "old.db").addMigrations(MoveHistory).build()
        val dao = database.podcasts()
        val old = dao.inbox().first().single()
        assertEquals(Episode(9, 5, "g", "Keeper", "n", "s", "a", 1, null, 42_000), old.episode)
        assertEquals("show.png", old.cover(ofEpisode = true))

        dao.mergeEpisodes(5, listOf(old.episode.copy(id = 0, imageUrl = "episode.png")))
        val new = dao.inbox().first().single()
        assertEquals(old.episode.copy(imageUrl = "episode.png"), new.episode)
        assertEquals(listOf("episode.png", "show.png"), listOf(true, false).map(new::cover))
        assertEquals("episode.png", dao.catalogue(5).first().single().imageUrl)
        database.close()
    }

    @Test fun `version 9 keeps every unplayed episode in the inbox`() = runTest {
        createVersion(9) {
            execSQL("INSERT INTO shows (id, feedUrl, title, author, description) VALUES (5, 'https://a.com/f', 'Tides', '', '')")
            for (id in 1..5) {
                execSQL(
                    "INSERT INTO episodes (id, showId, guid, title, notes, summary, audioUrl, publishedAt, positionMs, played) " +
                        "VALUES ($id, 5, 'g$id', 'Keeper $id', '', '', '', $id, 0, ${if (id == 5) 1 else 0})",
                )
            }
        }
        val database = Room.databaseBuilder(context, PodcastDatabase::class.java, "old.db").addMigrations(MoveHistory).build()
        assertEquals(listOf(4L, 3L, 2L, 1L), database.podcasts().inbox().first().map { it.episode.id })
        database.close()
    }

    @Test fun `version 10 moves its history to a table of its own`() = runTest {
        createVersion(10) {
            execSQL("INSERT INTO shows (id, feedUrl, title, author, description) VALUES (5, 'https://a.com/f', 'Tides', '', '')")
            fun episode(id: Int, state: String) = execSQL(
                "INSERT INTO episodes (id, showId, guid, title, notes, summary, audioUrl, publishedAt, durationMs, positionMs, played, lastPlayedAt, playedAt, " +
                    "imageUrl, inInbox) VALUES ($id, 5, 'g$id', 'Keeper $id', 'n', 's', 'a', $id, 90000, $state, 'i', 0)",
            )
            episode(1, "0, 0, NULL, NULL")
            episode(2, "42000, 0, 7, NULL")
            episode(3, "0, 1, 8, 8")
            episode(4, "0, 1, NULL, 9")
            episode(5, "0, 0, 6, NULL")
            episode(6, "0, 0, NULL, NULL")
            execSQL("DELETE FROM episodes WHERE id = 6")
            execSQL("INSERT INTO queue VALUES (1, 1)")
            execSQL("INSERT INTO downloads (episodeId, state, wifiOnly, addedAt, failures) VALUES (2, 'DONE', 0, 1, 0)")
        }
        val database = Room.databaseBuilder(context, PodcastDatabase::class.java, "old.db").addMigrations(MoveHistory).build()
        val dao = database.podcasts()
        fun old(id: Long, positionMs: Long = 0, played: Boolean = false, lastPlayedAt: Long? = null, playedAt: Long? = null) =
            Episode(id, 5, "g$id", "Keeper $id", "n", "s", "a", id, 90_000, positionMs, played, lastPlayedAt, playedAt, "i", inInbox = false)
        assertEquals(
            listOf(old(1), old(2, 42_000, lastPlayedAt = 7), old(3, 0, true, 8, 8), old(4, 0, true, playedAt = 9), old(5, lastPlayedAt = 6)),
            dao.episodesOf(5).sortedBy { it.id },
        )
        assertEquals(listOf("g2", "g3", "g4", "g5"), dao.allHistory().map { it.guid })
        assertEquals(listOf(1L), dao.queue().first().map { it.episode.id })
        assertEquals(listOf(2L), dao.downloads().first().map { it.download.episodeId })
        assertEquals("The id of a deleted episode isn't used again", listOf(7L), dao.insertEpisodes(listOf(old(0).copy(guid = "new"))))
        database.close()
    }

    @Test fun `version 11 has every episode of its shows`() = runTest {
        createVersion(11) {
            execSQL("INSERT INTO shows (id, feedUrl, title, author, description) VALUES (5, 'https://a.com/f', 'Tides', '', '')")
            execSQL(
                "INSERT INTO episodes (id, showId, guid, title, notes, summary, audioUrl, publishedAt, inInbox) VALUES (9, 5, 'g', 'Keeper', '', '', '', 1, 0)",
            )
        }
        val database = Room.databaseBuilder(context, PodcastDatabase::class.java, "old.db").addMigrations(MoveHistory).build()
        val stock = database.podcasts().stock().first().single()
        assertEquals(listOf(1, 0), listOf(stock.stored, stock.leftOut))
        database.close()
    }

    /** Builds the database as that version of the app did, from the schema saved with it. */
    private fun createVersion(version: Int, fill: SQLiteDatabase.() -> Unit) {
        val schema = JSONObject(File("schemas/${PodcastDatabase::class.java.name}/$version.json").readText()).getJSONObject("database")
        val file = context.getDatabasePath("old.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            val tables = schema.getJSONArray("entities")
            for (i in 0 until tables.length()) {
                val table = tables.getJSONObject(i)
                fun run(sql: String) = old.execSQL(sql.replace("\${TABLE_NAME}", table.getString("tableName")))
                run(table.getString("createSql"))
                val indices = table.optJSONArray("indices") ?: JSONArray()
                for (j in 0 until indices.length()) run(indices.getJSONObject(j).getString("createSql"))
            }
            val views = schema.optJSONArray("views") ?: JSONArray()
            for (i in 0 until views.length()) {
                val view = views.getJSONObject(i)
                old.execSQL(view.getString("createSql").replace("\${VIEW_NAME}", view.getString("viewName")))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) old.execSQL(setup.getString(i))
            old.version = version
            old.fill()
        }
    }
}
