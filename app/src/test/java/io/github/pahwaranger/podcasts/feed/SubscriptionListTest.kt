package io.github.pahwaranger.podcasts.feed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SubscriptionListTest {
    private fun parse(text: String) = SubscriptionList.parse(text.byteInputStream())

    @Test fun `reads shows inside and outside folders, each once`() {
        val list = parse(
            """<?xml version="1.0" encoding="utf-8"?>
            <opml version="2.0"><head><title>My shows</title></head><body>
            <outline text="feeds">
              <outline type="rss" text="Night Trains" title="Night Trains" xmlUrl="https://a.com/trains" htmlUrl="https://a.com"/>
              <outline type="rss" text="Rock &amp; Roll" xmlURL="http://b.com/rock?x=1&amp;y=2"/>
            </outline>
            <outline text="Again" xmlUrl="http://a.com/trains"/>
            <outline xmlUrl="https://c.com/feed"/>
            <outline text="Broken" xmlUrl="nonsense"/>
            <outline text="Just a note"/>
            </body></opml>""",
        )
        assertEquals(
            listOf(
                ListedShow("https://a.com/trains", "Night Trains"), ListedShow("http://b.com/rock?x=1&y=2", "Rock & Roll"),
                ListedShow("https://c.com/feed", "c.com"),
            ),
            list,
        )
    }

    @Test fun `copes with a byte order mark and bare ampersands`() {
        val list = parse("\uFEFF<opml><body><outline text=\"Q&A &amp; more\" xmlUrl=\"https://a.com/f?a=1&b=2\"/></body></opml>")
        assertEquals(listOf(ListedShow("https://a.com/f?a=1&b=2", "Q&A & more")), list)
    }

    @Test fun `an empty list is still a list`() = assertEquals(emptyList<ListedShow>(), parse("<opml><body/></opml>"))

    @Test fun `what is written can be read back`() {
        val shows = listOf(
            ListedShow("https://a.com/f?a=1&b=2", "Q&A <\"live\"> – café"), ListedShow("https://amy:p%40ss@b.com/feed", "Members' feed"),
        )
        assertEquals(shows, parse(SubscriptionList.write(shows)))
        assertEquals(listOf(ListedShow("https://a.com/", "Bell")), parse(SubscriptionList.write(listOf(ListedShow("https://a.com/", "Be\u0007ll")))))
        assertEquals(emptyList<ListedShow>(), parse(SubscriptionList.write(emptyList())))
    }

    @Test fun `rejects other files`() {
        for (text in listOf("", "hello", "<html><body/></html>", "<opml><body>")) {
            assertThrows(text, NotASubscriptionListException::class.java) { parse(text) }
        }
    }
}
