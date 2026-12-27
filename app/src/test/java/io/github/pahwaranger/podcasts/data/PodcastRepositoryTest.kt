package io.github.pahwaranger.podcasts.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.SampleEpisode
import io.github.pahwaranger.podcasts.SampleFeeds
import io.github.pahwaranger.podcasts.TestApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PodcastRepositoryTest {
    @get:Rule val feeds = SampleFeeds()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val dao = app.dao
    private val repository = app.repository

    private suspend fun home() = dao.newEpisodes().first()

    @Test fun `subscribing stores the show and its episodes, newest first`() = runTest {
        val link = feeds.host("Night Trains", SampleEpisode("Old", 50), SampleEpisode("New", 1, "&lt;p&gt;Hi &lt;b&gt;you&lt;/b&gt;&lt;/p&gt;"))
        assertEquals(SubscribeResult.Subscribed("Night Trains"), repository.subscribe(link))
        assertEquals(listOf("New", "Old"), home().map { it.episode.title })
        assertEquals("Night Trains", home().first().showTitle)
        assertEquals("Hi you", home().first().episode.summary)
        assertEquals(SubscribeResult.AlreadySubscribed("Night Trains"), repository.subscribe(link))
        assertEquals(1, dao.allShows().size)
    }

    @Test fun `failed links store nothing`() = runTest {
        assertEquals(SubscribeResult.InvalidLink, repository.subscribe("hello"))
        assertEquals(SubscribeResult.NotAPodcast, repository.subscribe(feeds.link("/page")))
        assertEquals(SubscribeResult.Unreachable, repository.subscribe(feeds.link("/missing.xml")))
        assertEquals(emptyList<Show>(), dao.allShows())
    }

    @Test fun `refreshing adds and corrects episodes but keeps your place`() = runTest {
        repository.subscribe(feeds.host("Night Trains", SampleEpisode("A", 9), SampleEpisode("B", 8)))
        val (b, a) = home().map { it.episode.id }
        app.progress.record(a, 42_000, 500_000)
        app.progress.finish(b)

        feeds.host("Night Trains", SampleEpisode("A", 9, "Fixed notes"), SampleEpisode("B", 8), SampleEpisode("C", 1))
        assertEquals(0, repository.refreshAll())

        assertEquals(listOf("C", "A"), home().map { it.episode.title })
        val kept = home().last().episode
        assertEquals(listOf(a, 42_000L, 500_000L, "Fixed notes"), listOf(kept.id, kept.positionMs, kept.durationMs, kept.summary))
    }

    @Test fun `episodes that leave the feed stay in the app`() = runTest {
        repository.subscribe(feeds.host("Night Trains", SampleEpisode("A", 9)))
        feeds.host("Night Trains", SampleEpisode("B", 1))
        repository.refreshAll()
        assertEquals(listOf("B", "A"), home().map { it.episode.title })
    }

    @Test fun `one broken show doesn't stop the others from refreshing`() = runTest {
        dao.addShow(Show(feedUrl = feeds.link("/missing.xml"), title = "Gone", author = "", description = "", imageUrl = null), emptyList())
        repository.subscribe(feeds.host("Night Trains", SampleEpisode("A", 9)))
        feeds.host("Night Trains", SampleEpisode("A", 9), SampleEpisode("B", 1))
        assertEquals(1, repository.refreshAll())
        assertEquals(listOf("B", "A"), home().map { it.episode.title })
        assertEquals(listOf("Gone", "Night Trains"), dao.shows().first().map { it.title })
    }

    @Test fun `offers the most recent unfinished episode to resume`() = runTest {
        repository.subscribe(feeds.host("Night Trains", SampleEpisode("A", 9), SampleEpisode("B", 8)))
        assertNull(dao.lastPlayed().first())
        val (b, a) = home().map { it.episode.id }
        dao.saveProgress(a, 1_000, now = 1)
        dao.saveProgress(b, 2_000, now = 2)
        assertEquals("B", dao.lastPlayed().first()?.episode?.title)
        dao.markFinished(b, now = 3)
        assertEquals("A", dao.lastPlayed().first()?.episode?.title)
    }

    @Test fun `accepts links the way people paste them`() {
        for (link in listOf("https://a.com/f", " a.com/f ", "feed://a.com/f", "feed:https://a.com/f", "PCAST://a.com/f")) {
            assertEquals(link, "https://a.com/f", feedUrl(link).toString())
        }
        assertEquals("http://a.com/f", feedUrl("http://a.com/f").toString())
        for (link in listOf("", "hello", "my show", "ftp://a.com/f", "https://")) assertNull(link, feedUrl(link))
    }
}
