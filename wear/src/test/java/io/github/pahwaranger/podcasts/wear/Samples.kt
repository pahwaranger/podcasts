package io.github.pahwaranger.podcasts.wear

import io.github.pahwaranger.podcasts.watch.Library
import io.github.pahwaranger.podcasts.watch.Now
import io.github.pahwaranger.podcasts.watch.WatchEpisode
import io.github.pahwaranger.podcasts.watch.WatchShow

private const val MINUTE = 60_000L
private val hoursAgo = { hours: Long -> System.currentTimeMillis() - hours * 60 * MINUTE - MINUTE }

private fun audio(name: String) = "http://localhost:1/$name.mp3"

val keeper = WatchEpisode(1, 1, "The lighthouse keeper’s last winter", "Tides", hoursAgo(3), 74 * MINUTE, audioUrl = audio("keeper"))
val bread = WatchEpisode(2, 2, "Why your bread costs more", "Market Morning", hoursAgo(5), 24 * MINUTE, audioUrl = audio("bread"))
val moons = WatchEpisode(3, 3, "The small moons of Saturn", "Low Orbit", hoursAgo(26), 57 * MINUTE, audioUrl = audio("moons"))
val frost = WatchEpisode(4, 5, "What the frost left", "The Patient Garden", hoursAgo(200), 41 * MINUTE, audioUrl = audio("frost"))

val sampleLibrary = Library(
    phone = "mine", queue = listOf(bread, moons), latest = listOf(keeper.copy(positionMs = 17 * MINUTE), bread, moons), thisWeek = 3, keep = 5,
    shows = listOf(
        WatchShow(1, "Tides", 1), WatchShow(2, "Market Morning", 1), WatchShow(3, "Low Orbit", 1), WatchShow(4, "Stop Press"),
        WatchShow(5, "The Patient Garden"),
    ),
)

/** Dated ahead, so that its place stands still while it plays. */
val sampleNow = Now(
    keeper, playing = true, positionMs = 17 * MINUTE, asOf = System.currentTimeMillis() + 60 * MINUTE, durationMs = 74 * MINUTE, volume = 12,
    maxVolume = 20,
)
