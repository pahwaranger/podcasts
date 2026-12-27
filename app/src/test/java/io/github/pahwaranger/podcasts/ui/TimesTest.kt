package io.github.pahwaranger.podcasts.ui

import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class TimesTest {
    private val now = Instant.parse("2026-03-10T12:00:00Z").toEpochMilli()

    private fun age(published: String) =
        ageOf(Instant.parse(published).toEpochMilli(), now, ZoneId.of("America/Los_Angeles"), Locale.US)

    @Test fun `ages move from minutes to hours to days to dates`() {
        assertEquals(Age.Now, age("2026-03-10T11:59:30Z"))
        assertEquals(Age.Minutes(59), age("2026-03-10T11:00:01Z"))
        assertEquals(Age.Hours(1), age("2026-03-10T11:00:00Z"))
        assertEquals(Age.Hours(23), age("2026-03-09T12:00:01Z"))
        assertEquals(Age.Days(1), age("2026-03-09T12:00:00Z"))
        assertEquals(Age.Days(6), age("2026-03-03T12:00:01Z"))
        assertEquals(Age.On("Mar 3"), age("2026-03-03T12:00:00Z"))
    }

    @Test fun `older dates use your own time zone, and the year when it isn't this one`() =
        assertEquals(Age.On("Dec 31, 2025"), age("2026-01-01T05:00:00Z"))

    @Test fun `an episode dated in the future is new, and one without a date has no age`() {
        assertEquals(Age.Now, age("2026-03-11T00:00:00Z"))
        assertEquals(null, ageOf(0, now, ZoneId.of("UTC"), Locale.US))
    }

    @Test fun `history goes by your calendar, not by hours`() {
        fun day(at: String) = dayOf(Instant.parse(at).toEpochMilli(), now, ZoneId.of("America/Los_Angeles"), Locale.US)
        assertEquals(Day.Today, day("2026-03-10T07:00:00Z"))
        assertEquals(Day.Yesterday, day("2026-03-10T06:59:00Z"))
        assertEquals(Day.On("Mar 8"), day("2026-03-09T06:59:00Z"))
        assertEquals(Day.On("Dec 31, 2025"), day("2026-01-01T05:00:00Z"))
    }

    @Test fun `lengths round to minutes and never show zero`() =
        assertEquals(listOf(1, 1, 2, 70), listOf(5_000L, 89_000L, 90_000L, 4_200_000L).map(::minutesOf))

    @Test fun `time saved shrinks with speed, and next to nothing isn't worth a mention`() {
        assertEquals(listOf(1_474_000L, 982_666L, 737_000L), listOf(1f, 1.5f, 2f).map { savedMs(1_474_000, it) })
        assertEquals(listOf(null, null, null), listOf(savedMs(null, 1f), savedMs(0, 1f), savedMs(1_500, 2f)))
    }

    @Test fun `clock adds hours only when needed`() =
        assertEquals(listOf("0:00", "0:07", "17:20", "1:02:03"), listOf(-5L, 7_900L, 1_040_000L, 3_723_000L).map(::clock))
}
