package io.github.pahwaranger.podcasts.download

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Works out how much of an episode "Trim silence" leaves out, by decoding all of it without playing it. */
object SilenceMeter {
    private const val WAIT_US = 10_000L

    /**
     * Milliseconds left out at normal speed. Throws an [IOException] if this phone can't read the audio. Reports how
     * far along it is, from 0 to 1, each time that goes up by a hundredth.
     */
    suspend fun measure(file: File, onProgress: (Float) -> Unit): Long = withContext(Dispatchers.Default) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).firstOrNull { extractor.mimeOf(it).startsWith("audio/") }
                ?: throw IOException("No audio")
            extractor.selectTrack(track)
            decoder = MediaCodec.createDecoderByType(extractor.mimeOf(track))
            val format = extractor.getTrackFormat(track)
            decoder.configure(format, null, null, 0)
            decoder.start()
            val length = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0
            var shown = -1L
            count(extractor, decoder) { at ->
                val percent = if (length > 0) (at * 100 / length).coerceIn(0, 100) else 0
                if (percent > shown) {
                    shown = percent
                    onProgress(percent / 100f)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            // Includes the decoder's own errors.
            throw IOException(e)
        } catch (e: IllegalArgumentException) {
            throw IOException(e)
        } finally {
            decoder?.release()
            extractor.release()
        }
    }

    private suspend fun count(extractor: MediaExtractor, decoder: MediaCodec, onRead: (Long) -> Unit): Long {
        val silence = SilenceCounter()
        val info = MediaCodec.BufferInfo()
        var allRead = false
        while (true) {
            currentCoroutineContext().ensureActive()
            while (!allRead) {
                val index = decoder.dequeueInputBuffer(0)
                if (index < 0) break
                val size = extractor.readSampleData(decoder.getInputBuffer(index)!!, 0)
                allRead = size < 0
                if (allRead) decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                else {
                    onRead(extractor.sampleTime)
                    decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                }
                extractor.advance()
            }
            val index = decoder.dequeueOutputBuffer(info, WAIT_US)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) silence.expect(decoder.outputFormat)
            if (index < 0) continue
            if (info.size > 0) {
                val audio = decoder.getOutputBuffer(index)!!
                audio.position(info.offset).limit(info.offset + info.size)
                silence.add(audio)
            }
            decoder.releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return silence.finish()
        }
    }

    private fun SilenceCounter.expect(format: MediaFormat) {
        val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
        if (encoding != AudioFormat.ENCODING_PCM_16BIT) throw IOException("Unexpected encoding $encoding")
        expect(format.getInteger(MediaFormat.KEY_SAMPLE_RATE), format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
    }

    private fun MediaExtractor.mimeOf(track: Int) = getTrackFormat(track).getString(MediaFormat.KEY_MIME).orEmpty()
}

/**
 * Puts 16-bit audio through the trimming that the player uses, set up the same way, and adds up what it leaves out.
 *
 * The trimmer looks at samples one at a time, which takes minutes for a long episode. It only cares whether they are
 * loud, so here it gets one sample for every half a millisecond: loud if anything in that time was.
 */
@OptIn(UnstableApi::class)
class SilenceCounter {
    private val trimmer = SilenceSkippingAudioProcessor().apply { setEnabled(true) }
    private var rate = 0
    private var trimmedMs = 0L

    /** How many samples, of all channels together, become one. */
    private var group = 1
    private var framesInGroup = 1
    private var inGroup = 0
    private var loud = false
    private var samples = ShortArray(0)
    private var summary = ByteBuffer.allocateDirect(0)

    /** What comes next. This can change halfway, because adverts are often recorded differently. */
    fun expect(sampleRate: Int, channels: Int) {
        finish()
        framesInGroup = (sampleRate / SUMMARY_RATE).coerceAtLeast(1)
        group = framesInGroup * channels
        try {
            trimmer.configure(AudioProcessor.AudioFormat(sampleRate / framesInGroup, 1, C.ENCODING_PCM_16BIT))
        } catch (e: AudioProcessor.UnhandledAudioFormatException) {
            throw IOException(e)
        }
        trimmer.flush(AudioProcessor.StreamMetadata.DEFAULT)
        rate = sampleRate
    }

    fun add(audio: ByteBuffer) {
        val quiet = SilenceSkippingAudioProcessor.DEFAULT_SILENCE_THRESHOLD_LEVEL.toInt()
        val from = audio.order(ByteOrder.nativeOrder()).asShortBuffer()
        val count = from.remaining()
        if (samples.size < count) samples = ShortArray(count)
        from.get(samples, 0, count)
        val room = (count / group + 1) * Short.SIZE_BYTES
        if (summary.capacity() < room) summary = ByteBuffer.allocateDirect(room).order(ByteOrder.nativeOrder())
        summary.clear()
        for (i in 0 until count) {
            val sample = samples[i].toInt()
            if (sample > quiet || sample < -quiet) loud = true
            if (++inGroup == group) {
                summary.putShort(if (loud) Short.MAX_VALUE else 0)
                inGroup = 0
                loud = false
            }
        }
        summary.flip()
        while (summary.hasRemaining()) {
            trimmer.queueInput(summary)
            drain()
        }
    }

    /** The total so far, in milliseconds. */
    fun finish(): Long {
        if (rate > 0) {
            trimmer.queueEndOfStream()
            drain()
            trimmedMs += trimmer.skippedFrames * framesInGroup * 1_000 / rate
            rate = 0
            inGroup = 0
            loud = false
        }
        return trimmedMs
    }

    private fun drain() {
        do {
            val rest = trimmer.output
            val any = rest.hasRemaining()
            rest.position(rest.limit())
        } while (any)
    }

    private companion object {
        const val SUMMARY_RATE = 2_000
    }
}
