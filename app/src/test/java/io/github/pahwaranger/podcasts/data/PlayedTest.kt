package io.github.pahwaranger.podcasts.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.pahwaranger.podcasts.TestApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayedTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val dao = app.dao

    private suspend fun store(vararg titles: String, subscribed: Boolean = true): List<Long> {
        val episodes = titles.map { Episode(0, 0, it, it, "", "", "https://a.com/$it", 1, null) }
        val show = Show(feedUrl = "https://a.com/${titles.first()}", title = "S", author = "", description = "", imageUrl = null, subscribed = subscribed)
        return dao.episodesOf(dao.addShow(show, episodes).id).map { it.id }
    }

    @Test fun `history has only what you listened to since it was cleared`() = runTest {
        val (a, b, c) = store("A", "B", "C")
        dao.saveProgress(a, 1_000, now = 10)
        dao.finishEpisode(b, now = 20)
        dao.setPlayedStates(listOf(PlayedState(c, 0, played = true, playedAt = 30)))
        assertEquals(listOf("B", "A"), dao.history(0).first().map { it.episode.title })
        assertEquals(listOf("B"), dao.history(10).first().map { it.episode.title })
    }

    @Test fun `played episodes leave the new ones of your shows`() = runTest {
        val (a, _) = store("A", "B")
        store("Other", subscribed = false)
        dao.setPlayedStates(listOf(PlayedState(a, 0, played = true, playedAt = 5)))
        assertEquals(listOf("B"), dao.inbox().first().map { it.episode.title })
    }

    @Test fun `what you have heard is what you played or started, of any show`() = runTest {
        val (a, b) = store("A", "B", "C")
        val (other) = store("Other", subscribed = false)
        dao.setPlayedStates(listOf(PlayedState(a, 0, played = true, playedAt = 5)))
        dao.saveProgress(b, 1_000, now = 10)
        dao.finishEpisode(other, now = 20)
        assertEquals(setOf("A", "B", "Other"), dao.heard().first().map { it.episode.title }.toSet())
    }

    @Test fun `the player's last word doesn't undo marking an episode`() = runTest {
        val (a) = store("A")
        app.progress.close(a)
        dao.setPlayedStates(listOf(PlayedState(a, 0, played = true, playedAt = 5)))
        app.progress.record(a, 42_000, 600_000)
        assertEquals(PlayedState(a, 0, played = true, playedAt = 5), dao.playedState(a))
        app.progress.open(a)
        app.progress.record(a, 42_000, 600_000)
        assertEquals(PlayedState(a, 42_000, played = false, playedAt = null), dao.playedState(a))
    }

    @Test fun `a show you marked episodes of is remembered, and what you marked`() = runTest {
        val (kept) = store("Kept", subscribed = false)
        store("Gone", subscribed = false)
        dao.setPlayedStates(listOf(PlayedState(kept, 0, played = true, playedAt = 5)))
        dao.forgetUnfollowed()
        assertEquals(listOf("https://a.com/Kept"), dao.storedShows().map { it.feedUrl })
        assertEquals(listOf("Kept"), dao.allHistory().map { it.title })
    }

    @Test fun `unmarking an episode you never listened to leaves no trace, and marking keeps when you last listened`() = runTest {
        val (a, b) = store("A", "B")
        dao.saveProgress(a, 1_000, now = 10)
        val before = listOf(a, b).map { dao.playedState(it)!! }
        dao.setPlayedStates(listOf(a, b).map { PlayedState(it, 0, played = true, playedAt = 20) })
        assertEquals(listOf(10L, null), dao.allHistory().map { it.lastPlayedAt })
        dao.setPlayedStates(before)
        assertEquals(listOf(History(1, "A", "A", 1, null, 1_000, played = false, lastPlayedAt = 10, playedAt = null)), dao.allHistory().map { it.copy(showId = 1) })
    }

    @Test fun `the length the player found stays with the history`() = runTest {
        val (a) = store("A")
        app.progress.record(a, 42_000, 600_000)
        assertEquals(600_000L, dao.allHistory().single().durationMs)
        app.progress.record(a, 43_000, 610_000)
        assertEquals(listOf(610_000L, 610_000L), listOf(dao.allHistory().single().durationMs, dao.episode(a).first()?.episode?.durationMs))
    }
}
