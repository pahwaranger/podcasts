package io.github.pahwaranger.podcasts.feed

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FeedTextTest {
    private fun date(text: String) = parseFeedDate(text)?.let(Instant::ofEpochMilli)?.toString()

    @Test fun `reads the usual feed date`() =
        assertEquals("2023-12-04T10:00:00Z", date("Mon, 04 Dec 2023 05:00:00 -0500"))

    @Test fun `reads named time zones, and treats unknown ones as UTC`() {
        assertEquals("2023-07-04T13:30:00Z", date("Tue, 4 Jul 2023 06:30 PDT"))
        assertEquals("2023-07-04T06:30:00Z", date("Tue, 4 Jul 2023 06:30:00 GMT"))
        assertEquals("2023-07-04T06:30:00Z", date("4 July 2023 06:30:00"))
    }

    @Test fun `reads two digit years and ISO dates`() {
        assertEquals("2009-03-01T00:00:00Z", date("01 Mar 09 00:00:00 +0000"))
        assertEquals("2024-01-02T03:04:05Z", date("2024-01-02T03:04:05Z"))
    }

    @Test fun `gives up on dates that make no sense`() {
        for (text in listOf("", "yesterday", "32 Jan 2024 10:00:00 GMT", "10 Foo 2024 10:00:00 GMT")) assertNull(text, date(text))
    }

    @Test fun `reads every way feeds write a length`() {
        assertEquals(3_723_000L, parseFeedDuration("1:02:03"))
        assertEquals(3_723_000L, parseFeedDuration("62:03"))
        assertEquals(3_723_000L, parseFeedDuration(" 3723 "))
    }

    @Test fun `gives up on lengths that make no sense`() {
        for (text in listOf("", "0", "00:00:00", "-5", "an hour", "1:2:3:4", "NaN")) assertNull(text, parseFeedDuration(text))
    }

    @Test fun `turns show notes into one readable line`() = assertEquals(
        "Tom & Jerry’s “best” bits. 1 < 2 Links",
        plainText("<p>Tom &amp; Jerry&#8217;s\n &ldquo;best&rdquo;&nbsp;bits.</p><script>x()</script><p>1 < 2<br/><a href='#'>Links</a></p>"),
    )

    @Test fun `leaves unknown and broken entities alone`() =
        assertEquals("&bogus; &#x110000; R&D", plainText("&bogus; &#x110000; R&D"))

    @Test fun `notes keep their line breaks and lose their pictures`() {
        assertEquals("One<br><br>Two", notesHtml("One\n\nTwo\n"))
        assertEquals("<p>Hi.</p><p>\uE000</p><p>you</p>", notesHtml("<p>Hi.</p>\n<p class=\"x\">you<img src=\"https://a.com/pixel.gif\"></p>"))
    }

    @Test fun `a picture leaves no hole`() =
        assertEquals("<p>One.</p><p>\uE000</p><p>Two.</p>", notesHtml("<p>One.</p><p><a href='#'><img src='a.jpg'></a></p><p>Two.</p>"))

    @Test fun `empty paragraphs are the author's own space`() {
        for (empty in listOf("<p><br></p>", "<p> </p>", "<p>&nbsp;</p>")) {
            assertEquals("<p>One.</p><p><br></p><p>Two.</p>", notesHtml("<p>One.</p>$empty<p>Two.</p>"))
        }
        assertEquals("<p>One.</p><p><br><br></p><p>Two.</p>", notesHtml("<p>One.</p><p><br><br></p><p>Two.</p>"))
    }

    @Test fun `timestamps and credits stay together`() {
        val notes = "<p>(0:00) Intro</p><p>(1:02:33) Who won, and why does everyone say that it was the other team all along?</p><p>Host: Ada</p>"
        assertEquals(notes, notesHtml(notes))
        assertEquals("<p>It rained.</p><p>\uE000</p><p>We left.</p>", notesHtml("<p>It rained.</p><p>We left.</p>"))
    }

    @Test fun `headings belong to the text below them`() = assertEquals(
        "<p>One.</p><p>\uE000</p><p>\uE001<b>Two three</b></p><p>Four.</p>",
        notesHtml("<p>One.</p><h2 class='x'>Two<br>three</h2><p>Four.</p>"),
    )

    @Test fun `numbered lists get their numbers`() {
        assertEquals(
            "<p>\uE0021. \uE002One</p>".replace("</p>", "<br>\uE0022. \uE002Two<br>\uE003more</p>"),
            notesHtml("<ol><li><p>One</p></li>\n<li>Two<br>more</li></ol>"),
        )
        assertEquals("<p>\uE0029. \uE002Nine</p>", notesHtml("<ol start=\"9\"><li>Nine</ol>"))
        val nested = "<ol><li>One<ul><li>Two</li></ul></li></ol>"
        assertEquals(nested, notesHtml(nested))
    }

    @Test fun `an unclosed or doubled paragraph is still one`() =
        assertEquals("<p>One.</p><p>\uE000</p><p>Two.</p><p>\uE000</p><p>Three.</p>", notesHtml("<p>One.<p>Two.</p>\n<p><p>Three.</p></p>"))

    @Test fun `marks in the notes themselves are ignored`() = assertEquals("<p>One</p>", notesHtml("<p>\uE001One</p>"))

    @Test fun `very long notes are fine`() {
        val long = "word ".repeat(100_000).trim()
        assertEquals("<p>$long</p>", notesHtml("<p>$long</p>"))
    }

    private fun times(text: String, lengthMs: Long? = null) = timestampsIn(text, lengthMs).map { text.substring(it.range) to it.ms / 1000 }

    @Test fun `finds the timestamps in a description`() {
        assertEquals(
            listOf("0:00" to 0L, "32:55" to 1_975L, "01:06:22" to 3_982L, "75:30" to 4_530L),
            times("(0:00) Intro\n[32:55] The storm\n01:06:22 - Credits, and 75:30."),
        )
        assertEquals(listOf("10:15" to 615L, "12:30" to 750L), times("10:15-12:30 The boat"))
    }

    @Test fun `leaves other numbers alone`() {
        for (text in listOf("Live at 7:30 pm", "at 7:30\u00A0p.m.", "at 11:15AM", "19:00 GMT", "8:00 ET", "16:9", "1:75", "1:2:3:4", "1:02:03:04", "2024:10:11:12")) {
            assertEquals(text, emptyList<Any>(), times(text))
        }
    }

    @Test fun `a timestamp past the end of the episode is something else`() =
        assertEquals(listOf("9:59" to 599L), times("9:59 and 10:00 and 18:30", lengthMs = 600_000))
}
