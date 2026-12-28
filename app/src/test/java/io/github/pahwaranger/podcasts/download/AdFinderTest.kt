package io.github.pahwaranger.podcasts.download

import io.github.pahwaranger.podcasts.SampleMp3
import io.github.pahwaranger.podcasts.SampleMp3.ads
import io.github.pahwaranger.podcasts.SampleMp3.show
import io.github.pahwaranger.podcasts.data.AdBreak
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AdFinderTest {
    @get:Rule val folder = TemporaryFolder()

    private val none = emptyList<AdBreak>()

    private suspend fun find(audio: ByteArray, showSeconds: Int) = find(audio, SampleMp3.bytes(showSeconds).toLong())

    private suspend fun find(audio: ByteArray, feedBytes: Long) =
        AdFinder.find(File(folder.root, "a.mp3").apply { writeBytes(audio) }, feedBytes)

    private fun breakAt(fromSeconds: Int, toSeconds: Int) = AdBreak(fromSeconds * 1_000L, toSeconds * 1_000L)

    /** The sample's frames last 24 ms, and times are cut to whole milliseconds. */
    private fun assertBreaks(expected: List<AdBreak>, found: List<AdBreak>) {
        assertEquals("$found", expected.size, found.size)
        expected.zip(found).forEach { (a, b) ->
            assertEquals(a.startMs.toDouble(), b.startMs.toDouble(), 2.0)
            assertEquals(a.endMs.toDouble(), b.endMs.toDouble(), 2.0)
        }
    }

    @Test fun `finds ads at the start, in the middle and at the end, and joins those in a row`() = runTest {
        val audio = SampleMp3.of(ads(15), show(300), ads(30), ads(60), show(600), ads(30))
        assertBreaks(listOf(breakAt(0, 15), breakAt(315, 405), breakAt(1005, 1035)), find(audio, 900))
    }

    @Test fun `an announcement that the feed's size leaves out belongs to the ads`() = runTest {
        val audio = SampleMp3.of(show(300), ads(30), show(300), show(3), ads(60))
        assertBreaks(listOf(breakAt(300, 330), breakAt(630, 693)), find(audio, 600))
        // The same words count as the show's when the feed includes them.
        assertBreaks(listOf(breakAt(300, 330), breakAt(633, 693)), find(audio, 603))
    }

    @Test fun `a jingle that the host ends every episode with hides no ads, and isn't one`() = runTest {
        assertBreaks(listOf(breakAt(300, 330)), find(SampleMp3.of(show(300), ads(30), show(300), show(3)), 600))
        assertBreaks(listOf(breakAt(300, 333)), find(SampleMp3.of(show(300), show(3), ads(30)), 300))
        assertEquals(none, find(SampleMp3.of(show(300), show(3)), 300))
    }

    @Test fun `finds none if the sizes don't match, or nothing was added`() = runTest {
        val audio = SampleMp3.of(show(300), ads(30), show(300))
        assertEquals(none, find(audio, 630))
        assertEquals(none, find(audio, 1L))
        assertEquals(none, find(SampleMp3.of(show(300)), 300))
        assertEquals(none, find(SampleMp3.of(ads(300)), 300))
    }

    @Test fun `a picture in the file may count towards the feed's size or not`() = runTest {
        // 10 bytes, and then 300,000 more.
        val tag = byteArrayOf(0x49, 0x44, 0x33, 3, 0, 0, 0, 0x12, 0x27, 0x60) + ByteArray(300_000) { 7 }
        val audio = tag + SampleMp3.of(show(300), ads(30), show(300))
        val size = SampleMp3.bytes(600).toLong()
        assertBreaks(listOf(breakAt(300, 330)), find(audio, size))
        assertBreaks(listOf(breakAt(300, 330)), find(audio, size + tag.size))
    }

    @Test fun `gives up on files whose times it can't tell`() = runTest {
        val other = SampleMp3.of(ads(30)).also { audio -> for (i in audio.indices step 96) audio[i + 2] = 0x24 }
        assertEquals(none, find(SampleMp3.of(show(300)) + other, 300))
        assertEquals(none, find(ByteArray(0), 300))
        assertEquals(none, find(ByteArray(50_000) { it.toByte() }, 300))
        // Cut off in the middle of a frame's header.
        assertEquals(none, find(SampleMp3.of(show(300)) + byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x14), 300))
    }
}
