package io.github.pahwaranger.podcasts.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.pahwaranger.podcasts.PodcastsApp
import io.github.pahwaranger.podcasts.Settings
import io.github.pahwaranger.podcasts.data.Contents
import io.github.pahwaranger.podcasts.data.Episode
import io.github.pahwaranger.podcasts.data.EpisodeLimit
import io.github.pahwaranger.podcasts.data.EpisodeWithShow
import io.github.pahwaranger.podcasts.data.Older
import io.github.pahwaranger.podcasts.data.PodcastDao
import io.github.pahwaranger.podcasts.data.PodcastRepository
import io.github.pahwaranger.podcasts.data.Refreshed
import io.github.pahwaranger.podcasts.data.Show
import io.github.pahwaranger.podcasts.directory.Found
import io.github.pahwaranger.podcasts.directory.FoundEpisode
import io.github.pahwaranger.podcasts.directory.PodcastDirectory
import io.github.pahwaranger.podcasts.directory.Popular
import io.github.pahwaranger.podcasts.directory.RecentSearches
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Something that comes from the internet. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data object Failed : Load<Nothing>
    data class Done<T>(val value: T) : Load<T>
}

/** Explore and its search. */
class ExploreViewModel(private val directory: PodcastDirectory, private val recent: RecentSearches) : ViewModel() {
    val popular = MutableStateFlow<Load<Popular>?>(null)

    /** The next shows of the chart, while they load or if they couldn't. */
    val morePopular = MutableStateFlow<Load<Nothing>?>(null)
    private var loadingMore: Job? = null

    /** Whether the popular shows are being asked for again, because you pulled down. */
    val refreshing = MutableStateFlow(false)
    val refreshed = MutableStateFlow<Refreshed?>(null)
    private val _messages = Channel<Message>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()
    val query = TextFieldState()
    val recentSearches: StateFlow<List<String>> = recent.all
    private val attempts = MutableStateFlow(0)

    /** Null while there is nothing to search for. Waits for a pause in typing, to stay within the directory's limits. */
    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    val results: StateFlow<Load<Found>?> = combine(
        snapshotFlow { query.text.trim().toString() }.debounce { if (it.length < 2) 0 else TYPING_PAUSE_MS }.distinctUntilChanged(),
        attempts,
    ) { text, _ -> text }.flatMapLatest { text ->
        if (text.length < 2) flowOf<Load<Found>?>(null) else flow {
            emit(Load.Loading)
            emit(load { directory.search(text) })
        }
    }.stateIn(viewModelScope, SharingStarted.Lazily, null)

    /** Asks for the popular shows when Explore opens, unless it has them or is already asking. */
    fun loadPopular() {
        if (morePopular.value == Load.Failed) morePopular.value = null
        if (popular.value is Load.Loading || popular.value is Load.Done) return
        popular.value = Load.Loading
        viewModelScope.launch { popular.value = load { directory.popular() } }
    }

    /** Asks for the popular shows again. What is there stays until the answer comes, and also if none does. */
    fun refreshPopular() {
        if (refreshing.value || popular.value == Load.Loading) return
        refreshed.value = null
        refreshing.value = true
        viewModelScope.launch {
            val fresh = try {
                load { directory.popular() }.also { refreshed.value = Refreshed(failed = if (it is Load.Done) 0 else 1, new = 0) }
            } finally { refreshing.value = false }
            if (fresh is Load.Done) {
                // It would add to the old chart.
                loadingMore?.cancel()
                morePopular.value = null
                popular.value = fresh
            } else {
                _messages.send(Message.PopularFailed)
            }
        }
    }

    /** Looks up the next shows of the chart. After a failure it waits for a [retry], or for Explore to be opened again. */
    fun loadMorePopular(retry: Boolean = false) {
        val soFar = (popular.value as? Load.Done)?.value ?: return
        if (soFar.left.isEmpty() || morePopular.value == Load.Loading || (morePopular.value == Load.Failed && !retry)) return
        morePopular.value = Load.Loading
        loadingMore = viewModelScope.launch {
            val longer = load { directory.more(soFar) }
            if (longer is Load.Done) popular.value = longer
            morePopular.value = if (longer is Load.Done) null else Load.Failed
        }
    }

    fun searchAgain() = attempts.update { it + 1 }

    /** Remembers the search once it has proved useful. */
    fun keepSearch() = recent.add(query.text.toString())

    private suspend fun <T> load(ask: suspend () -> T): Load<T> =
        try { Load.Done(ask()) } catch (_: IOException) { Load.Failed }

    companion object {
        private const val TYPING_PAUSE_MS = 500L
        val Factory = viewModelFactory {
            initializer { (this[APPLICATION_KEY] as PodcastsApp).run { ExploreViewModel(directory, recentSearches) } }
        }
    }
}

data class ShowPage(val show: Show, val episodes: List<Episode>)

