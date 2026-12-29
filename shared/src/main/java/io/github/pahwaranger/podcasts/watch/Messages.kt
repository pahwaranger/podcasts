package io.github.pahwaranger.podcasts.watch

import io.github.pahwaranger.podcasts.data.AdBreak
import io.github.pahwaranger.podcasts.data.AdChoice
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * What the phone and the watch tell each other. The phone keeps [Library] and [Now] up to date on the watch, and the watch
 * keeps [Report] up to date on the phone. Each of them reaches the other side later if the two are apart. An [Ask] is for
 * right now, and only works while they are connected.
 */

@Serializable
data class WatchEpisode(
    val id: Long,
    val showId: Long,
    val title: String,
    val show: String,
    val publishedAt: Long,
    val durationMs: Long? = null,
    val positionMs: Long = 0,
    /** Only for episodes that the watch may play itself. */
    val audioUrl: String? = null,
    val feedBytes: Long? = null,
)

@Serializable
data class WatchShow(val id: Long, val title: String, val newEpisodes: Int = 0)

@Serializable
data class Library(
    /** Which phone this is, because another one numbers its episodes differently. */
    val phone: String = "",
    val queue: List<WatchEpisode> = emptyList(),
    /** The latest episodes that you haven't played. */
    val latest: List<WatchEpisode> = emptyList(),
    /** How many of them came out this week. */
    val thisWeek: Int = 0,
    val shows: List<WatchShow> = emptyList(),
    /** How many episodes of the queue to save on the watch. */
    val keep: Int = 0,
    val playNext: Boolean = true,
    val skipBackSeconds: Int = 10,
    val skipForwardSeconds: Int = 30,
    val ads: AdChoice = AdChoice.BUTTON,
    val speed: Float = 1f,
    val trimSilence: Boolean = false,
    /** The [Report.at] of the last report that is part of all this. */
    val seen: Long = 0,
)

/** What is in a player, on the phone or on the watch. */
@Serializable
data class Now(
    /** Its place is in [positionMs], not here. */
    val episode: WatchEpisode,
    val playing: Boolean = false,
    /** Where it was at the time [asOf]. */
    val positionMs: Long = 0,
    val asOf: Long = 0,
    val durationMs: Long? = null,
    val failed: Boolean = false,
    val ads: List<AdBreak> = emptyList(),
    val speed: Float = 1f,
    val trimSilence: Boolean = false,
    /** When the sleep timer stops it. */
    val sleepAt: Long? = null,
    val sleepAtEnd: Boolean = false,
    val volume: Int = 0,
    val maxVolume: Int = 0,
) {
    /** Where it must be by now. */
    fun positionAt(time: Long): Long =
        (if (playing) positionMs + ((time - asOf).coerceAtLeast(0) * speed).toLong() else positionMs)
            .coerceIn(0, durationMs?.coerceAtLeast(0) ?: Long.MAX_VALUE)
}

/** How far you got in an episode on the watch. */
@Serializable
data class Place(val id: Long, val positionMs: Long, val at: Long, val durationMs: Long? = null, val finished: Boolean = false)

/** What you did on the watch since the phone last said that it knows. */
@Serializable
data class Report(
    val phone: String,
    val at: Long,
    val places: List<Place> = emptyList(),
    val speed: Float? = null,
    val trimSilence: Boolean? = null,
)

/** What the watch can ask of the phone. */
@Serializable
sealed interface Ask {
    /** Keeps [Now] exact for a while, because someone is looking at it. */
    @Serializable data object Look : Ask

    /** Plays an episode, from [from] if you got further on the watch than the phone knows. */
    @Serializable data class Play(val id: Long, val from: Place? = null) : Ask
    @Serializable data object Pause : Ask
    @Serializable data class Seek(val id: Long, val positionMs: Long) : Ask
    @Serializable data object SkipAds : Ask
    @Serializable data class Speed(val speed: Float) : Ask
    @Serializable data class TrimSilence(val on: Boolean) : Ask

    /** Stops after this many minutes, or never if it is 0. */
    @Serializable data class Sleep(val minutes: Int) : Ask
    @Serializable data object SleepAtEnd : Ask
    @Serializable data class Volume(val level: Int) : Ask
    @Serializable data class Queue(val id: Long, val queued: Boolean) : Ask

    /** Answered with a list of [WatchEpisode]. */
    @Serializable data class Episodes(val showId: Long) : Ask
}

object Paths {
    const val LIBRARY = "/library"
    const val NOW = "/now"
    const val REPORT = "/report"
    const val ASK = "/ask"

    /** A small JPEG. */
    fun art(showId: Long) = "/art/$showId"
}

/** Either app may be newer than the other, so what one doesn't know is left out. */
val WatchJson = Json { ignoreUnknownKeys = true; coerceInputValues = true }

inline fun <reified T> T.toBytes(): ByteArray = WatchJson.encodeToString<T>(this).encodeToByteArray()

/** Null if it can't be read. */
inline fun <reified T> ByteArray.read(): T? = try {
    WatchJson.decodeFromString<T>(decodeToString())
} catch (_: IllegalArgumentException) {
    null
}
