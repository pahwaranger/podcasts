package io.github.pahwaranger.podcasts.watch

import io.github.pahwaranger.podcasts.Settings
import io.github.pahwaranger.podcasts.data.EpisodeWithShow
import io.github.pahwaranger.podcasts.data.PodcastDao
import io.github.pahwaranger.podcasts.download.Downloads
import io.github.pahwaranger.podcasts.playback.AdSkipper
import io.github.pahwaranger.podcasts.playback.Loudness
import io.github.pahwaranger.podcasts.playback.Playback
import io.github.pahwaranger.podcasts.playback.ProgressRecorder
import io.github.pahwaranger.podcasts.playback.Sleep
import io.github.pahwaranger.podcasts.playback.SleepTimer
import io.github.pahwaranger.podcasts.playback.at
import io.github.pahwaranger.podcasts.ui.WEEK
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Keeps the watch up to date, and does what it asks. Does nothing until there is a watch with the app on it. */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class WatchLink(
    private val wire: Wire,
    private val dao: PodcastDao,
    private val settings: Settings,
    playback: () -> Playback,
    private val progress: ProgressRecorder,
    private val downloads: Downloads,
    private val adSkipper: AdSkipper,
    sleepTimer: () -> SleepTimer,
    private val loudness: Loudness,
    /** A show's picture as a small JPEG, or null if there is none. */
    private val picture: suspend (showId: Long) -> ByteArray?,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Whether you have a watch with the app on it, near or not. */
    val hasWatch: StateFlow<Boolean> = wire.peer.map { it != Peer.NONE }.stateIn(scope, SharingStarted.Eagerly, false)

    /** The player starts with this, so it waits until there is a watch. */
    private val playback by lazy(playback)
    private val sleepTimer by lazy(sleepTimer)

    private val looks = MutableStateFlow(0L)
    private var sent: Now? = null
    private var lastLibrary: Library? = null

    /** The pictures that the watch has, by the address that they came from. */
    private val pictures = mutableMapOf<Long, String>()

    fun start() {
        scope.launch {
            hasWatch.collectLatest { has ->
                if (has) coroutineScope {
                    launch { wire.item(Paths.REPORT).filterNotNull().collect { bytes -> bytes.read<Report>()?.let { take(it) } } }
                    launch { sendLibrary() }
                    launch { sendNow() }
                }
            }
        }
    }

    private suspend fun sendLibrary() {
        // The database says so every time a place is saved. What it says is read afterwards, all at once.
        merge(
            dao.queue(), dao.newEpisodes(), dao.shows(), playback.state.map { if (it.playing) it.episodeId else null }.distinctUntilChanged(),
            settings.keepOnWatch.flow, settings.watchEpisodes.flow, settings.playNext.flow, settings.skipBackSeconds.flow,
            settings.skipForwardSeconds.flow, settings.ads.flow, settings.speed.flow, settings.trimSilence.flow, settings.watchSeen.flow,
        ).map { }.debounce(300).collect {
            val library = library()
            if (library != lastLibrary) wire.put(Paths.LIBRARY, library.toBytes())
            lastLibrary = library
            for (id in (library.queue + library.latest).map { it.showId } + library.shows.map { it.id }) sendPicture(id)
        }
    }

    private suspend fun library(): Library {
        // Read first, because the places must be at least as new as this says.
        val seen = settings.watchSeen.value
        val playing = playback.state.value.takeIf { it.playing }?.episodeId
        val keep = if (settings.keepOnWatch.value) settings.watchEpisodes.value else 0
        val fresh = dao.newEpisodes().first()
        val new = fresh.filter { it.episode.lastPlayedAt == null && clock() - it.episode.publishedAt < WEEK }.groupingBy { it.episode.showId }.eachCount()
        // The place of the one that plays changes all the time, and is in Now.
        fun EpisodeWithShow.settled(audio: Boolean) = told(audio).let { if (it.id == playing) it.copy(positionMs = 0) else it }
        return Library(
            phone = settings.phoneId,
            // One more than it keeps, because the first may be the one that plays.
            queue = dao.queue().first().take(MOST_LISTED).mapIndexed { i, row -> row.settled(audio = i <= keep) },
            latest = fresh.take(MOST_LISTED).map { it.settled(audio = false) },
            thisWeek = new.values.sum(),
            shows = dao.shows().first().map { WatchShow(it.id, it.title, new[it.id] ?: 0) },
            keep = keep,
            playNext = settings.playNext.value,
            skipBackSeconds = settings.skipBackSeconds.value,
            skipForwardSeconds = settings.skipForwardSeconds.value,
            ads = settings.ads.value,
            speed = settings.speed.value,
            trimSilence = settings.trimSilence.value,
            seen = seen,
        )
    }

    private suspend fun sendPicture(showId: Long) {
        val url = dao.show(showId).first()?.imageUrl ?: return
        if (pictures[showId] == url) return
        wire.put(Paths.art(showId), picture(showId) ?: return)
        pictures[showId] = url
    }

    private suspend fun sendNow() {
        val loaded = playback.state.map { it.episodeId to it.openedAt }.distinctUntilChanged().flatMapLatest { (id, openedAt) ->
            (if (id == null) dao.lastPlayed() else dao.episode(id)).flatMapLatest { row ->
                if (row == null) flowOf(null)
                else adSkipper.breaks(row.episode.id, if (id == null) Long.MAX_VALUE else openedAt).map { row to it }
            }
        }
        // Nothing tells an app that the volume changed, so it looks for as long as someone does.
        val volume: Flow<Int> = looks.flatMapLatest {
            flow {
                repeat((LOOK_MS / 1_000).toInt()) {
                    emit(loudness.level)
                    delay(1_000)
                }
            }
        }.distinctUntilChanged()
        val choices = combine(settings.speed.flow, settings.trimSilence.flow, sleepTimer.state, ::Triple)
        combine(playback.state, loaded, choices, volume) { state, loaded, (speed, trim, sleep), volume ->
            val (row, ads) = loaded ?: return@combine null
            val here = state.episodeId == row.episode.id
            Now(
                episode = row.told(audio = true).copy(positionMs = 0),
                playing = here && state.playing,
                positionMs = if (here) state.positionMs else row.episode.positionMs,
                asOf = clock(),
                durationMs = (if (here) state.durationMs else null) ?: row.episode.durationMs,
                failed = here && state.failed,
                ads = ads,
                speed = speed,
                trimSilence = trim,
                sleepAt = (sleep as? Sleep.After)?.let { clock() + it.at - sleepTimer.clock() },
                sleepAtEnd = sleep == Sleep.EndOfEpisode,
                volume = volume,
                maxVolume = loudness.max,
            )
        }.collect { now ->
            if (now != null && !worthSending(now)) return@collect
            sent = now
            wire.put(Paths.NOW, now?.toBytes() ?: ByteArray(0))
        }
    }

    /** The watch counts along by itself. It only needs to hear when it would be wrong. */
    private fun worthSending(new: Now): Boolean {
        val old = sent ?: return true
        val drift = abs(old.positionAt(new.asOf) - new.positionMs)
        val sleepMoved = abs((old.sleepAt ?: 0) - (new.sleepAt ?: 0)) > 2_000
        val looking = new.asOf - looks.value < LOOK_MS
        return sleepMoved || drift > (if (looking) 1_500 else 30_000) ||
            old.copy(positionMs = 0, asOf = 0, sleepAt = null) != new.copy(positionMs = 0, asOf = 0, sleepAt = null)
    }

    /** Catches up with what you did on the watch, unless this phone has newer places. */
    private suspend fun take(report: Report) {
        if (report.phone != settings.phoneId || report.at <= settings.watchSeen.value) return
        report.places.forEach { take(it) }
        report.speed?.let(settings.speed::set)
        report.trimSilence?.let(settings.trimSilence::set)
        settings.watchSeen.set(report.at)
    }

    private suspend fun take(place: Place) {
        val episode = dao.episode(place.id).first()?.episode ?: return
        if (place.at <= maxOf(episode.lastPlayedAt ?: 0, episode.playedAt ?: 0)) return
        val state = playback.state.value
        val loaded = state.episodeId == place.id
        if (loaded && state.playing) return
        if (place.finished) {
            if (loaded) {
                progress.close(place.id)
                playback.unload(place.id)
            }
            dao.finishEpisode(place.id, place.at)
        } else {
            place.durationMs?.let { dao.saveDuration(place.id, it) }
            dao.saveProgress(place.id, place.positionMs, place.at)
            if (loaded) playback.seekTo(place.id, place.positionMs)
        }
    }

    /** Does what the watch asks, and returns the answer. */
    suspend fun answer(ask: Ask): ByteArray {
        when (ask) {
            Ask.Look -> looks.value = clock()
            is Ask.Play -> {
                ask.from?.let { take(it) }
                playback.play(ask.id)
                // Android lets the app start playing for as long as the watch waits for its answer.
                withTimeoutOrNull(5_000) { playback.state.first { it.playing && it.episodeId == ask.id } }
            }
            Ask.Pause -> playback.pause()
            is Ask.Seek -> {
                adSkipper.dismiss()
                playback.seekTo(ask.id, ask.positionMs)
            }
            Ask.SkipAds -> skipAds()
            is Ask.Speed -> settings.speed.set(ask.speed)
            is Ask.TrimSilence -> settings.trimSilence.set(ask.on)
            is Ask.Sleep -> if (ask.minutes > 0) sleepTimer.start(ask.minutes) else sleepTimer.cancel()
            Ask.SleepAtEnd -> sleepTimer.startUntilEndOfEpisode()
            is Ask.Volume -> loudness.level = ask.level.coerceIn(0, loudness.max)
            is Ask.Queue -> if (ask.queued) {
                dao.addToQueue(ask.id)
                downloads.addQueued(listOf(ask.id))
            } else {
                dao.removeFromQueue(listOf(ask.id))
            }
            is Ask.Episodes -> return episodes(ask.showId).toBytes()
        }
        return ByteArray(0)
    }

    private fun skipAds() {
        val now = sent ?: return
        val state = playback.state.value
        if (state.episodeId != now.episode.id) return
        val ads = now.ads.at(state.positionMs) ?: return
        playback.seekTo(now.episode.id, adSkipper.skip(now.episode.id, state.positionMs, ads, state.durationMs))
    }

    private suspend fun episodes(showId: Long): List<WatchEpisode> {
        val show = dao.show(showId).first() ?: return emptyList()
        return dao.catalogue(showId).first().filter { !it.played }.take(MOST_LISTED)
            .map { EpisodeWithShow(it, show.title, show.imageUrl, show.feedUrl).told(audio = false) }
    }

    private fun EpisodeWithShow.told(audio: Boolean) = WatchEpisode(
        episode.id, episode.showId, episode.title, showTitle, episode.publishedAt, episode.durationMs, episode.positionMs,
        if (audio) episode.audioUrl else null, episode.feedBytes,
    )

    private companion object {
        /** How long one look lasts. The watch looks again before that. */
        const val LOOK_MS = 30_000L
        const val MOST_LISTED = 30
    }
}