/** One show's page. A show the app has stored appears at once, and its feed is checked for anything newer. */
class ShowViewModel(
    private val feedUrl: String, private val dao: PodcastDao, private val repository: PodcastRepository,
) : ViewModel() {
    private val showId = MutableStateFlow<Long?>(null)
    private val failed = MutableStateFlow(false)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val stored = showId.flatMapLatest { id ->
        if (id == null) flowOf(null)
        else combine(dao.show(id).filterNotNull(), dao.catalogue(id)) { show, episodes -> ShowPage(show, episodes) }
    }

    val page: StateFlow<Load<ShowPage>> = combine(stored, failed) { page, failed ->
        if (page != null) Load.Done(page) else if (failed) Load.Failed else Load.Loading
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Load.Loading)

    /** The episodes that aren't stored, while they load or if they couldn't. */
    val older = MutableStateFlow<Load<Nothing>?>(null)

    init { load() }

    fun showOlder() {
        val show = (page.value as? Load.Done)?.value?.show ?: return
        if (older.value == Load.Loading) return
        older.value = Load.Loading
        viewModelScope.launch { older.value = if (repository.showOlder(show)) null else Load.Failed }
    }

    override fun onCleared() { showId.value?.let(repository::hideOlder) }

    fun load() {
        failed.value = false
        viewModelScope.launch {
            showId.value = repository.showFor(feedUrl)?.id
            val opened = repository.open(feedUrl)
            if (showId.value == null) showId.value = opened.showId
            failed.value = opened.showId == null
        }
    }

    companion object {
        fun factory(feedUrl: String) = viewModelFactory {
            initializer { (this[APPLICATION_KEY] as PodcastsApp).run { ShowViewModel(feedUrl, dao, repository) } }
        }
    }
}

/** What the database holds, and how much of it you want to keep. */
class DatabaseViewModel(
    private val episodes: EpisodeLimit, private val settings: Settings, private val repository: PodcastRepository, private val scope: CoroutineScope,
) : ViewModel() {
    val contents: StateFlow<Contents?> = episodes.contents
    val older: StateFlow<Older?> = episodes.older.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val limit: StateFlow<Int> = episodes.flow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), episodes.current)

    /** Turning it off changes nothing else: the limit stays as it was. */
    fun setAuto(on: Boolean) {
        if (!on) settings.episodeLimit.set(episodes.current)
        settings.autoEpisodeLimit.set(on)
        apply()
    }

    fun setLimit(limit: Int) {
        settings.episodeLimit.set(limit)
        apply()
    }

    /** What Auto would choose. */
    fun autoLimit(): Int = contents.value?.let { EpisodeLimit.find(it, settings.foundEpisodeLimit.value) } ?: settings.foundEpisodeLimit.value

    /** Carries on if you leave the page. */
    private fun apply() {
        scope.launch {
            episodes.apply()
            repository.fillUp()
        }
    }

    companion object {
        val Factory = viewModelFactory {
            initializer { (this[APPLICATION_KEY] as PodcastsApp).run { DatabaseViewModel(episodeLimit, settings, repository, scope) } }
        }
    }
}

/**
 * The [notes] are null if they aren't stored and the feed no longer has them. While the episode isn't stored yet, it is
 * shown as it was [found], and the [row] has no id.
 */
data class EpisodePage(val row: EpisodeWithShow, val author: String, val notes: Load<String?>, val found: FoundEpisode? = null)

/** One episode's page. It is either stored already, or [found] in the directory and stored with [store] while the page is open. */
class EpisodeViewModel(
    id: Long?, private val found: FoundEpisode?, private val store: suspend (FoundEpisode) -> Long?,
    private val saved: SavedStateHandle, private val dao: PodcastDao, private val repository: PodcastRepository,
) : ViewModel() {
    /** Kept for when Android closes the app in the background, because what was found is gone then. */
    private val storedId: StateFlow<Long?> = saved.getStateFlow(STORED_ID, id)

    /** What the page shows if the episode is stored without its notes, or loses them while it is open. */
    private val notes = MutableStateFlow<Load<String?>>(Load.Loading)

    /** Done with null means that the episode is no longer stored. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val page: StateFlow<Load<EpisodePage?>> = storedId.flatMapLatest { id -> if (id == null) notStored() else stored(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Load.Loading)

    private fun notStored(): Flow<Load<EpisodePage?>> =
        if (found == null) flowOf(Load.Done(null))
        else notes.map { Load.Done(EpisodePage(found.toRow(), found.showAuthor, it, found)) }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun stored(id: Long): Flow<Load<EpisodePage?>> = dao.episode(id).flatMapLatest { row ->
        if (row == null) flowOf(Load.Done(null))
        else combine(dao.show(row.episode.showId), notes) { show, loaded ->
            Load.Done(EpisodePage(row, show?.author.orEmpty(), if (row.episode.lacksNotes) loaded else Load.Done(row.episode.notes)))
        }
    }

    init { loadNotes() }

    fun loadNotes() {
        notes.value = Load.Loading
        viewModelScope.launch {
            if (storedId.value == null && found != null) saved[STORED_ID] = store(found)
            val id = storedId.value
            if (id == null) {
                notes.value = Load.Failed
                return@launch
            }
            val row = dao.episode(id).first() ?: return@launch
            notes.value = if (!row.episode.lacksNotes) Load.Done(row.episode.notes)
            else try { Load.Done(repository.loadNotes(row)) } catch (_: IOException) { Load.Failed }
        }
    }

    companion object {
        private const val STORED_ID = "stored-id"
        fun factory(id: Long?, found: FoundEpisode?, store: suspend (FoundEpisode) -> Long?) = viewModelFactory {
            initializer {
                val saved = createSavedStateHandle()
                (this[APPLICATION_KEY] as PodcastsApp).run { EpisodeViewModel(id, found, store, saved, dao, repository) }
            }
        }
    }
}
