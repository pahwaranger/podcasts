package io.github.pahwaranger.podcasts.ui

import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.EpisodeWithShow
import io.github.pahwaranger.podcasts.data.Show
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeStateTest {
    private val now = 100 * WEEK

    private fun show(id: Long) = Show(id, "feed$id", "Show $id", "", "", null)

    private fun episode(show: Long, publishedAt: Long, lastPlayedAt: Long? = null) = EpisodeWithShow(
        Episode(0, show, "", "", "", "", "", publishedAt, null, lastPlayedAt = lastPlayedAt), "Show $show", null, "feed$show",
    )

    @Test fun `shows with the latest episodes come first, in the inbox or not, and those with none last`() {
        val state = homeState(listOf(show(1), show(2), show(3)), listOf(episode(2, now - 2)), mapOf(3L to now - 1, 2L to now - 2), now)
        assertEquals(listOf(3L, 2L, 1L), state.shows.map { it.show.id })
    }

    @Test fun `the dot marks episodes from the last week that you haven't started`() {
        val episodes = listOf(episode(1, now - 1), episode(2, now - 2, lastPlayedAt = now), episode(3, now - WEEK))
        assertEquals(listOf(true, false, false), homeState(listOf(show(1), show(2), show(3)), episodes, emptyMap(), now).shows.map { it.hasNew })
    }
}
