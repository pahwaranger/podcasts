package io.github.pahwaranger.podcasts

import androidx.room.Room
import io.github.pahwaranger.podcasts.data.PodcastDao
import io.github.pahwaranger.podcasts.data.PodcastDatabase
import io.github.pahwaranger.podcasts.playback.Playback
import io.github.pahwaranger.podcasts.playback.PlaybackState
import io.github.pahwaranger.podcasts.playback.ProgressRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The app as the tests on simulated Android run it: nothing on disk, and no sound. */
class TestApp : PodcastsApp() {
    override val database by lazy { Room.inMemoryDatabaseBuilder(this, PodcastDatabase::class.java).build() }
    override val playback: Playback by lazy { SilentPlayback(dao, progress) }

    override fun onTerminate() {
        database.close()
        super.onTerminate()
    }
}

/** Counts time ten times faster than real, and saves your place the way the real player does. */
class SilentPlayback(private val dao: PodcastDao, private val progress: ProgressRecorder) : Playback {
    override val state = MutableStateFlow(PlaybackState())
    private val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1))
    private var ticking: Job? = null

    override fun play(episodeId: Long) {
        scope.launch {
            if (state.value.episodeId != episodeId) {
                save()
                val episode = dao.episode(episodeId).first()!!.episode
                state.value = PlaybackState(episodeId, true, episode.positionMs, episode.durationMs)
            }
            state.value = state.value.copy(playing = true)
            ticking?.cancel()
            ticking = scope.launch {
                while (true) {
                    delay(50)
                    state.value = state.value.run { copy(positionMs = positionMs + 500) }
                }
            }
        }
    }

    override fun pause() {
        scope.launch {
            ticking?.cancel()
            state.value = state.value.copy(playing = false)
            save()
        }
    }

    override fun seekTo(episodeId: Long, positionMs: Long) {
        scope.launch {
            if (state.value.episodeId == episodeId) {
                state.value = state.value.copy(positionMs = positionMs)
                save()
            } else {
                progress.record(episodeId, positionMs, null)
            }
        }
    }

    private suspend fun save() {
        val now = state.value
        progress.record(now.episodeId ?: return, now.positionMs, now.durationMs)
    }
}
