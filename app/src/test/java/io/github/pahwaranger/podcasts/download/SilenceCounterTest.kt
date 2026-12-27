package io.github.pahwaranger.podcasts.download

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class SilenceCounterTest {
    /** Seconds of a loud square wave and of silence, in turns, for each channel. */
    private fun audio(rate: Int, channels: Int, vararg seconds: Int): ByteBuffer {
        val buffer = ByteBuffer.allocateDirect(seconds.sum() * rate * channels * 2).order(ByteOrder.nativeOrder())
        seconds.forEachIndexed { i, length ->
            for (frame in 0 until length * rate) {
                val level = if (i % 2 == 1) 0 else if (frame / 20 % 2 == 0) 8_000 else -8_000
                repeat(channels) { buffer.putShort(level.toShort()) }
            }
        }
        buffer.flip()
        return buffer
    }

    @Test fun `sound counts for nothing, and a pause for most of its length`() {
        val counter = SilenceCounter()
        counter.expect(8_000, 1)
        counter.add(audio(8_000, 1, 5))
        counter.add(audio(8_000, 1, 1, 5, 1))
        // The first tenth of a second stays, and a fifth of the rest.
        assertEquals(3_920.0, counter.finish().toDouble(), 100.0)
    }

    @Test fun `audio that changes halfway is added up`() {
        val counter = SilenceCounter()
        counter.expect(8_000, 1)
        counter.add(audio(8_000, 1, 1, 5, 1))
        counter.expect(44_100, 2)
        counter.add(audio(44_100, 2, 1, 5, 1))
        assertEquals(7_840.0, counter.finish().toDouble(), 200.0)
    }

    @Test fun `it agrees with the player's own trimming`() {
        val random = Random(1)
        val rate = 44_100
        val audio = ByteBuffer.allocateDirect(120 * rate * 4).order(ByteOrder.nativeOrder())
        // Speech is noise with many short pauses, and a hum that is too quiet to count.
        while (audio.remaining() > 3 * rate * 4) {
            repeat(random.nextInt(rate / 10, rate * 2)) { repeat(2) { audio.putShort(random.nextInt(-9_000, 9_000).toShort()) } }
            repeat(random.nextInt(rate / 50, rate)) { repeat(2) { audio.putShort(random.nextInt(-900, 900).toShort()) } }
        }
        audio.flip()

        val player = SilenceSkippingAudioProcessor().apply { setEnabled(true) }
        player.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
        player.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val same = audio.duplicate().order(ByteOrder.nativeOrder())
        while (same.hasRemaining()) {
            player.queueInput(same)
            player.output
        }
        player.queueEndOfStream()
        val expected = player.skippedFrames * 1_000.0 / rate

        val counter = SilenceCounter()
        counter.expect(rate, 2)
        // Decoders hand over pieces that don't line up with anything.
        while (audio.hasRemaining()) {
            val piece = audio.duplicate().order(ByteOrder.nativeOrder())
            piece.limit(minOf(audio.limit(), audio.position() + 1_152 * 4))
            audio.position(piece.limit())
            counter.add(piece)
        }
        assertEquals(expected, counter.finish().toDouble(), expected / 100)
    }
}
