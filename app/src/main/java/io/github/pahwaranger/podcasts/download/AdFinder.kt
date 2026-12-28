package io.github.pahwaranger.podcasts.download

import io.github.pahwaranger.podcasts.data.AdBreak
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Finds the ads that a show's host put into this copy of an episode, from the MP3 alone.
 *
 * Every MP3 frame has an "original" bit in its header. Some shows set it on their own frames, and the ads inserted at
 * download time don't have it. The feed gives the size without ads, so the show's frames must add up to that. If they
 * don't, the bit means nothing in this file, and nothing is an ad.
 */
object AdFinder {
    /** A stretch of frames that are all the show's, or all not. The show's also end where a new piece was joined on. */
    private class Piece(val start: Double, var end: Double, val show: Boolean, var bytes: Long)

    private class Pieces(val list: List<Piece>, val tagBytes: Long, val bytesPerSecond: Int)

    /** The ad breaks in order, or none if it can't tell. [feedBytes] is the size that the feed gives. */
    suspend fun find(file: File, feedBytes: Long): List<AdBreak> = withContext(Dispatchers.IO) {
        val pieces = Input(file).use { read(it) } ?: return@withContext emptyList()
        // Some feeds count the tag at the start of the file, which can hold a picture, and some don't.
        breaks(pieces, feedBytes) ?: breaks(pieces, feedBytes - pieces.tagBytes) ?: emptyList()
    }

    /** Returns null if this isn't an MP3 at one steady bit rate, where a place in the file says the time. */
    private suspend fun read(input: Input): Pieces? {
        val pieces = mutableListOf<Piece>()
        val tag = tagBytes(input)
        var at = tag
        var time = 0.0
        var format = -1
        var bytesPerSecond = 0
        var frames = 0
        while (at + FRAME_START <= input.size) {
            if (frames++ % 10_000 == 0) currentCoroutineContext().ensureActive()
            val version = input[at + 1]
            val rates = input[at + 2]
            val bitRate = BIT_RATES.getOrElse(rates shr 4) { 0 }
            val sampleRate = SAMPLE_RATES.getOrElse(rates shr 2 and 3) { 0 }
            // Only MPEG-1 layer 3, which is what podcasts use.
            if (input[at] != 0xFF || version and 0xFE != 0xFA || bitRate == 0 || sampleRate == 0) {
                at++
                continue
            }
            if (format == -1) {
                format = rates and 0xFC
                bytesPerSecond = bitRate * 125
            }
            if (format != rates and 0xFC) return null
            val bytes = 144_000L * bitRate / sampleRate + (rates shr 1 and 1)
            val show = input[at + 3] and 4 != 0
            val end = time + 1_152.0 / sampleRate
            // A frame usually borrows room from the ones before it. The first one of a new piece can't.
            val side = at + if (version and 1 == 1) 4 else 6
            val fresh = input[side] == 0 && input[side + 1] and 0x80 == 0
            val last = pieces.lastOrNull()
            if (last != null && last.show == show && !(show && fresh)) {
                last.end = end
                last.bytes += bytes
            } else {
                pieces += Piece(time, end, show, bytes)
            }
            at += bytes
            time = end
        }
        return Pieces(pieces, tag, bytesPerSecond)
    }

    private fun tagBytes(input: Input): Long {
        if (input.size < 10 || input[0] != 'I'.code || input[1] != 'D'.code || input[2] != '3'.code) return 0
        return 10 + (6L..9L).fold(0L) { size, i -> size shl 7 or input[i].toLong() }
    }

    /** Null if the show's frames don't add up to [showBytes], give or take a second. */
    private fun breaks(file: Pieces, showBytes: Long): List<AdBreak>? {
        val pieces = file.list
        var extra = pieces.filter { it.show }.sumOf { it.bytes } - showBytes
        // The host's own "messages from our sponsors" can carry the show's bit, and so can what it plays at the very end.
        // The feed's size leaves them out, though.
        val announcements = pieces.filterIndexed { i, piece ->
            val outside = i == 0 || i == pieces.lastIndex || !pieces[i - 1].show || !pieces[i + 1].show
            val isOne = piece.show && outside && piece.end - piece.start <= LONGEST_ANNOUNCEMENT && piece.bytes <= extra + file.bytesPerSecond
            if (isOne) extra -= piece.bytes
            isOne
        }.toSet()
        if (abs(extra) > file.bytesPerSecond) return null
        val joined = mutableListOf<Piece>()
        for (piece in pieces) {
            if (piece.show && piece !in announcements) continue
            val last = joined.lastOrNull()
            if (last?.end == piece.start) last.end = piece.end else joined += Piece(piece.start, piece.end, false, 0)
        }
        return joined.filter { it.end - it.start > SHORTEST_BREAK }.map { AdBreak((it.start * 1_000).toLong(), (it.end * 1_000).toLong()) }
    }

    /** Reads single bytes from anywhere in a file, quickly if they are mostly in order. */
    private class Input(file: File) : Closeable {
        private val source = RandomAccessFile(file, "r")
        val size = source.length()
        private val buffer = ByteArray(64 * 1024)
        private var from = 0L
        private var count = 0

        operator fun get(at: Long): Int {
            if (at < from || at >= from + count) {
                source.seek(at)
                from = at
                count = source.read(buffer)
                if (count <= 0) throw IOException("The file ends at $at")
            }
            return buffer[(at - from).toInt()].toInt() and 0xFF
        }

        override fun close() = source.close()
    }

    private val BIT_RATES = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
    private val SAMPLE_RATES = intArrayOf(44_100, 48_000, 32_000)

    /** As much of a frame as is looked at. */
    private const val FRAME_START = 8

    // In seconds.
    private const val LONGEST_ANNOUNCEMENT = 5.0

    /** Leaves out the few seconds that some hosts end every episode with, unless there are ads beside them. */
    private const val SHORTEST_BREAK = 10.0
}
