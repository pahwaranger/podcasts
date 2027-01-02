package io.github.pahwaranger.podcasts.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.pahwaranger.podcasts.PodcastsApp
import io.github.pahwaranger.podcasts.Settings
import io.github.pahwaranger.podcasts.data.Download
import io.github.pahwaranger.podcasts.data.DownloadRow
import io.github.pahwaranger.podcasts.data.DownloadState
import io.github.pahwaranger.podcasts.data.EpisodeWithShow
import io.github.pahwaranger.podcasts.data.PodcastDao
import io.github.pahwaranger.podcasts.data.PodcastRepository
import io.github.pahwaranger.podcasts.data.PlayedState
import io.github.pahwaranger.podcasts.data.Queued
import io.github.pahwaranger.podcasts.data.Show
import io.github.pahwaranger.podcasts.data.Refreshed
import io.github.pahwaranger.podcasts.data.SubscribeResult
import io.github.pahwaranger.podcasts.data.feedKey
import io.github.pahwaranger.podcasts.directory.FoundEpisode
import io.github.pahwaranger.podcasts.download.Downloads
import io.github.pahwaranger.podcasts.feed.ListedShow
import io.github.pahwaranger.podcasts.feed.NotASubscriptionListException
import io.github.pahwaranger.podcasts.feed.SubscriptionList
import io.github.pahwaranger.podcasts.playback.Casting
import io.github.pahwaranger.podcasts.playback.Playback
import io.github.pahwaranger.podcasts.playback.ProgressRecorder
import io.github.pahwaranger.podcasts.playback.SleepTimer
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class HomeState(val shows: List<HomeShow>, val episodes: List<EpisodeWithShow>)

data class HomeShow(val show: Show, val hasNew: Boolean)

/** The episode in the mini player: the one loaded now, or else the last one you were listening to. */
data class NowPlaying(
    val row: EpisodeWithShow,
    val playing: Boolean,
    val positionMs: Long,
    val durationMs: Long?,
    val failed: Boolean,
    /** How much of the episode is on the phone, from 0 to 1: its download, or what has loaded while it streams. */
    val onPhone: Float = 0f,
) {
    val progress get() = part(positionMs, durationMs)
}

/** Where a place in an episode is, from 0 to 1. */
private fun part(ms: Long, lengthMs: Long?) = if (lengthMs == null || lengthMs <= 0) 0f else (ms.toFloat() / lengthMs).coerceIn(0f, 1f)

sealed interface RssDialog {
    data object Hidden : RssDialog
    data class Open(val busy: Boolean = false, val problem: SubscribeResult? = null) : RssDialog
}

sealed interface Message {
    data class Subscribed(val title: String) : Message
    data class AlreadySubscribed(val title: String) : Message
    data class RefreshFailed(val shows: List<String>) : Message
    data object PopularFailed : Message
    data class Unsubscribed(val showId: Long, val title: String) : Message
    data object SubscribeFailed : Message
    data object EpisodeUnavailable : Message
    data class Imported(val shows: Int) : Message
    data object NothingToImport : Message
    data object NotASubscriptionList : Message

    /** [downloading] if that also started a download. */
    data class AddedToQueue(val episodeId: Long, val downloading: Boolean = false, val wasInInbox: Boolean = false) : Message
    data class RemovedFromQueue(val episodes: List<Queued>) : Message
    data class RemovedDownloads(val downloads: List<Download>) : Message
    data object NothingToRemove : Message

    /** Holds how the episodes and the queue were [before]. */
    data class Marked(val played: Boolean, val before: List<PlayedState>, val queued: List<Queued>, val wholeShow: Boolean) : Message
    /** Holds the [episodes] that were in it. */
    data class InboxCleared(val episodes: List<Long>) : Message
    data class HistoryCleared(val before: Long) : Message
    data class Exported(val shows: Int) : Message
    data object ExportFailed : Message

