package io.github.pahwaranger.podcasts.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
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
        val database = Room.databaseBuilder(context, PodcastDatabase::class.java, "old.db").build()
        val dao = database.podcasts()
        dao.forgetPreviews()
        assertEquals(listOf(Show(5, "https://a.com/f", "Tides", "", "", null, subscribed = true)), dao.allShows())
        assertEquals(42_000L, dao.newEpisodes().first().single().episode.positionMs)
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
        val database = Room.databaseBuilder(context, PodcastDatabase::class.java, "old.db").build()
        val dao = database.podcasts()
        assertEquals(listOf(false), dao.allShows().map { it.autoDownload })
        dao.addToQueue(9)
        dao.saveDownloads(listOf(Download(9, addedAt = 1)))
        assertEquals(42_000L, dao.queue().first().single().episode.positionMs)
        assertEquals("Keeper", dao.downloads().first().single().row.episode.title)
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
                val indices = table.getJSONArray("indices")
                for (j in 0 until indices.length()) run(indices.getJSONObject(j).getString("createSql"))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) old.execSQL(setup.getString(i))
            old.version = version
            old.fill()
        }
    }
}
