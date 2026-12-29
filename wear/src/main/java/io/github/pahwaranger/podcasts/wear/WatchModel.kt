package io.github.pahwaranger.podcasts.wear

import io.github.pahwaranger.podcasts.playback.AdJumps
import io.github.pahwaranger.podcasts.playback.Loudness
import io.github.pahwaranger.podcasts.playback.Playback
import io.github.pahwaranger.podcasts.playback.Sleep
import io.github.pahwaranger.podcasts.playback.SleepTimer
import io.github.pahwaranger.podcasts.playback.at
import io.github.pahwaranger.podcasts.watch.Ask
import io.github.pahwaranger.podcasts.watch.Library
import io.github.pahwaranger.podcasts.watch.Now
import io.github.pahwaranger.podcasts.watch.Paths
import io.github.pahwaranger.podcasts.watch.Peer
import io.github.pahwaranger.podcasts.watch.Place
import io.github.pahwaranger.podcasts.watch.Report
import io.github.pahwaranger.podcasts.watch.WatchEpisode
import io.github.pahwaranger.podcasts.watch.Wire
import io.github.pahwaranger.podcasts.watch.read
import io.github.pahwaranger.podcasts.watch.toBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What went wrong with something you asked for. */
enum class Problem { NO_ANSWER, NOT_SAVED }

/**
 * What the watch shows and does. It controls the phone while the phone is near, and plays by itself when the phone isn't, or
 * when you choose it to. Must be used on the main thread.
 */
