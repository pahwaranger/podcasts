package io.github.pahwaranger.podcasts.ui

import android.content.res.Resources
import io.github.pahwaranger.podcasts.R
import java.time.ZoneId

/** A length of time, such as "24 min" or "1 hr 5 min". */
fun Resources.lengthText(ms: Long): String {
    val total = minutesOf(ms)
    return when {
        total < 60 -> getString(R.string.minutes, total)
        total % 60 == 0 -> getString(R.string.hours, total / 60)
        else -> getString(R.string.hours_minutes, total / 60, total % 60)
    }
}

/** How long ago an episode came out. Null when the feed gave no date. */
fun Resources.ageText(publishedAt: Long, now: Long, short: Boolean = false): String? =
    when (val age = ageOf(publishedAt, now, ZoneId.systemDefault(), configuration.locales[0])) {
        null -> null
        Age.Now -> getString(R.string.just_now)
        is Age.Minutes -> if (short) getString(R.string.minutes_ago_short, age.count) else getQuantityString(R.plurals.minutes_ago, age.count, age.count)
        is Age.Hours -> if (short) getString(R.string.hours_ago_short, age.count) else getQuantityString(R.plurals.hours_ago, age.count, age.count)
        is Age.Days -> getQuantityString(R.plurals.days_ago, age.count, age.count)
        is Age.On -> age.date
    }
