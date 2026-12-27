package io.github.pahwaranger.podcasts.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.pahwaranger.podcasts.PodcastsApp
import io.github.pahwaranger.podcasts.data.EpisodeWithShow
import io.github.pahwaranger.podcasts.data.PodcastDao
import io.github.pahwaranger.podcasts.data.PodcastRepository
import io.github.pahwaranger.podcasts.data.Show
import io.github.pahwaranger.podcasts.data.SubscribeResult
import io.github.pahwaranger.podcasts.playback.Playback
import io.github.pahwaranger.podcasts.playback.SKIP_BACK_MS
import io.github.pahwaranger.podcasts.playback.SKIP_FORWARD_MS
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HomeState(val shows: List<HomeShow>, val episodes: List<EpisodeWithShow>)

data class HomeShow(val show: Show, val hasNew: Boolean)

/** The episode in the mini player: the one loaded now, or else the last one you were listening to. */
data class NowPlaying(
    val row: EpisodeWithShow,
    val playing: Boolean,
    val positionMs: Long,
    val durationMs: Long?,
    val failed: Boolean,
) {
    val progress get() = durationMs?.let { (positionMs.toFloat() / it).coerceIn(0f, 1f) } ?: 0f
}

sealed interface RssDialog {
    data object Hidden : RssDialog
    data class Open(val busy: Boolean = false, val problem: SubscribeResult? = null) : RssDialog
}

sealed interface Message {
    data class Subscribed(val title: String) : Message
    data class AlreadySubscribed(val title: String) : Message
    data class RefreshFailed(val shows: Int) : Message
}

class PodcastsViewModel(
    dao: PodcastDao,
    private val repository: PodcastRepository,
    private val playback: Playback,
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    val shows: StateFlow<List<Show>?> = dao.shows().state(null)

    /** Null until the first read finishes, so the empty screen doesn't flash at launch. */
    val home: StateFlow<HomeState?> =
        combine(dao.shows(), dao.newEpisodes()) { shows, episodes -> homeState(shows, episodes, now()) }.state(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val nowPlaying: StateFlow<NowPlaying?> = combine(
        playback.state,
        playback.state.map { it.episodeId }.distinctUntilChanged().flatMapLatest { id ->
            if (id == null) dao.lastPlayed() else dao.episode(id)
        },
    ) { state, row ->
        when {
            row == null -> null
            state.episodeId == row.episode.id -> NowPlaying(
                row, state.playing, state.positionMs, state.durationMs ?: row.episode.durationMs, state.failed,
            )
            else -> NowPlaying(row, false, row.episode.positionMs, row.episode.durationMs, false)
        }
    }.state(null)

    val rssDialog = MutableStateFlow<RssDialog>(RssDialog.Hidden)
    val refreshing = MutableStateFlow(false)

    private val _messages = Channel<Message>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    private var refreshedAt = 0L

    fun openRssDialog() { rssDialog.value = RssDialog.Open() }

    fun closeRssDialog() { rssDialog.value = RssDialog.Hidden }

    fun subscribe(link: String) {
        if ((rssDialog.value as? RssDialog.Open)?.busy == true) return
        rssDialog.value = RssDialog.Open(busy = true)
        viewModelScope.launch {
            when (val result = repository.subscribe(link)) {
                is SubscribeResult.Subscribed -> done(Message.Subscribed(result.title))
                is SubscribeResult.AlreadySubscribed -> done(Message.AlreadySubscribed(result.title))
                else -> if (rssDialog.value is RssDialog.Open) rssDialog.value = RssDialog.Open(problem = result)
            }
        }
    }

    private suspend fun done(message: Message) {
        rssDialog.value = RssDialog.Hidden
        _messages.send(message)
    }

    /** Called whenever the app comes to the front. Quiet, because nobody asked for it. */
    fun refreshIfStale() {
        if (now() - refreshedAt > 15 * 60_000) refresh(quiet = true)
    }

    fun refresh(quiet: Boolean = false) {
        if (refreshing.value) return
        refreshing.value = !quiet
        refreshedAt = now()
        viewModelScope.launch {
            val failed = try { repository.refreshAll() } finally { refreshing.value = false }
            if (failed > 0 && !quiet) _messages.send(Message.RefreshFailed(failed))
        }
    }

    fun togglePlay(episodeId: Long) {
        val state = playback.state.value
        if (state.episodeId == episodeId && state.playing) playback.pause() else playback.play(episodeId)
    }

    fun skipBack() = skip(-SKIP_BACK_MS)

    fun skipForward() = skip(SKIP_FORWARD_MS)

    private fun skip(by: Long) {
        val current = nowPlaying.value ?: return
        seekTo(current.positionMs + by)
    }

    fun seekTo(positionMs: Long) {
        val current = nowPlaying.value ?: return
        val target = positionMs.coerceIn(0, current.durationMs ?: Long.MAX_VALUE)
        playback.seekTo(current.row.episode.id, target)
    }

    private fun <T> kotlinx.coroutines.flow.Flow<T>.state(initial: T) =
        stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as PodcastsApp
                PodcastsViewModel(app.dao, app.repository, app.playback)
            }
        }
    }
}

/** Shows with the latest episodes come first. A dot marks an episode from the last week that you haven't started. */
fun homeState(shows: List<Show>, episodes: List<EpisodeWithShow>, now: Long): HomeState {
    val byShow = episodes.groupBy { it.episode.showId }
    val sorted = shows.sortedByDescending { show -> byShow[show.id]?.maxOf { it.episode.publishedAt } ?: 0L }
    return HomeState(
        shows = sorted.map { show ->
            HomeShow(show, byShow[show.id].orEmpty().any {
                it.episode.lastPlayedAt == null && now - it.episode.publishedAt < WEEK
            })
        },
        episodes = episodes,
    )
}