    /** Playback has stopped on the phone at [positionMs], if there was any. */
    data class SpeakerLost(val name: String, val positionMs: Long?) : Message
    data class SpeakerUnreachable(val name: String) : Message
}

/** Which downloads to remove at once. */
enum class RemoveDownloads { ALL, OLD, PLAYED }

/** A subscription list that has been read and waits for a yes. */
data class ImportOffer(val fileName: String?, val shows: List<ListedShow>)

class PodcastsViewModel(
    private val dao: PodcastDao,
    private val repository: PodcastRepository,
    private val playback: Playback,
    private val downloads: Downloads,
    val settings: Settings,
    private val progress: ProgressRecorder,
    val sleepTimer: SleepTimer,
    /** Whether you have a watch with the app on it. */
    val hasWatch: StateFlow<Boolean>,
    val casting: Casting,
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    val shows: StateFlow<List<Show>?> = dao.shows().state(null)

    /** Null until the first read finishes, so the empty screen doesn't flash at launch. */
    val home: StateFlow<HomeState?> = combine(dao.shows(), dao.inbox(), dao.latestUnplayed().distinctUntilChanged()) { shows, inbox, latest ->
        homeState(shows, inbox, latest.associate { it.showId to it.publishedAt }, now())
    }.state(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val nowPlaying: StateFlow<NowPlaying?> = combine(
        playback.state,
        playback.state.map { it.episodeId }.distinctUntilChanged().flatMapLatest { id ->
            (if (id == null) dao.toResume() else dao.episode(id)).flatMapLatest { row ->
                if (row == null) flowOf(null to 0f) else downloadedPart(row.episode.id).map { row to it }
            }
        },
    ) { state, (row, downloaded) ->
        when {
            row == null -> null
            state.episodeId == row.episode.id -> {
                val length = state.durationMs ?: row.episode.durationMs
                NowPlaying(
                    row, state.playing, state.positionMs, length, state.failed,
                    onPhone = maxOf(downloaded, part(state.loadedMs, length)),
                )
            }
            else -> NowPlaying(row, false, row.episode.positionMs, row.episode.durationMs, false, downloaded)
        }
    }.state(null)

    /** How much of an episode's download is here, from 0 to 1. */
    private fun downloadedPart(episodeId: Long): Flow<Float> =
        combine(dao.download(episodeId), downloads.progress) { download, loading ->
            if (download?.state == DownloadState.DONE) 1f else loading[episodeId] ?: 0f
        }.distinctUntilChanged()

    val rssDialog = MutableStateFlow<RssDialog>(RssDialog.Hidden)
    val refreshing = MutableStateFlow(false)

    /** How the last refresh that you could see went. Null if it has nothing to say. */
    val refreshed = MutableStateFlow<Refreshed?>(null)

    /** The shows you subscribe to, as feed keys. */
    val subscribed: StateFlow<Set<String>> = repository.subscribed.state(emptySet())

    /** Feed keys of the shows being subscribed to right now. */
    val subscribing = MutableStateFlow<Set<String>>(emptySet())

    val importOffer = MutableStateFlow<ImportOffer?>(null)

    /** What plays next. Null until the first read finishes, like [downloaded]. */
    val queue: StateFlow<List<EpisodeWithShow>?> = dao.queue().state(null)

    val downloaded: StateFlow<List<DownloadRow>?> = dao.downloads().state(null)

    /** How many bytes each finished download takes up. */
    val downloadSizes: StateFlow<Map<Long, Long>> = dao.downloads()
        .map { rows -> rows.mapNotNull { (_, download) -> downloads.file(download.episodeId)?.let { download.episodeId to it.length() } }.toMap() }
        .flowOn(Dispatchers.IO).state(emptyMap())

    /** What you have played or started. */
    val heard: StateFlow<List<EpisodeWithShow>> = dao.heard().state(emptyList())

    /** What is in the player, and when you had last played it before that. */
    private val loaded = MutableStateFlow<Loaded?>(null)

    /** What you listened to, the latest first. Null until the first read finishes. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val history: StateFlow<List<EpisodeWithShow>?> = settings.historyClearedAt.flow.flatMapLatest { since ->
        combine(dao.history(since), loaded) { rows, loaded -> rows.holdingStill(loaded, since) }
    }.state(null)

    /** How far along each download that is loading is, from 0 to 1. */
    val downloadProgress: StateFlow<Map<Long, Float>> = downloads.progress

    /** The same for the downloads being measured. */
    val measuring: StateFlow<Map<Long, Float>> = downloads.measuring

    private val _messages = Channel<Message>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    private var refreshedAt = 0L

    init {
        viewModelScope.launch {
            playback.state.map { it.episodeId }.distinctUntilChanged().collectLatest { id ->
                loaded.value = id?.let { Loaded(it, dao.episode(it).first()?.episode?.lastPlayedAt) }
            }
        }
        viewModelScope.launch {
            casting.lost.collect { speaker ->
                val place = playback.state.value.takeIf { it.episodeId != null }?.positionMs
                _messages.send(if (speaker.connected) Message.SpeakerLost(speaker.name, place) else Message.SpeakerUnreachable(speaker.name))
            }
        }
    }

    /** Leaves the speaker and plays here instead. */
    fun playOnPhone(episodeId: Long) {
        viewModelScope.launch {
            casting.stop()
            casting.speaker.first { it == null }
            playback.play(episodeId)
        }
    }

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
            repository.catchUp(link)
        }
    }

    /** Subscribes to a show, or unsubscribes with a chance to undo. */
    fun toggleSubscription(feedUrl: String) {
        val key = feedKey(feedUrl)
        if (key in subscribing.value) return
        subscribing.update { it + key }
        viewModelScope.launch {
            try {
                val show = repository.showFor(feedUrl)
                if (show?.subscribed == true) {
                    repository.unsubscribe(show.id)
                    _messages.send(Message.Unsubscribed(show.id, show.title))
                } else when (val result = repository.subscribe(feedUrl)) {
                    is SubscribeResult.Subscribed -> _messages.send(Message.Subscribed(result.title))
                    is SubscribeResult.AlreadySubscribed -> _messages.send(Message.AlreadySubscribed(result.title))
                    else -> _messages.send(Message.SubscribeFailed)
                }
            } finally {
                subscribing.update { it - key }
            }
            // A show you once unsubscribed from has missed episodes since.
            repository.catchUp(feedUrl)
        }
    }

    /** Takes back what the message says, for messages that offer it. */
    fun undo(message: Message) {
        viewModelScope.launch {
            when (message) {
                is Message.Unsubscribed -> repository.resubscribe(message.showId)
                is Message.AddedToQueue -> {
                    dao.removeFromQueue(listOf(message.episodeId))
                    if (message.wasInInbox) dao.setInInbox(listOf(message.episodeId), true)
                    if (message.downloading) downloads.discard(downloads.remove(listOf(message.episodeId)))
                }
                is Message.RemovedFromQueue -> dao.restoreToQueue(message.episodes)
                is Message.RemovedDownloads -> downloads.restore(message.downloads)
                is Message.Marked -> {
                    message.before.forEach { progress.open(it.id) }
                    dao.setPlayedStates(message.before)
                    dao.restoreToQueue(message.queued)
                }
                is Message.InboxCleared -> dao.setInInbox(message.episodes, true)
                is Message.HistoryCleared -> settings.historyClearedAt.set(message.before)
                else -> Unit
            }
        }
    }

    /** The message went away without an undo. */
    fun dismissed(message: Message) {
        if (message is Message.RemovedDownloads) viewModelScope.launch { downloads.discard(message.downloads) }
    }

    fun toggleQueue(episodeId: Long) {
        viewModelScope.launch {
            val queued = dao.queueNow().filter { it.episodeId == episodeId }
            if (queued.isEmpty()) {
                val wasInInbox = dao.addToQueue(episodeId)
                val downloading = downloads.addQueued(listOf(episodeId)).isNotEmpty()
                _messages.send(Message.AddedToQueue(episodeId, downloading, wasInInbox))
            } else {
                dao.removeFromQueue(listOf(episodeId))
                _messages.send(Message.RemovedFromQueue(queued))
            }
        }
    }

    fun clearQueue() {
        viewModelScope.launch {
            val queued = dao.queueNow()
            if (queued.isEmpty()) return@launch
            dao.removeFromQueue(queued.map { it.episodeId })
            _messages.send(Message.RemovedFromQueue(queued))
        }
    }

    fun reorderQueue(episodeIds: List<Long>) {
        viewModelScope.launch { dao.reorderQueue(episodeIds) }
    }

    /** Downloads an episode, cancels it if it is on its way, or removes it with a chance to undo. */
    fun toggleDownload(episodeId: Long) {
        viewModelScope.launch {
            when (dao.downloadsOf(listOf(episodeId)).firstOrNull()?.state) {
                DownloadState.WAITING -> downloads.remove(listOf(episodeId))
                DownloadState.DONE -> _messages.send(Message.RemovedDownloads(downloads.remove(listOf(episodeId))))
                null, DownloadState.FAILED, DownloadState.NO_SPACE -> downloads.add(listOf(episodeId))
            }
        }
    }

    /** Removes one however far it got, with a chance to undo if it had finished. */
    fun removeDownload(episodeId: Long) {
        viewModelScope.launch {
            val removed = downloads.remove(listOf(episodeId))
            if (removed.isNotEmpty()) _messages.send(Message.RemovedDownloads(removed))
        }
    }

    fun removeDownloads(which: RemoveDownloads) {
        viewModelScope.launch {
            val ids = dao.downloads().first().filter { (row, _) ->
                when (which) {
                    RemoveDownloads.ALL -> true
                    RemoveDownloads.OLD -> now() - row.episode.publishedAt >= WEEK
                    RemoveDownloads.PLAYED -> row.episode.played
                }
            }.map { it.download.episodeId }
            val removed = downloads.remove(ids)
            if (ids.isEmpty()) _messages.send(Message.NothingToRemove)
            if (removed.isNotEmpty()) _messages.send(Message.RemovedDownloads(removed))
        }
    }

    fun episode(id: Long): Flow<EpisodeWithShow?> = dao.episode(id)

    fun show(id: Long): Flow<Show?> = dao.show(id)

    fun markPlayed(episodeId: Long, played: Boolean) {
        viewModelScope.launch { mark(listOfNotNull(dao.playedState(episodeId)), played, wholeShow = false) }
    }

    fun markAllPlayed(showId: Long) {
        viewModelScope.launch { mark(dao.unplayedOf(showId), played = true, wholeShow = true) }
    }

    /**
     * Either way the episodes start from the beginning next time. A played one also leaves the queue, and the player, which goes
     * on as if it had ended.
     */
    private suspend fun mark(stored: List<PlayedState>, played: Boolean, wholeShow: Boolean) {
        val loaded = playback.state.value
        val before = stored.map { if (it.id == loaded.episodeId) it.copy(positionMs = loaded.positionMs) else it }
        val ids = before.mapTo(mutableSetOf()) { it.id }
        var queued = emptyList<Queued>()
        if (played) {
            loaded.episodeId?.takeIf { it in ids }?.let(progress::close)
            queued = dao.queueNow().filter { it.episodeId in ids }
            dao.removeFromQueue(queued.map { it.episodeId })
        } else {
            ids.forEach(progress::open)
        }
        dao.setPlayedStates(before.map { PlayedState(it.id, 0, played, if (played) now() else null) })
        if (played) loaded.episodeId?.takeIf { it in ids }?.let(playback::unload)
        _messages.send(Message.Marked(played, before, queued, wholeShow))
    }

    /** Takes every episode off Home without marking it as played. They stay on their shows' pages. */
    fun clearInbox() {
        viewModelScope.launch {
            val cleared = dao.clearInbox()
            if (cleared.isNotEmpty()) _messages.send(Message.InboxCleared(cleared))
        }
    }

    fun removeFromInbox(episodeId: Long) {
        viewModelScope.launch {
            dao.setInInbox(listOf(episodeId), false)
            _messages.send(Message.InboxCleared(listOf(episodeId)))
        }
    }

    fun clearHistory() {
        val before = settings.historyClearedAt.value
        settings.historyClearedAt.set(now())
        viewModelScope.launch { _messages.send(Message.HistoryCleared(before)) }
    }

    fun setAutoDownload(showId: Long, on: Boolean) {
        viewModelScope.launch { dao.setAutoDownload(showId, on) }
    }

    fun setAutoQueue(showId: Long, on: Boolean) {
        viewModelScope.launch { dao.setAutoQueue(showId, on) }
    }

    /** Turning it on also downloads what is queued already. */
    fun setAutoDownloadQueue(on: Boolean) {
        settings.autoDownloadQueue.set(on)
        if (on) viewModelScope.launch { downloads.addQueued(dao.queueNow().sortedBy { it.position }.map { it.episodeId }) }
    }

    fun setWifiOnly(on: Boolean) {
        settings.wifiOnly.set(on)
        if (!on) viewModelScope.launch { downloads.allowMobileData() }
    }

    /** The episodes that were opened from the directory, by audio address, for as long as the app runs. */
    private val opened = mutableMapOf<String, FoundEpisode>()
    private val storing = mutableMapOf<String, Deferred<Long?>>()

    /** Keeps what the directory says about an episode, so that its page can show it at once. Returns what to ask [found] for. */
    fun open(found: FoundEpisode): String = found.audioUrl.also { opened[it] = found }

    fun found(key: String): FoundEpisode? = opened[key]

    /**
     * Stores an episode from the directory, if it isn't yet, and returns its id, or null if its feed can't be read. That
     * goes on if the page that asked is closed, and the page and its buttons can ask for the same one together.
     */
    suspend fun store(found: FoundEpisode): Long? = storing.getOrPut(found.audioUrl) {
        viewModelScope.async(start = CoroutineStart.LAZY) { repository.open(found) }.also { it.invokeOnCompletion { storing.remove(found.audioUrl) } }
    }.await()

    /** Stores an episode from the directory, if it isn't yet, and hands its id to [action]. */
    fun withEpisode(found: FoundEpisode, action: (Long) -> Unit) {
        viewModelScope.launch {
            val id = store(found)
            if (id == null) _messages.send(Message.EpisodeUnavailable) else action(id)
        }
    }

    /** Reads the chosen file and asks before importing. [open] runs in the background. */
    fun offerImport(fileName: () -> String?, open: () -> InputStream?) {
        viewModelScope.launch {
            val offer = withContext(Dispatchers.IO) {
                try {
                    open()?.use { ImportOffer(fileName(), SubscriptionList.parse(it)) }
                } catch (_: NotASubscriptionListException) {
                    null
                } catch (_: IOException) {
                    null
                } catch (_: SecurityException) {
                    null
                }
            }
            if (offer == null || offer.shows.isEmpty()) {
                _messages.send(Message.NotASubscriptionList)
                return@launch
            }
            val known = repository.subscribed.first()
            val new = offer.shows.filter { feedKey(it.feedUrl) !in known }
            if (new.isEmpty()) _messages.send(Message.NothingToImport) else importOffer.value = offer.copy(shows = new)
        }
    }

    /** Writes the subscriptions to the file that [open] opens in the background. */
    fun export(open: () -> OutputStream?) {
        viewModelScope.launch {
            val listed = dao.shows().first().map { ListedShow(it.feedUrl, it.title) }
            val saved = withContext(Dispatchers.IO) {
                try {
                    open()?.use { it.write(SubscriptionList.write(listed).toByteArray()) } != null
                } catch (_: IOException) {
                    false
                } catch (_: SecurityException) {
                    false
                }
            }
            _messages.send(if (saved) Message.Exported(listed.size) else Message.ExportFailed)
        }
    }

    fun declineImport() { importOffer.value = null }

    fun acceptImport() {
        val offer = importOffer.value ?: return
        importOffer.value = null
        viewModelScope.launch {
            // The shows are saved first. If loading is cut short, the next refresh picks up the rest.
            val added = repository.import(offer.shows)
            _messages.send(Message.Imported(added.size))
            refreshed.value = null
            refreshing.value = true
            // The shows are what is new here, and a message says so already.
            val failed = try {
                repository.refresh(added, starting = true).also { if (it.failed > 0) refreshed.value = it }.failedShows
            } finally { refreshing.value = false }
            if (failed.isNotEmpty()) _messages.send(Message.RefreshFailed(failed))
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
        // A quiet one can still be going when you pull down, and leaves the spinner to that one.
        if (!quiet) {
            refreshed.value = null
            refreshing.value = true
        }
        refreshedAt = now()
        viewModelScope.launch {
            val failed = try {
                repository.refreshAll().also { if (!quiet) refreshed.value = it }.failedShows
            } finally { if (!quiet) refreshing.value = false }
            if (failed.isNotEmpty() && !quiet) _messages.send(Message.RefreshFailed(failed))
        }
    }

    fun togglePlay(episodeId: Long) {
        val state = playback.state.value
        if (state.episodeId == episodeId && state.playing) playback.pause() else playback.play(episodeId)
    }

    /** Plays an episode from a place in it, whatever was playing. */
    fun playFrom(episodeId: Long, positionMs: Long) = playback.play(episodeId, positionMs)

    fun skipBack() = skip(-settings.skipBackSeconds.value)

    fun skipForward() = skip(settings.skipForwardSeconds.value)

    private fun skip(seconds: Int) {
        val current = nowPlaying.value ?: return
        seekTo(current.positionMs + seconds * 1_000L)
    }

    fun seekTo(positionMs: Long) {
        val current = nowPlaying.value ?: return
        val target = positionMs.coerceIn(0, current.durationMs ?: Long.MAX_VALUE)
        playback.seekTo(current.row.episode.id, target)
    }

    private fun <T> Flow<T>.state(initial: T) =
        stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as PodcastsApp
                PodcastsViewModel(
                    app.dao, app.repository, app.playback, app.downloads, app.settings, app.progress, app.sleepTimer,
                    app.watch.hasWatch, app.casting,
                )
            }
        }
    }
}

