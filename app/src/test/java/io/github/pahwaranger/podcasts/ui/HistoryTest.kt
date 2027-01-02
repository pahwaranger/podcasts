package io.github.pahwaranger.podcasts.ui

import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.EpisodeWithShow
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryTest {
    private val now = 100 * WEEK

    /** How many are left of a history with this many episodes from the last week, and this many from before. */
    private fun shown(lastWeek: Int, before: Int): Int {
        val times = List(lastWeek) { now - WEEK + lastWeek - it } + List(before) { now - WEEK - it }
        val history = times.mapIndexed { i, at ->
            EpisodeWithShow(Episode(i.toLong(), 0, "", "", "", "", "", 0, null, lastPlayedAt = at), "", null, "")
        }
        val recent = history.recent(now)
        assertEquals(history.take(recent.size), recent)
        return recent.size
    }

    @Test fun `history goes back a week, or ten episodes if that is more`() {
        assertEquals(12, shown(lastWeek = 12, before = 5))
        assertEquals(10, shown(lastWeek = 3, before = 20))
        assertEquals(10, shown(lastWeek = 0, before = 20))
        assertEquals(5, shown(lastWeek = 3, before = 2))
        assertEquals(0, shown(lastWeek = 0, before = 0))
    }

    private fun heard(vararg times: Pair<Long, Long>) = times.map { (id, at) ->
        EpisodeWithShow(Episode(id, 0, "", "", "", "", "", 0, null, lastPlayedAt = at), "", null, "")
    }

    private fun List<EpisodeWithShow>.ids() = map { it.episode.id }

    @Test fun `an episode keeps its place in history while it is in the player`() {
        val history = heard(1L to 90, 3L to 30, 2L to 20)
        assertEquals("Last played between the others", listOf(3L, 1L, 2L), history.holdingStill(Loaded(1, 25), since = 0).ids())
        assertEquals("Never played before", listOf(3L, 2L), history.holdingStill(Loaded(1, null), since = 0).ids())
        assertEquals("Cleared since", listOf(3L, 2L), history.holdingStill(Loaded(1, 25), since = 28).ids())
        assertEquals("Nothing in the player", listOf(1L, 3L, 2L), history.holdingStill(null, since = 0).ids())
    }
}