class WatchModel(
    private val wire: Wire,
    private val store: WatchStore,
    private val keeper: Keeper,
    /** The player on the watch. */
    private val local: Playback,
    private val jumps: AdJumps,
    private val sleepTimer: SleepTimer,
    private val headphones: StateFlow<Boolean>,
    private val loudness: Loudness,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val fromPhone: StateFlow<Library?> = wire.item(Paths.LIBRARY).map { it?.read<Library>() }.state(null)

    /** Your queue and shows as the phone last told them, with what you did here since. Null until the phone has told. */
    val library: StateFlow<Library?> = combine(fromPhone, store.report.flow) { told, done ->
        if (told == null || done.phone != told.phone) told else told.with(done)
    }.state(null)

    /** Null until that is known. */
    val peer: StateFlow<Peer?> = wire.peer.state(null)

    /** Whether you chose the watch to play while the phone is near. */
    private val chosen = MutableStateFlow(false)

    /** Whether the watch plays, and not the phone. */
    val here: StateFlow<Boolean> = combine(peer, chosen) { peer, chosen -> chosen || peer.isAway() }.state(false)

    /** Shows at once what was asked of the phone, until the phone says how it is. */
    private val guess = MutableStateFlow<Now?>(null)
    private var forgetting: Job? = null
    private val phoneSays: StateFlow<Now?> = wire.item(Paths.NOW).map { it?.read<Now>() }.state(null)
    private val onPhone: StateFlow<Now?> = combine(phoneSays, guess) { said, guess -> guess ?: said }.state(null)

    private val volume = MutableStateFlow(loudness.level)
    private val onWatch: StateFlow<Now?> = combine(
        combine(local.state, sleepTimer.state, volume, peer) { player, sleep, volume, _ -> Triple(player, sleep, volume) }, library, onPhone, store.saved.flow, store.report.flow,
    ) { (player, sleep, volume), library, onPhone, saved, _ ->
        val episode = player.episodeId?.let(::episode) ?: resumable(library, onPhone, saved)
        episode?.let {
            val loaded = player.episodeId == it.id
            Now(
                episode = it,
                playing = loaded && player.playing,
                positionMs = if (loaded) player.positionMs else placeOf(it.id),
                asOf = clock(),
                durationMs = (if (loaded) player.durationMs else null) ?: it.durationMs,
                failed = loaded && player.failed,
                ads = if (loaded && player.openedAt == null) emptyList() else saved.firstOrNull { s -> s.episode.id == it.id }?.ads.orEmpty(),
                speed = library?.speed ?: 1f,
                trimSilence = library?.trimSilence ?: false,
                sleepAt = (sleep as? Sleep.After)?.let { s -> clock() + s.at - sleepTimer.clock() },
                sleepAtEnd = sleep == Sleep.EndOfEpisode,
                volume = volume,
                maxVolume = loudness.max,
            )
        }
    }.state(null)

    /** What is in the player that you control. */
    val now: StateFlow<Now?> = combine(here, onPhone, onWatch) { here, phone, watch -> if (here) watch else phone }.state(null)

    /** The episodes that can play without the phone. */
    val saved: StateFlow<List<Saved>> = store.saved.flow

    /** The episode that the watch would go on with. */
    val lastHere: Flow<Long?> = onWatch.map { it?.episode?.id }

    private val _problems = Channel<Problem>(Channel.CONFLATED)
    val problems: Flow<Problem> = _problems.receiveAsFlow()

    /** An episode that plays here as soon as there are headphones. */
    val waiting = MutableStateFlow<Long?>(null)

    /** Whether the app is on the screen. */
    private val watched = MutableStateFlow(false)

    /** Episodes of shows that you looked at, which are nowhere else. */
    private val seen = mutableMapOf<Long, WatchEpisode>()

    init {
        scope.launch {
            fromPhone.collect { told ->
                val done = store.report.value
                when {
                    told == null -> {}
                    done.phone != told.phone -> store.report.set(Report(told.phone, 0))
                    // The phone knows all of it now.
                    told.seen >= done.at && done.at > 0 -> store.report.set(Report(told.phone, 0))
                }
            }
        }
        scope.launch {
            var before: Peer? = null
            peer.collect {
                // Back home. The phone takes over again, unless something plays here.
                if (it == Peer.NEAR && before.isAway()) chosen.value = local.state.value.playing
                if (it != null) before = it
            }
        }
        scope.launch {
            phoneSays.collect {
                guess.value = null
                forgetting?.cancel()
            }
        }
        // What to save changes with the queue, and with what plays.
        scope.launch {
            combine(library, onPhone, local.state.map { it.episodeId }) { library, onPhone, loaded ->
                library?.let { wanted(it, onPhone, loaded) }
            }.collect { if (it != null) keeper.want(it.first, it.second) }
        }
        scope.launch {
            // Android doesn't let the app start playing until its own screen is back in front of the Bluetooth settings.
            combine(headphones, watched, waiting, ::Triple).collect { (connected, watched, id) ->
                if (connected && watched && id != null) {
                    waiting.value = null
                    playHere(id)
                }
            }
        }
    }

    private fun Peer?.isAway() = this == Peer.AWAY || this == Peer.NONE

    private fun Library.with(done: Report): Library {
        val places = done.places.associateBy { it.id }
        fun List<WatchEpisode>.moved() = filter { places[it.id]?.finished != true }.map { episode ->
            places[episode.id]?.let { episode.copy(positionMs = it.positionMs, durationMs = it.durationMs ?: episode.durationMs) } ?: episode
        }
        return copy(
            queue = queue.moved(), latest = latest.moved(), speed = done.speed ?: speed, trimSilence = done.trimSilence ?: trimSilence,
        )
    }

    /** The episodes to have on the watch, in order, and those to leave alone if they are there. */
    private fun wanted(library: Library, onPhone: Now?, loaded: Long?): Pair<List<WatchEpisode>, Set<Long>> {
        val playing = onPhone?.episode?.takeIf { library.keep > 0 && !finished(it.id) }
        val next = library.queue.filter { it.id != playing?.id }.take(library.keep)
        val current = setOfNotNull(loaded, store.report.value.places.filter { !it.finished }.maxByOrNull { it.at }?.id)
        return listOfNotNull(playing) + next to (if (library.keep > 0) current else setOfNotNull(loaded))
    }

    /** What to offer when nothing is loaded here: what you last played, on either device, or the start of the queue. */
    private fun resumable(library: Library?, onPhone: Now?, saved: List<Saved>): WatchEpisode? {
        val last = store.report.value.places.filter { !it.finished }.maxByOrNull { it.at }
        val here = last?.let { episode(it.id) }
        val there = onPhone?.takeIf { !finished(it.episode.id) }
        val latest = if (here != null && (there == null || last.at >= there.asOf)) here else there?.episode ?: here
        val playable = saved.mapTo(mutableSetOf()) { it.episode.id }
        return listOfNotNull(latest).plus(library?.queue.orEmpty()).firstOrNull { peer.value == Peer.NEAR || it.id in playable }
    }

    private fun finished(id: Long) = store.report.value.places.any { it.id == id && it.finished }

    fun episode(id: Long): WatchEpisode? {
        val library = fromPhone.value
        return onPhone.value?.episode?.takeIf { it.id == id }
            ?: library?.queue?.firstOrNull { it.id == id }
            ?: store.saved.value.firstOrNull { it.episode.id == id }?.episode
            ?: library?.latest?.firstOrNull { it.id == id }
            ?: seen[id]
    }

    /** Where you are in an episode, on whichever device got further last. */
    fun placeOf(id: Long): Long {
        store.report.value.places.firstOrNull { it.id == id }?.let { return if (it.finished) 0 else it.positionMs }
        return onPhone.value?.takeIf { it.episode.id == id }?.positionAt(clock()) ?: episode(id)?.positionMs ?: 0
    }

    /** Whether an episode can play on the watch: from its saved copy, or through the phone's connection. */
    fun playable(id: Long) = keeper.file(id) != null || (peer.value == Peer.NEAR && episode(id)?.audioUrl != null)

    fun play(id: Long) {
        if (here.value) return playHere(id)
        val place = store.report.value.places.firstOrNull { it.id == id && !it.finished }
        val current = onPhone.value
        if (current?.episode?.id == id) expect(current.copy(playing = true))
        else episode(id)?.let { expect(Now(it, playing = true, positionMs = placeOf(id), durationMs = it.durationMs, speed = current?.speed ?: 1f)) }
        ask(Ask.Play(id, place))
    }

    private fun playHere(id: Long) {
        if (!playable(id)) return report(Problem.NOT_SAVED)
        if (!headphones.value) {
            waiting.value = id
            return
        }
        val there = onPhone.value
        val place = placeOf(id)
        if (peer.value == Peer.NEAR && there?.playing == true) ask(Ask.Pause)
        chosen.value = true
        if (local.state.value.episodeId != id) record(id, place, null)
        local.play(id)
    }

    fun pause() {
        if (here.value) return local.pause()
        onPhone.value?.let { expect(it.copy(playing = false)) }
        ask(Ask.Pause)
    }

    fun toggle() {
        val current = now.value ?: return
        if (current.playing) pause() else play(current.episode.id)
    }

    fun skip(seconds: Int) {
        val current = now.value ?: return
        val target = (current.positionAt(clock()) + seconds * 1_000L).coerceIn(0, current.durationMs ?: Long.MAX_VALUE)
        if (here.value) {
            jumps.dismiss()
            local.seekTo(current.episode.id, target)
        } else {
            expect(current.copy(positionMs = target, asOf = clock()), moved = true)
            ask(Ask.Seek(current.episode.id, target))
        }
    }

    fun skipAds() {
        val current = now.value ?: return
        val position = current.positionAt(clock())
        val ads = current.ads.at(position) ?: return
        if (here.value) {
            local.seekTo(current.episode.id, jumps.skip(current.episode.id, position, ads, current.durationMs))
        } else {
            expect(current.copy(positionMs = ads.endMs, asOf = clock()), moved = true)
            ask(Ask.SkipAds)
        }
    }

    fun setSpeed(speed: Float) {
        if (here.value) return change { it.copy(speed = speed) }
        onPhone.value?.let { expect(it.copy(speed = speed)) }
        ask(Ask.Speed(speed))
    }

    fun setTrimSilence(on: Boolean) {
        if (here.value) return change { it.copy(trimSilence = on) }
        onPhone.value?.let { expect(it.copy(trimSilence = on)) }
        ask(Ask.TrimSilence(on))
    }

    /** Stops after this many minutes, or never if it is 0. */
    fun sleepAfter(minutes: Int) {
        if (here.value) return if (minutes > 0) sleepTimer.start(minutes) else sleepTimer.cancel()
        onPhone.value?.let { expect(it.copy(sleepAt = if (minutes > 0) clock() + minutes * 60_000L else null, sleepAtEnd = false)) }
        ask(Ask.Sleep(minutes))
    }

    fun sleepAtEnd() {
        if (here.value) return sleepTimer.startUntilEndOfEpisode()
        onPhone.value?.let { expect(it.copy(sleepAt = null, sleepAtEnd = true)) }
        ask(Ask.SleepAtEnd)
    }

    fun setVolume(level: Int) {
        val current = now.value ?: return
        val new = level.coerceIn(0, current.maxVolume)
        if (new == current.volume) return
        if (here.value) {
            loudness.level = new
            volume.value = loudness.level
        } else {
            expect(current.copy(volume = new))
            ask(Ask.Volume(new))
        }
    }

    fun setQueued(id: Long, queued: Boolean) = ask(Ask.Queue(id, queued))

    /** Moves what plays to the other device, and carries on there. */
    fun moveTo(watch: Boolean) {
        if (watch == here.value) return
        val current = now.value
        if (watch) {
            // It starts at once, or when there are headphones. Until then the phone carries on.
            if (current != null) playHere(current.episode.id) else chosen.value = true
        } else {
            val playing = current?.playing == true
            if (current != null) record(current.episode.id, current.positionAt(clock()), null)
            local.pause()
            tell()
            chosen.value = false
            if (playing) play(current.episode.id)
        }
    }

    /** The unplayed episodes of a show, or null if the phone doesn't answer. */
    suspend fun episodesOf(showId: Long): List<WatchEpisode>? =
        wire.ask((Ask.Episodes(showId) as Ask).toBytes())?.read<List<WatchEpisode>>()?.also { list -> list.forEach { seen[it.id] = it } }

    fun picture(showId: Long): Flow<ByteArray?> = wire.item(Paths.art(showId))

    /** Has the phone keep its times exact for as long as this runs. Run it while someone looks. */
    suspend fun look() {
        watched.value = true
        try {
            while (true) {
                volume.value = loudness.level
                if (peer.value == Peer.NEAR && !here.value) wire.ask((Ask.Look as Ask).toBytes())
                delay(20_000)
            }
        } finally {
            watched.value = false
        }
    }

    // For the player on the watch.

    /** Remembers where you are. The phone hears of it only now and then while it changes. */
    fun record(id: Long, positionMs: Long, durationMs: Long?) =
        note(Place(id, positionMs.coerceAtLeast(0), clock(), durationMs ?: store.report.value.places.firstOrNull { it.id == id }?.durationMs))

    fun finish(id: Long) {
        note(Place(id, 0, clock(), finished = true))
        tell()
    }

    /** What plays when an episode is over, or null to stop there. */
    fun nextAfter(id: Long): Long? =
        library.value?.takeIf { it.playNext }?.queue?.firstOrNull { it.id != id && playable(it.id) }?.id

    /** Leaves what you did here for the phone. */
    fun tell() {
        val report = store.report.value
        if (report.at > 0) scope.launch { wire.put(Paths.REPORT, report.toBytes()) }
    }

    private fun note(place: Place) = store.report.run {
        set(value.copy(at = after(place.at), places = value.places.filter { it.id != place.id } + place))
    }

    private fun change(edit: (Report) -> Report) {
        store.report.set(edit(store.report.value).copy(at = after(clock())))
        tell()
    }

    /** Every report must be later than the one before, or the phone would think that it knows it. */
    private fun after(time: Long) = maxOf(time, store.report.value.at + 1, (fromPhone.value?.seen ?: 0) + 1)

    /** With [moved], the times in it are right already. */
    private fun expect(now: Now, moved: Boolean = false) {
        guess.value = if (moved) now else now.copy(positionMs = onPhone.value?.takeIf { it.episode.id == now.episode.id }?.positionAt(clock()) ?: now.positionMs, asOf = clock())
        forgetting?.cancel()
        forgetting = scope.launch {
            delay(6_000)
            guess.value = null
        }
    }

    private fun ask(ask: Ask) {
        scope.launch {
            if (wire.ask(ask.toBytes()) != null) return@launch
            guess.value = null
            report(Problem.NO_ANSWER)
        }
    }

    private fun report(problem: Problem) { _problems.trySend(problem) }

    private fun <T> Flow<T>.state(initial: T) = stateIn(scope, SharingStarted.Eagerly, initial)
}
