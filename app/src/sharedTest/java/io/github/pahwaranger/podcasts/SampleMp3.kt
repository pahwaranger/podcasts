package io.github.pahwaranger.podcasts

import java.io.ByteArrayOutputStream

/** Silent MP3s at 32 kbps, put together the way hosts add ads to an episode. */
object SampleMp3 {
    private const val FRAME_BYTES = 96
    private const val FRAME_MS = 24

    /** So many [seconds] of the show itself, or of what its host added. */
    class Piece(val seconds: Int, val show: Boolean)

    fun show(seconds: Int) = Piece(seconds, show = true)
    fun ads(seconds: Int) = Piece(seconds, show = false)

    fun bytes(seconds: Int) = seconds * 1_000 / FRAME_MS * FRAME_BYTES

    fun of(vararg pieces: Piece): ByteArray {
        val out = ByteArrayOutputStream()
        for (piece in pieces) repeat(bytes(piece.seconds) / FRAME_BYTES) { i -> out.write(frame(piece.show, first = i == 0)) }
        return out.toByteArray()
    }

    /** All but the first frame of a piece say that they borrow a byte from the one before, as encoders do. */
    private fun frame(show: Boolean, first: Boolean) = ByteArray(FRAME_BYTES).also {
        it[0] = 0xFF.toByte()
        it[1] = 0xFB.toByte()
        it[2] = 0x14 // 32 kbps at 48 kHz.
        it[3] = if (show) 4 else 0
        if (!first) it[5] = 0x80.toByte()
    }
}
