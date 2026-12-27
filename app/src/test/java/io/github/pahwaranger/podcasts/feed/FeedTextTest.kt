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
        assertEquals("<p>Hi<br><br>you</p>", notesHtml("<p>Hi</p>\n<p class=\"x\">you<img src=\"https://a.com/pixel.gif\"></p>"))
    }
}