/** An episode in the player, and when you [last] played it before. Null if you never had. */
data class Loaded(val id: Long, val last: Long?)

/** Keeps the episode in the player where it was in the history, or out of it, until you leave it. Nothing moves when you press play. */
fun List<EpisodeWithShow>.holdingStill(loaded: Loaded?, since: Long): List<EpisodeWithShow> {
    if (loaded == null || none { it.episode.id == loaded.id }) return this
    return mapNotNull { row ->
        if (row.episode.id != loaded.id) row
        else loaded.last?.takeIf { it > since }?.let { row.copy(episode = row.episode.copy(lastPlayedAt = it)) }
    }.sortedByDescending { it.episode.lastPlayedAt }
}

/**
 * Shows with the [latest] unplayed episodes come first, whether or not those are still in the [inbox]. A dot marks an
 * episode in the inbox from the last week that you haven't started.
 */
fun homeState(shows: List<Show>, inbox: List<EpisodeWithShow>, latest: Map<Long, Long>, now: Long): HomeState {
    val byShow = inbox.groupBy { it.episode.showId }
    val sorted = shows.sortedByDescending { latest[it.id] ?: 0L }
    return HomeState(
        shows = sorted.map { show ->
            HomeShow(show, byShow[show.id].orEmpty().any {
                it.episode.lastPlayedAt == null && now - it.episode.publishedAt < WEEK
            })
        },
        episodes = inbox,
    )
}
