package io.github.pahwaranger.podcasts.playback

import io.github.pahwaranger.podcasts.data.PodcastDao
import java.util.concurrent.ConcurrentHashMap

/** Remembers where you are in each episode. */
class ProgressRecorder(private val dao: PodcastDao, private val now: () -> Long = System::currentTimeMillis) {
    private val closed: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    /** Ignores an episode's place from now on. The player's last words would undo marking it as played. */
    fun close(episodeId: Long) { closed += episodeId }

    /** The episode is about to be played, or marked as unplayed. */
    fun open(episodeId: Long) { closed -= episodeId }

    suspend fun record(episodeId: Long, positionMs: Long, durationMs: Long?) {
        if (episodeId in closed) return
        if (durationMs != null) dao.saveDuration(episodeId, durationMs)
        if (episodeId in closed) return
        dao.saveProgress(episodeId, positionMs.coerceAtLeast(0), now())
    }

    /** Marks it played and takes it off the queue. */
    suspend fun finish(episodeId: Long) = dao.finishEpisode(episodeId, now())
}
