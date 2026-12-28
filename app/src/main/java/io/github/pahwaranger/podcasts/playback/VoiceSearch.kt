package io.github.pahwaranger.podcasts.playback

import io.github.pahwaranger.podcasts.data.EpisodeWithShow
import io.github.pahwaranger.podcasts.data.PodcastDao
import kotlinx.coroutines.flow.first

/**
 * What to play for "play [words]". A show's name gives its latest episode that you haven't played. No words at all carry
 * on where you were. Null if nothing you follow goes by those words.
 */
suspend fun PodcastDao.spoken(words: String): EpisodeWithShow? {
    val new = newEpisodes().first()
    if (words.isBlank()) return lastPlayed().first() ?: new.firstOrNull()
    val asked = plain(words)
    if (asked.isEmpty()) return null
    val shows = shows().first()
    val show = shows.firstOrNull { plain(it.title) == asked } ?: shows.firstOrNull { asked in plain(it.title) }
    if (show != null) {
        val episodes = catalogue(show.id).first()
        return (episodes.firstOrNull { !it.played } ?: episodes.firstOrNull())?.let { episode(it.id).first() }
    }
    return new.firstOrNull { asked in plain(it.episode.title) }
}

/** Only the letters and digits count, because speech has no punctuation. "The" is often left out. */
private fun plain(name: String) = name.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().removePrefix("the ")
