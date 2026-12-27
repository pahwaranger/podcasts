package io.github.pahwaranger.podcasts.playback

import io.github.pahwaranger.podcasts.data.PodcastDao

/** Remembers where you are in each episode. */
class ProgressRecorder(private val dao: PodcastDao, private val now: () -> Long = System::currentTimeMillis) {
    suspend fun record(episodeId: Long, positionMs: Long, durationMs: Long?) {
        if (durationMs != null) dao.saveDuration(episodeId, durationMs)
        dao.saveProgress(episodeId, positionMs.coerceAtLeast(0), now())
    }

    /** Marks it played and takes it off the queue. */
    suspend fun finish(episodeId: Long) = dao.finishEpisode(episodeId, now())
}
