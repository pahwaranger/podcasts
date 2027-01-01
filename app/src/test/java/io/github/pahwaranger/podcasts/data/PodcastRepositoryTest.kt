package io.github.pahwaranger.podcasts.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.SampleEpisode
import io.github.pahwaranger.podcasts.SampleFeeds
import io.github.pahwaranger.podcasts.TestApp
import io.github.pahwaranger.podcasts.directory.FoundEpisode
import io.github.pahwaranger.podcasts.feed.ListedShow
import io.github.pahwaranger.podcasts.feed.plainText
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlin.system.measureNanoTime
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PodcastRepositoryTest {
    @get:Rule val feeds = SampleFeeds()
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val dao = app.dao
    private val repository = app.repository

    private suspend fun home() = dao.inbox().first()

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
        assertEquals(Refreshed(0, 0), repository.refreshAll())
        assertEquals(true, home().single().episode.audioUrl.contains("://amy:s3cret@"))
    }

    @Test fun `refreshing adds and corrects episodes but keeps your place`() = runTest {
        repository.subscribe(feeds.host("Night Trains", SampleEpisode("A", 9), SampleEpisode("B", 8)))
        val (b, a) = home().map { it.episode.id }
        app.progress.record(a, 42_000, 500_000)
        app.progress.finish(b)

        feeds.host("Night Trains", SampleEpisode("A", 9, "Fixed notes"), SampleEpisode("B", 8), SampleEpisode("C", 1))
        assertEquals(Refreshed(failed = 0, new = 1), repository.refreshAll())

        assertEquals(listOf("C", "A"), home().map { it.episode.title })
        val kept = home().last().episode
        assertEquals(listOf(a, 42_000L, 500_000L, "Fixed notes"), listOf(kept.id, kept.positionMs, kept.durationMs, kept.summary))
    }

    /** The screen calls it from the main thread, which has an animation to draw in the meantime. */
    @Test fun `refreshing a long feed leaves the thread that asks for it free`() {
        val notes = "&lt;p&gt;A line of the notes, with a &lt;b&gt;word&lt;/b&gt; in bold.&lt;/p&gt;".repeat(100)
        val link = feeds.host("Night Trains", *Array(1_000) { SampleEpisode("$it", 2_000L - it, notes) })
        val html = notes.replace("&lt;", "<").replace("&gt;", ">")
        val work = measureNanoTime { repeat(1_000) { plainText(html) } }

        var busy = 0L
        val executor = Executors.newSingleThreadExecutor()
        val caller = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) = executor.execute { busy += measureNanoTime(block::run) }
        }
        runBlocking(caller) {
            repository.subscribe(link)
            repository.refreshAll()
        }
        executor.shutdown()
        executor.awaitTermination(10, TimeUnit.SECONDS)
        assertTrue("Busy for ${busy / 1_000_000} ms, and the notes alone take ${work / 1_000_000} ms", busy < work / 2)
    }

    /** Anything that is written makes every list on the screen load again. */
    @Test fun `a show that hasn't changed isn't written again`() = runTest {
        repository.subscribe(feeds.host("Night Trains", SampleEpisode("A", 9)))
        val show = dao.allShows().single()
        assertEquals(0, dao.updateShow(show.id, show.title, show.author, show.description, show.imageUrl))
        assertEquals(1, dao.updateShow(show.id, show.title, show.author, show.description, "https://example.com/new.png"))
        assertEquals("https://example.com/new.png", dao.allShows().single().imageUrl)
    }

    @Test fun `forgets episodes that leave the feed, except for queued and downloaded ones and the one in the player`() = runTest {
        val names = listOf("Stays", "Heard", "Played", "Queued", "Downloaded", "On Home")
        repository.subscribe(feeds.host("Night Trains", *names.mapIndexed { i, name -> SampleEpisode(name, 9L - i) }.toTypedArray()))
        val show = dao.allShows().single().id
        val ids = dao.episodesOf(show).associate { it.title to it.id }
        dao.saveProgress(ids.getValue("Heard"), 42_000, now = 2)
        dao.markFinished(ids.getValue("Played"), now = 3)
        dao.addToQueue(ids.getValue("Queued"))
        dao.saveDownloads(listOf(Download(ids.getValue("Downloaded"), addedAt = 1)))
        suspend fun left() = dao.episodesOf(show).map { it.title }.toSet()

        feeds.host("Night Trains")
        repository.refreshAll()
        assertEquals("An empty feed changes nothing", names.toSet(), left())

        feeds.host("Night Trains", SampleEpisode("Stays", 9))
        repository.refreshAll()
        assertEquals(setOf("Stays", "Heard", "Queued", "Downloaded"), left())

        // It leaves the player, and the others are no longer needed either.
        dao.saveProgress(ids.getValue("Stays"), 1_000, now = 4)
        val queued = dao.queueNow()
        dao.removeFromQueue(listOf(ids.getValue("Queued")))
        dao.deleteDownloads(listOf(ids.getValue("Downloaded")))
        repository.refreshAll()
        assertEquals(setOf("Stays"), left())

        // An undo can come too late.
        dao.restoreToQueue(queued)
        dao.addToQueue(ids.getValue("Queued"))
        dao.saveDownloads(listOf(Download(ids.getValue("Downloaded"), addedAt = 1)))
        assertEquals(emptyList<Queued>(), dao.queueNow())
        assertEquals(emptyList<DownloadRow>(), dao.downloads().first())
    }

    @Test fun `one broken show doesn't stop the others from refreshing`() = runTest {
        dao.addShow(Show(feedUrl = feeds.link("/missing.xml"), title = "Gone", author = "", description = "", imageUrl = null), emptyList())
        repository.subscribe(feeds.host("Night Trains", SampleEpisode("A", 9)))
        feeds.host("Night Trains", SampleEpisode("A", 9), SampleEpisode("B", 1))
        assertEquals(listOf("Gone"), repository.refreshAll().failedShows)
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
        assertEquals(listOf("Gone"), repository.refresh(added).failedShows)
        assertEquals(listOf("Followed", "Gone", "Looked at", "New"), dao.shows().first().map { it.title })
        assertEquals(listOf("N", "L", "Old"), home().map { it.episode.title })
    }

    private fun numbered(numbers: IntRange) = numbers.map { SampleEpisode("$it", 100L - it) }.toTypedArray()

    private suspend fun titles() = home().map { it.episode.title }

    @Test fun `a new show brings its latest three episodes, and then each new one`() = runTest {
        repository.subscribe(feeds.host("Night Trains", *numbered(1..10)))
        assertEquals(listOf("10", "9", "8"), titles())
        assertEquals(10, dao.unplayed().size)
        feeds.host("Night Trains", *numbered(1..15))
        repository.refreshAll()
        assertEquals((15 downTo 8).map { "$it" }, titles())
    }

    @Test fun `a show you looked at or left brings three too, even if it has published more since`() = runTest {
        val link = feeds.host("Night Trains", *numbered(1..10))
        repository.open(link)
        feeds.host("Night Trains", *numbered(1..15))
        repository.subscribe(link)
        assertEquals(listOf("10", "9", "8"), titles())
        repository.catchUp(link)
        assertEquals(listOf("15", "14", "13"), titles())

        repository.unsubscribe(dao.allShows().single().id)
        feeds.host("Night Trains", *numbered(1..20))
        repository.subscribe(link)
        repository.catchUp(link)
        assertEquals(listOf("20", "19", "18"), titles())
    }

    @Test fun `imported shows bring three each`() = runTest {
        val added = repository.import(listOf(ListedShow(feeds.host("Night Trains", *numbered(1..10)), "Night Trains")))
        repository.refresh(added, starting = true)
        assertEquals(listOf("10", "9", "8"), titles())
    }

    @Test fun `an import that was cut short brings three when it is picked up`() = runTest {
        repository.import(listOf(ListedShow(feeds.host("Night Trains", *numbered(1..10)), "Night Trains")))
        repository.refreshAll()
        assertEquals(listOf("10", "9", "8"), titles())
    }

    @Test fun `old episodes that turn up in a feed stay out of the inbox`() = runTest {
        repository.subscribe(feeds.host("Night Trains", *numbered(5..10)))
        feeds.host("Night Trains", *numbered(1..10))
        repository.refreshAll()
        assertEquals(listOf("10", "9", "8"), titles())
    }

    @Test fun `clearing the inbox marks nothing as played, and can be undone`() = runTest {
        repository.subscribe(feeds.host("Night Trains", *numbered(1..10)))
        app.progress.record(home().first().episode.id, 42_000, null)
        val cleared = dao.clearInbox()
        assertEquals(emptyList<String>(), titles())
        assertEquals(10, dao.unplayed().size)
        assertEquals(42_000L, dao.unplayed().first().episode.positionMs)

        // It stays empty when the shows are checked again, until something new comes out.
        repository.refreshAll()
        assertEquals(emptyList<String>(), titles())
        feeds.host("Night Trains", *numbered(1..11))
        repository.refreshAll()
        assertEquals(listOf("11"), titles())
        dao.setInInbox(cleared, true)
        assertEquals(listOf("11", "10", "9", "8"), titles())
    }

    @Test fun `what you clear right after subscribing stays away while the show is still being checked`() = runTest {
        val link = feeds.host("Night Trains", *numbered(1..10))
        repository.subscribe(link)
        dao.clearInbox()
        repository.catchUp(link)
        assertEquals(emptyList<String>(), titles())
    }

    @Test fun `clearing takes everything, also what is too far down to be listed`() = runTest {
        val show = Show(feedUrl = "https://a.com/f", title = "Night Trains", author = "", description = "", imageUrl = null)
        val id = dao.addShow(show, (1..2_500).map { Episode(0, 0, "$it", "$it", "", "", "", it.toLong(), null) }).id
        dao.setInInbox(dao.episodesOf(id).map { it.id }, true)
        assertEquals(2_500, dao.clearInbox().size)
        assertEquals(emptyList<String>(), titles())
    }

    @Test fun `opens a found episode from its feed, or as the directory has it`() = runTest {
        val link = feeds.host("Night Trains", SampleEpisode("A", 9))
        fun found(name: String) = FoundEpisode(link, name, name, "Notes", "https://example.com/$name.mp3", 5, null, "Night Trains", null)
        val a = repository.open(found("A"))!!
        assertEquals("Notes for A", dao.episode(a).first()!!.episode.notes)
        assertEquals(a, repository.open(found("A")))
        val dropped = repository.open(found("Dropped"))!!
        assertEquals("https://example.com/Dropped.mp3", dao.episode(dropped).first()!!.episode.audioUrl)
        assertEquals("Notes", dao.episode(dropped).first()!!.episode.notes)
        assertNull(repository.open(found("A").copy(feedUrl = feeds.link("/missing.xml"))))
    }

    @Test fun `opening a found episode gives a stored one its cover, unless it is just the show's`() = runTest {
        val link = feeds.host("Night Trains", SampleEpisode("A", 9), SampleEpisode("B", 8))
        fun found(name: String, cover: String) =
            FoundEpisode(link, name, name, "", "https://example.com/$name.mp3", 5, null, "Night Trains", "show.png", cover)
        suspend fun cover(found: FoundEpisode) = dao.episode(repository.open(found)!!).first()!!.episode.imageUrl
        assertNull(cover(found("A", "show.png")))
        assertEquals("a.png", cover(found("A", "a.png")))
        assertEquals("Keeps the one it has", "a.png", cover(found("A", "other.png")))
        assertNull("The show's cover isn't known", cover(found("B", "b.png").copy(showImageUrl = null)))
    }

    private suspend fun notes() = dao.storedShows().flatMap { dao.episodesOf(it.id) }.associate { it.title to it.notes }

    private suspend fun row(title: String) =
        dao.episode(dao.storedShows().flatMap { dao.episodesOf(it.id) }.single { it.title == title }.id).first()!!

    private fun days(vararg ages: Pair<String, Int>) = ages.map { (title, age) -> SampleEpisode(title, age * 24L) }.toTypedArray()

    @Test fun `stores the full notes only of what is on Home or downloaded, and loads the rest`() = runTest {
        val episodes = days("A" to 1, "B" to 2, "C" to 3, "D" to 4, "E" to 5)
        repository.subscribe(feeds.host("Night Trains", *episodes))
        assertEquals(mapOf("A" to "Notes for A", "B" to "Notes for B", "C" to "Notes for C", "D" to "", "E" to ""), notes())
        assertEquals("Notes for D", row("D").episode.summary)
        assertEquals("Notes for D", repository.loadNotes(row("D")))

        dao.saveDownloads(listOf(Download(row("E").episode.id, addedAt = 1)))
        repository.keepNotes(row("E").episode.id)
        assertEquals("Notes for E", notes()["E"])
        app.progress.finish(row("A").episode.id)
        repository.refreshAll()
        assertEquals(mapOf("A" to "", "B" to "Notes for B", "C" to "Notes for C", "D" to "", "E" to "Notes for E"), notes())
    }

    @Test fun `says whether the feed no longer has the notes or can't be reached`() = runTest {
        repository.subscribe(feeds.host("Night Trains", *days("A" to 1, "B" to 2, "C" to 3, "D" to 4)))
        val d = row("D")
        // Another app start, which remembers nothing of the feed.
        val later = PodcastRepository(dao, OkHttpClient())
        feeds.host("Night Trains", *days("A" to 1))
        assertNull(later.loadNotes(d))
        assertTrue(runCatching { later.loadNotes(d.copy(showFeedUrl = feeds.link("/missing.xml"))) }.exceptionOrNull() is IOException)
        later.keepNotes(d.episode.id)
        assertEquals("", notes()["D"])
    }

    @Test fun `opening a found episode stores its full notes`() = runTest {
        val link = feeds.host("Night Trains", *days("A" to 1, "B" to 2))
        repository.open(FoundEpisode(link, "A", "A", "Short", "https://example.com/A.mp3", 5, null, "Night Trains", null))
        assertEquals(mapOf("A" to "Notes for A", "B" to ""), notes())
    }

    @Test fun `removing the notes that older versions stored makes the database smaller`() = runTest {
        val database = Room.databaseBuilder(app, PodcastDatabase::class.java, "large.db").build()
        val dao = database.podcasts()
        val long = "word ".repeat(1_000)
        val episodes = (1..400).map { SampleEpisode("$it", it * 24L, long) }.toTypedArray()
        val link = feeds.host("Night Trains", *episodes)
        val show = dao.insertShow(Show(feedUrl = link, title = "Night Trains", author = "", description = "", imageUrl = null))
        dao.insertEpisodes(episodes.map { Episode(0, show, it.title, it.title, long, long.take(SUMMARY_LENGTH), "", 1, null, inInbox = false) })
        database.shrink()
        fun size() = listOf("", "-wal").sumOf { app.getDatabasePath("large.db$it").length() }
        val before = size()
        assertTrue("$before", before > 2_000_000)

        assertTrue(PodcastRepository(dao, OkHttpClient()).dropOldNotes())
        database.shrink()
        assertTrue("${size()}", size() < before / 5)
        database.close()
    }

    @Test fun `accepts links the way people paste them`() {
        for (link in listOf("https://a.com/f", " a.com/f ", "feed://a.com/f", "feed:https://a.com/f", "PCAST://a.com/f")) {
            assertEquals(link, "https://a.com/f", feedUrl(link).toString())
        }
        assertEquals("http://a.com/f", feedUrl("http://a.com/f").toString())
        for (link in listOf("", "hello", "my show", "ftp://a.com/f", "https://")) assertNull(link, feedUrl(link))
    }
}
