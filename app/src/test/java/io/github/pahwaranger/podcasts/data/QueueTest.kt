package io.github.pahwaranger.podcasts.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.TestApp
import io.github.pahwaranger.podcasts.ui.queueCount
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QueueTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val dao = app.dao

    private suspend fun store(vararg titles: String, subscribed: Boolean = true): List<Long> {
        val episodes = titles.map { Episode(0, 0, it, it, "", "", "https://a.com/$it", 1, null) }
        val id = dao.addShow(Show(feedUrl = "https://a.com/${titles.first()}", title = "S", author = "", description = "", imageUrl = null, subscribed = subscribed), episodes).id
        return dao.episodesOf(id).map { it.id }
    }

    private suspend fun queue() = dao.queue().first().map { it.episode.title }

    private suspend fun inbox() = dao.inbox().first().map { it.episode.title }

    @Test fun `episodes join at the end, once`() = runTest {
        val (a, b, c) = store("A", "B", "C")
        listOf(b, a, b, c).forEach { dao.addToQueue(it) }
        assertEquals(listOf("B", "A", "C"), queue())
    }

    @Test fun `queueing takes an episode out of the inbox, and leaving the queue doesn't bring it back`() = runTest {
        val (a, b) = store("A", "B")
        assertEquals(true, dao.addToQueue(a))
        assertEquals(listOf("B"), inbox())
        assertEquals(false, dao.addToQueue(a))
        dao.removeFromQueue(listOf(a))
        assertEquals(listOf("B"), inbox())
        assertEquals(listOf(b), dao.inboxIds())
    }

    @Test fun `subscribing leaves what is queued out of the inbox`() = runTest {
        val (a) = store("A", "B", subscribed = false)
        dao.addToQueue(a)
        dao.follow(dao.episode(a).first()!!.episode.showId)
        assertEquals(listOf("B"), inbox())
    }

    @Test fun `an episode queued during a drag stays at the end`() = runTest {
        val (a, b, c) = store("A", "B", "C")
        listOf(a, b, c).forEach { dao.addToQueue(it) }
        dao.reorderQueue(listOf(b, a))
        assertEquals(listOf("B", "A", "C"), queue())
    }

    @Test fun `removed episodes go back to their places`() = runTest {
        val (a, b, c) = store("A", "B", "C")
        listOf(a, b, c).forEach { dao.addToQueue(it) }
        val before = dao.queueNow()
        dao.removeFromQueue(listOf(b))
        assertEquals(listOf("A", "C"), queue())
        dao.restoreToQueue(before.filter { it.episodeId == b })
        assertEquals(listOf("A", "B", "C"), queue())
    }

    @Test fun `finishing an episode takes it off the queue`() = runTest {
        val (a, b) = store("A", "B")
        listOf(a, b).forEach { dao.addToQueue(it) }
        app.progress.finish(a)
        assertEquals(listOf("B"), queue())
    }

    @Test fun `what is in the player counts once, until it has finished`() = runTest {
        val (a, b, c) = store("A", "B", "C")
        suspend fun count(playing: Long?) = queueCount(playing?.let { dao.episode(it).first() }, dao.queue().first())
        assertEquals(0, count(null))
        assertEquals(1, count(a))
        listOf(b, c).forEach { dao.addToQueue(it) }
        assertEquals(2, count(null))
        assertEquals(3, count(a))
        assertEquals(2, count(b))
        // The last one stays in the player when nothing comes after it.
        listOf(a, b, c).forEach { app.progress.finish(it) }
        assertEquals(0, count(c))
    }

    @Test fun `shows you only looked at are kept while an episode is queued or downloaded`() = runTest {
        dao.addToQueue(store("Queued", subscribed = false).single())
        dao.saveDownloads(listOf(Download(store("Downloaded", subscribed = false).single(), addedAt = 1)))
        val gone = store("Gone", subscribed = false).single()
        dao.forgetUnfollowed()
        assertEquals(listOf("Queued"), queue())
        assertEquals(1, dao.downloads().first().size)
        assertEquals(null, dao.episode(gone).first())
    }
}
