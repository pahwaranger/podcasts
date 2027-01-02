package io.github.pahwaranger.podcasts.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.SampleEpisode
import io.github.pahwaranger.podcasts.SampleFeeds
import io.github.pahwaranger.podcasts.TestApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EpisodeLimitTest {
    @get:Rule val feeds = SampleFeeds()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val dao = app.dao
    private val repository = app.repository
    private val auto = app.settings.autoEpisodeLimit

    /** Number 1 is the newest. */
    private fun host(numbers: IntRange) = feeds.host("Night Trains", *numbers.map { SampleEpisode("$it", 1_000L + it) }.toTypedArray())

    private suspend fun stock() = dao.stock().first().single()
    private suspend fun stored() = dao.episodesOf(stock().showId).map { it.title.toInt() }.sorted()
    private suspend fun inbox() = dao.inbox().first().map { it.episode.title.toInt() }
    private suspend fun id(number: Int) = dao.episodesOf(stock().showId).single { it.title == "$number" }.id

    private suspend fun choose(limit: Int) {
        auto.set(false)
        app.settings.episodeLimit.set(limit)
        app.episodeLimit.apply()
        repository.fillUp()
    }

    @Test fun `keeps every episode until the database gets close to the most that Android backs up`() = runTest {
        // Subscribing looks at the size in the background, which would count against the made-up size too.
        dao.addSubscriptions(listOf(Show(feedUrl = host(1..1_200), title = "Night Trains", author = "", description = "", imageUrl = null)))
        repository.refreshAll()
        assertEquals(listOf(1_200, 0), stock().run { listOf(stored, leftOut) })
        assertEquals(ALL_EPISODES, app.episodeLimit.current)

        app.databaseBytes = 24_010_000
        repository.refreshAll()
        assertEquals(listOf(1_000, 200), stock().run { listOf(stored, leftOut) })
        assertEquals((1..1_000).toList(), stored())
    }

    @Test fun `goes down in steps, and up again only once there is enough room`() {
        fun find(megabytes: Double, now: Int) = EpisodeLimit.find(
            Contents(List(10) { Stock(it.toLong(), "", null, true, 1_000, 1_000, 700.0) }, (megabytes * 1_000_000).toLong()), now,
        )
        // Each step of 100 is 8.4 MB for these ten shows, and each step of 10 is 0.84 MB.
        assertEquals(1_000, find(20.0, ALL_EPISODES))
        assertEquals(900, find(24.1, ALL_EPISODES))
        assertEquals(200, find(30.0, ALL_EPISODES))
        assertEquals(90, find(31.6, ALL_EPISODES))
        assertEquals("Nothing fits", 10, find(90.0, ALL_EPISODES))
        assertEquals("Just enough room isn't enough", 900, find(23.5, 900))
        assertEquals(1_000, find(22.9, 900))
    }

    @Test fun `a limit keeps the newest, and refreshing doesn't bring the others back`() = runTest {
        repository.subscribe(host(1..30))
        assertEquals(listOf(1, 2, 3), inbox())
        choose(10)
        assertEquals((1..10).toList(), stored())
        assertEquals(20, stock().leftOut)

        assertEquals(Refreshed(failed = 0, new = 0), repository.refreshAll())
        assertEquals((1..10).toList(), stored())
        assertEquals(20, stock().leftOut)
        assertEquals(listOf(1, 2, 3), inbox())
    }

    @Test fun `a new episode takes the place of the oldest`() = runTest {
        repository.subscribe(host(2..30))
        choose(10)
        host(1..30)
        assertEquals(1, repository.refreshAll().new)
        assertEquals((1..10).toList(), stored())
        assertEquals(1, inbox().first())
        assertEquals(20, stock().leftOut)
    }

    /** After a long time without the app, or from a show that publishes many at once. */
    @Test fun `everything new reaches the inbox, even if it is more than the limit`() = runTest {
        repository.subscribe(host(16..40))
        choose(10)
        host(1..40)
        assertEquals(15, repository.refreshAll().new)
        assertEquals((1..15).toList(), inbox().filter { it <= 15 })
    }

    @Test fun `what you still need stays`() = runTest {
        repository.subscribe(host(1..30))
        dao.addToQueue(id(20))
        dao.saveDownloads(listOf(Download(id(21), DownloadState.DONE, addedAt = 1)))
        app.progress.record(id(22), 42_000, 500_000)
        choose(10)
        assertEquals((1..10) + listOf(20, 21, 22), stored())
        repository.refreshAll()
        assertEquals((1..10) + listOf(20, 21, 22), stored())
        assertEquals(17, stock().leftOut)
    }

    @Test fun `counts what a limit would forget before it does`() = runTest {
        repository.subscribe(host(1..30))
        dao.addToQueue(id(20))
        val older = app.episodeLimit.older.first()
        assertEquals(listOf(19, 10, 0, 0), listOf(10, 20, 30, ALL_EPISODES).map(older::count))
        assertEquals(listOf(19, 0), listOf(stock().showId, -1L).map { older.count(10, it) })
        assertEquals((1..30).toList(), stored())
        choose(10)
        assertEquals(19, stock().leftOut)
        assertEquals(0, app.episodeLimit.older.first().count(10))
    }

    @Test fun `a new show starts within the limit`() = runTest {
        choose(10)
        repository.subscribe(host(1..30))
        assertEquals((1..10).toList(), stored())
        assertEquals(20, stock().leftOut)
        assertEquals(listOf(1, 2, 3), inbox())
    }

    @Test fun `a higher limit loads the episodes again, and not into the inbox`() = runTest {
        repository.subscribe(host(1..30))
        choose(10)
        choose(20)
        assertEquals((1..20).toList(), stored())
        choose(ALL_EPISODES)
        assertEquals((1..30).toList(), stored())
        assertEquals(0, stock().leftOut)
        assertEquals(listOf(1, 2, 3), inbox())
    }

    @Test fun `older episodes are there while you look at them`() = runTest {
        repository.subscribe(host(1..30))
        choose(10)
        val show = dao.allShows().single()
        assertTrue(repository.showOlder(show))
        assertEquals((1..30).toList(), stored())
        repository.refreshAll()
        assertEquals((1..30).toList(), stored())

        repository.hideOlder(show.id)
        repository.refreshAll()
        assertEquals((1..10).toList(), stored())
    }

    @Test fun `says so when older episodes can't be loaded`() = runTest {
        repository.subscribe(host(1..30))
        choose(10)
        assertEquals(false, repository.showOlder(dao.allShows().single().copy(feedUrl = feeds.link("/missing.xml"))))
        assertEquals((1..10).toList(), stored())
    }

    @Test fun `the history keeps what the limit forgets`() = runTest {
        repository.subscribe(host(1..30))
        dao.finishEpisode(id(25), 1)
        choose(10)
        repository.refreshAll()
        assertEquals(listOf("25"), dao.allHistory().map { it.title })
        choose(ALL_EPISODES)
        assertTrue(dao.playedState(id(25))!!.played)
    }
}
