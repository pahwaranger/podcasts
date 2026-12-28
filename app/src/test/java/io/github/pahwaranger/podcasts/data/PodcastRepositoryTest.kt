package io.github.pahwaranger.podcasts.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.SampleEpisode
import io.github.pahwaranger.podcasts.SampleFeeds
import io.github.pahwaranger.podcasts.SampleMp3
import io.github.pahwaranger.podcasts.TestApp
import io.github.pahwaranger.podcasts.directory.FoundEpisode
import io.github.pahwaranger.podcasts.feed.ListedShow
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

    @Test fun `a private feed signs in with its link, and says so when it can't`() = runTest {
        val link = feeds.hostPrivate("Members Only", SampleEpisode("A", 1))
        assertEquals(SubscribeResult.NeedsSignIn, repository.subscribe(link))
        assertEquals(SubscribeResult.NeedsSignIn, repository.subscribe(link.replace("://", "://amy:wrong@")))
        assertEquals(SubscribeResult.Subscribed("Members Only"), repository.subscribe(link.replace("://", "://amy:s3cret@")))
        assertEquals(0, repository.refreshAll())
        assertEquals(true, home().single().episode.audioUrl.contains("://amy:s3cret@"))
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

    @Test fun `refreshing fills in the size of episodes from before the app kept it`() = runTest {
        repository.subscribe(feeds.host("Night Trains", SampleEpisode("A", 9, ads = true)))
        val a = home().single().episode
        dao.updateFromFeed(a.id, a.title, a.notes, a.summary, a.audioUrl, a.publishedAt, feedBytes = null)
        dao.saveDownloads(listOf(Download(a.id, DownloadState.DONE, addedAt = 1)))
        assertEquals(emptyList<Long>(), dao.unsearchedDownloads().first())
        repository.refreshAll()
        assertEquals(a, dao.episode(a.id).first()?.episode)
        assertEquals(SampleMp3.bytes(360).toLong(), a.feedBytes)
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

    @Test fun `a show you only look at stays out of your subscriptions`() = runTest {
        val opened = repository.open(feeds.host("Night Trains", SampleEpisode("A", 9)))
        assertEquals(listOf("A"), dao.catalogue(opened.showId!!).first().map { it.title })
        assertEquals(emptyList<Show>(), dao.shows().first())
        assertEquals(emptyList<String>(), home().map { it.episode.title })

        assertEquals(SubscribeResult.Subscribed("Night Trains"), repository.subscribe(feeds.link("/night-trains.xml")))
        assertEquals(listOf("A"), home().map { it.episode.title })
    }

    @Test fun `unsubscribing keeps your place for when you come back`() = runTest {
        val link = feeds.host("Night Trains", SampleEpisode("A", 9))
        repository.subscribe(link)
        val id = home().single().episode.id
        app.progress.record(id, 42_000, null)
        repository.unsubscribe(dao.allShows().single().id)
        assertEquals(emptyList<Show>(), dao.shows().first())

        // Refreshing or opening the show doesn't subscribe again.
        repository.open(link)
        assertEquals(emptyList<Show>(), dao.shows().first())
        repository.subscribe(link)
        assertEquals(42_000L, home().single().episode.positionMs)
    }

    @Test fun `forgets shows you looked at, unless you listened to them`() = runTest {
        val seen = repository.open(feeds.host("Seen", SampleEpisode("A", 9))).showId!!
        val heard = repository.open(feeds.host("Heard", SampleEpisode("B", 9))).showId!!
        repository.subscribe(feeds.host("Followed", SampleEpisode("C", 9)))
        app.progress.record(dao.catalogue(heard).first().single().id, 1_000, null)
        dao.forgetPreviews()
        assertNull(dao.show(seen).first())
        assertEquals("Heard", dao.show(heard).first()?.title)
        assertEquals(listOf("Followed"), dao.allShows().map { it.title })
    }

    @Test fun `http and https links to a feed are the same show`() = runTest {
        repository.subscribe(feeds.host("Night Trains", SampleEpisode("A", 9)))
        val https = feeds.link("/night-trains.xml").replace("http://", "https://")
        assertEquals(SubscribeResult.AlreadySubscribed("Night Trains"), repository.subscribe(https))
        assertEquals(emptyList<Show>(), repository.import(listOf(ListedShow(https, "Night Trains"))))
    }

    @Test fun `imports shows at once and fills them in later, even when some are down`() = runTest {
        repository.subscribe(feeds.host("Followed", SampleEpisode("Old", 50)))
        val looked = feeds.host("Looked at", SampleEpisode("L", 9))
        repository.open(looked)
        val added = repository.import(
            listOf(
                ListedShow(feeds.link("/followed.xml"), "Followed"), ListedShow(looked, "Looked at"),
                ListedShow(feeds.host("New", SampleEpisode("N", 1)), "Old name"), ListedShow(feeds.link("/gone.xml"), "Gone"),
            ),
        )
        assertEquals(listOf("Looked at", "Old name", "Gone"), added.map { it.title })
        assertEquals(4, dao.shows().first().size)
        assertEquals(1, repository.refresh(added))
        assertEquals(listOf("Followed", "Gone", "Looked at", "New"), dao.shows().first().map { it.title })
        assertEquals(listOf("N", "L", "Old"), home().map { it.episode.title })
    }

    @Test fun `opens a found episode from its feed, or as the directory has it`() = runTest {
        val link = feeds.host("Night Trains", SampleEpisode("A", 9))
        fun found(name: String) = FoundEpisode(link, name, name, "Notes", "https://example.com/$name.mp3", 5, null, "Night Trains", null)
        val a = repository.open(found("A"))!!
        assertEquals("Notes for A", dao.episode(a).first()!!.episode.notes)
        assertEquals(a, repository.open(found("A")))
        val dropped = repository.open(found("Dropped"))!!
        assertEquals("https://example.com/Dropped.mp3", dao.episode(dropped).first()!!.episode.audioUrl)
        assertNull(repository.open(found("A").copy(feedUrl = feeds.link("/missing.xml"))))
    }

    @Test fun `accepts links the way people paste them`() {
        for (link in listOf("https://a.com/f", " a.com/f ", "feed://a.com/f", "feed:https://a.com/f", "PCAST://a.com/f")) {
            assertEquals(link, "https://a.com/f", feedUrl(link).toString())
        }
        assertEquals("http://a.com/f", feedUrl("http://a.com/f").toString())
        for (link in listOf("", "hello", "my show", "ftp://a.com/f", "https://")) assertNull(link, feedUrl(link))
    }
}
