package io.github.pahwaranger.podcasts.feed

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

class SignInTest {
    private val feed = "https://amy:p%40ss@a.com/feed".toHttpUrl()

    @Test fun `names and passwords are decoded for the header`() {
        assertEquals("Basic YW15OnBAc3M=", feed.signIn())
        assertEquals(null, "https://a.com/feed".toHttpUrl().signIn())
    }

    @Test fun `audio on the feed's own server signs in too`() =
        assertEquals("https://amy:p%40ss@a.com/1.mp3?x=1", feed.signInTo("https://a.com/1.mp3?x=1"))

    @Test fun `no other server sees the password`() {
        val others = listOf("https://cdn.a.com/1.mp3", "http://a.com/1.mp3", "https://a.com:8443/1.mp3", "https://bob:x@a.com/1.mp3", "nonsense")
        for (other in others) assertEquals(other, feed.signInTo(other))
        assertEquals("https://a.com/1.mp3", "https://a.com/feed".toHttpUrl().signInTo("https://a.com/1.mp3"))
    }
}
