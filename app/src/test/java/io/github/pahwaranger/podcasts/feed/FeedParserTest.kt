package io.github.pahwaranger.podcasts.feed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class FeedParserTest {
    private fun parse(xml: String) = FeedParser.parse(xml.byteInputStream())

    private fun feed(items: String, channel: String = "") =
        """<?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd" xmlns:content="http://purl.org/rss/1.0/modules/content/">
        <channel><title>A Show</title>$channel$items</channel></rss>"""

    private fun item(fields: String) = "<item>$fields</item>"

    private val audio = """<enclosure url="https://example.com/1.mp3" type="audio/mpeg" length="1"/>"""

    @Test fun `reads the show`() {
        val show = parse(
            feed(
                "",
                """<itunes:author>Ana &amp; Bo</itunes:author><description><![CDATA[<p>Hello <b>there</b></p>]]></description>
                <image><url>https://example.com/small.png</url><title>Not the title</title></image>
                <itunes:image href="https://example.com/big.png"/>""",
            ),
        )
        assertEquals(ParsedFeed("A Show", "Ana & Bo", "Hello there", "https://example.com/big.png", emptyList()), show)
    }

    @Test fun `falls back to the plain RSS image`() =
        assertEquals("https://example.com/a.png", parse(feed("", "<image><url>https://example.com/a.png</url></image>")).imageUrl)

    @Test fun `reads an episode and prefers its full notes`() {
        val episode = parse(
            feed(
                item(
                    """<title>One</title><guid>g1</guid><pubDate>Mon, 04 Dec 2023 10:00:00 GMT</pubDate>
                    <itunes:duration>10:00</itunes:duration><description>Short</description>
                    <content:encoded><![CDATA[<p>Long</p>]]></content:encoded>$audio""",
                ),
            ),
        ).episodes.single()
        assertEquals(ParsedEpisode("g1", "One", "<p>Long</p>", "https://example.com/1.mp3", 1_701_684_000_000, 600_000, audioBytes = 1), episode)
    }

    @Test fun `takes a size of zero or nonsense as unknown`() {
        for (length in listOf("", """length="0"""", """length="big"""", """length="-1"""")) {
            val episode = parse(feed(item("""<enclosure url="https://example.com/1.mp3" $length/>"""))).episodes.single()
            assertNull(length, episode.audioBytes)
        }
    }

    @Test fun `copes with an episode that only has audio`() {
        val episode = parse(feed(item(audio))).episodes.single()
        assertEquals("https://example.com/1.mp3", episode.guid)
        assertEquals("Untitled episode", episode.title)
        assertNull(episode.durationMs)
        assertEquals(0L, episode.publishedAt)
    }

    @Test fun `skips items without audio, and repeats`() {
        val video = """<enclosure url="https://example.com/v.mp4" type="video/mp4"/>"""
        val episodes = parse(
            feed(item("<title>Blog post</title>") + item(video) + item("<guid>a</guid>$audio") + item("<guid>a</guid>$audio")),
        ).episodes
        assertEquals(listOf("a"), episodes.map { it.guid })
    }

    @Test fun `an episode's picture doesn't replace the show's`() =
        assertNull(parse(feed(item("""<itunes:image href="https://example.com/ep.png"/>$audio"""))).imageUrl)

    @Test fun `accepts blank lines before the XML starts`() = assertEquals("A Show", parse("\n\n  " + feed("")).title)

    @Test fun `rejects things that aren't podcast feeds`() {
        for (text in listOf("", "hello", "<html><body>Hi</body></html>", "<rss><channel></channel></rss>", "<rss><channel>")) {
            assertThrows(text, NotAFeedException::class.java) { parse(text) }
        }
    }

    @Test fun `never opens files a feed points to`() {
        val xml = """<!DOCTYPE r [<!ENTITY x SYSTEM "file:///etc/hostname">]><rss><channel><title>A&x;B</title></channel></rss>"""
        assertEquals("AB", parse(xml).title)
    }
}
