package io.github.pahwaranger.podcasts.wear.ui

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import io.github.pahwaranger.podcasts.ui.Age
import io.github.pahwaranger.podcasts.ui.ageOf
import io.github.pahwaranger.podcasts.ui.minutesOf
import io.github.pahwaranger.podcasts.watch.WatchEpisode
import io.github.pahwaranger.podcasts.wear.R
import java.time.ZoneId
import java.util.Locale

/** "24 min", "1 hr 14 min". */
fun Resources.length(ms: Long): String {
    val minutes = minutesOf(ms)
    return when {
        minutes < 60 -> getString(R.string.minutes, minutes)
        minutes % 60 == 0 -> getString(R.string.hours, minutes / 60)
        else -> getString(R.string.hours_minutes, minutes / 60, minutes % 60)
    }
}

/** How long an episode is, or how much is left once you started it. Null if nobody knows. */
fun Resources.lengthOf(durationMs: Long?, positionMs: Long): String? = when {
    durationMs == null || durationMs <= 0 -> null
    positionMs > 0 -> getString(R.string.time_left, length((durationMs - positionMs).coerceAtLeast(0)))
    else -> length(durationMs)
}

/** A short time to the second: "1 min 12 sec". */
fun Resources.countdown(ms: Long): String {
    val seconds = ((ms + 999) / 1_000).toInt().coerceAtLeast(0)
    return if (seconds < 60) getString(R.string.seconds_short, seconds) else getString(R.string.minutes_seconds, seconds / 60, seconds % 60)
}

private fun Resources.age(publishedAt: Long, now: Long): String? =
    when (val age = ageOf(publishedAt, now, ZoneId.systemDefault(), Locale.getDefault())) {
        null -> null
        Age.Now -> getString(R.string.just_now)
        is Age.Minutes -> getString(R.string.minutes_ago, age.count)
        is Age.Hours -> getString(R.string.hours_ago, age.count)
        is Age.Days -> getQuantityString(R.plurals.days_ago, age.count, age.count)
        is Age.On -> age.date
    }

/** "5 hr ago · 24 min". */
@Composable
fun aboutEpisode(episode: WatchEpisode, withAge: Boolean): String {
    val res = LocalResources.current
    val age = if (withAge && episode.positionMs == 0L) res.age(episode.publishedAt, System.currentTimeMillis()) else null
    return listOfNotNull(age, res.lengthOf(episode.durationMs, episode.positionMs)).joinToString(" · ")
}
