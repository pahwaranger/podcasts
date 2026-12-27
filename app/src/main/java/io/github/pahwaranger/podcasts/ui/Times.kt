package io.github.pahwaranger.podcasts.ui

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** How long ago an episode came out, in the unit people would use. */
sealed interface Age {
    data object Now : Age
    data class Minutes(val count: Int) : Age
    data class Hours(val count: Int) : Age
    data class Days(val count: Int) : Age
    data class On(val date: String) : Age
}

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private const val DAY = 24 * HOUR
const val WEEK = 7 * DAY

/** Null when the feed gave no date. */
fun ageOf(publishedAt: Long, now: Long, zone: ZoneId, locale: Locale): Age? {
    if (publishedAt <= 0) return null
    val passed = now - publishedAt
    return when {
        passed < MINUTE -> Age.Now
        passed < HOUR -> Age.Minutes((passed / MINUTE).toInt())
        passed < DAY -> Age.Hours((passed / HOUR).toInt())
        passed < WEEK -> Age.Days((passed / DAY).toInt())
        else -> Age.On(dateOf(publishedAt, now, zone, locale))
    }
}

sealed interface Day {
    data object Today : Day
    data object Yesterday : Day
    data class On(val date: String) : Day
}

fun dayOf(at: Long, now: Long, zone: ZoneId, locale: Locale): Day {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when (Instant.ofEpochMilli(at).atZone(zone).toLocalDate()) {
        today -> Day.Today
        today.minusDays(1) -> Day.Yesterday
        else -> Day.On(dateOf(at, now, zone, locale))
    }
}

/** Leaves the year out when it is this one. */
private fun dateOf(at: Long, now: Long, zone: ZoneId, locale: Locale): String {
    val then = Instant.ofEpochMilli(at).atZone(zone)
    val sameYear = then.year == Instant.ofEpochMilli(now).atZone(zone).year
    return then.format(DateTimeFormatter.ofPattern(if (sameYear) "MMM d" else "MMM d, yyyy", locale))
}

/** Whole minutes, rounded, but never "0 min". */
fun minutesOf(ms: Long): Int = ((ms + MINUTE / 2) / MINUTE).toInt().coerceAtLeast(1)

/** How much sooner an episode ends at this [speed] without its silence, or null if that isn't known or is next to nothing. */
fun savedMs(trimmedMs: Long?, speed: Float): Long? = trimmedMs?.let { (it / speed).toLong() }?.takeIf { it >= 1_000 }

/** A player clock: 0:07, 17:20 or 1:02:03. */
fun clock(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    val h = seconds / 3600
    val m = seconds / 60 % 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(Locale.ROOT, h, m, s) else "%d:%02d".format(Locale.ROOT, m, s)
}
