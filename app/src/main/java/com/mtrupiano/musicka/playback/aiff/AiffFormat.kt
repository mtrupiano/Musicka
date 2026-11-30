package com.mtrupiano.musicka.playback.aiff

import kotlin.math.pow

/** Decoded AIFF/AIFF-C "COMM" chunk. */
data class AiffFormat(
    val channels: Int,
    val sampleFrames: Long,
    val bitsPerSample: Int,
    val sampleRate: Int,
    /** "NONE" (big-endian PCM), "sowt" (little-endian PCM), "fl32"/"FL32", "fl64"/"FL64". */
    val compression: String,
) {
    val bytesPerSample: Int get() = if (isFloat) (if (compression.equals("fl64", true)) 8 else 4) else (bitsPerSample + 7) / 8
    val bytesPerFrame: Int get() = channels * bytesPerSample
    val isFloat: Boolean get() = compression.equals("fl32", true) || compression.equals("fl64", true)
    val isLittleEndian: Boolean get() = compression == "sowt"
    val durationUs: Long get() = if (sampleRate > 0) sampleFrames * 1_000_000L / sampleRate else 0

    val isSupported: Boolean
        get() = channels in 1..8 && sampleRate in 1..MAX_SAMPLE_RATE && when {
            isFloat -> true
            compression == "NONE" || compression == "sowt" || compression == "twos" -> bitsPerSample in 1..32
            else -> false
        }

    companion object {
        const val MAX_SAMPLE_RATE = 768_000
        const val MIN_COMM_SIZE = 18L
        /** AIFF-C adds a compression ID and a Pascal-string name (max 255 chars). */
        const val MAX_COMM_SIZE = 300L

        /** Parses a COMM chunk body. [isAifc] adds the compression-type field. */
        fun parse(body: ByteArray, isAifc: Boolean): AiffFormat {
            require(body.size >= MIN_COMM_SIZE) { "COMM chunk too short: ${body.size}" }
            fun u16(i: Int) = ((body[i].toInt() and 0xFF) shl 8) or (body[i + 1].toInt() and 0xFF)
            fun u32(i: Int) = (u16(i).toLong() shl 16) or u16(i + 2).toLong()
            val compression = if (isAifc && body.size >= 22) String(body, 18, 4, Charsets.US_ASCII) else "NONE"
            return AiffFormat(
                channels = u16(0),
                sampleFrames = u32(2),
                bitsPerSample = u16(6),
                sampleRate = extended80ToDouble(body, 8).coerceIn(0.0, Int.MAX_VALUE.toDouble()).toInt(),
                compression = compression,
            )
        }

        /** IEEE 754 80-bit extended precision (big-endian) to double. */
        fun extended80ToDouble(b: ByteArray, off: Int): Double {
            val exponent = ((b[off].toInt() and 0x7F) shl 8) or (b[off + 1].toInt() and 0xFF)
            var mantissa = 0UL
            for (i in 0 until 8) mantissa = (mantissa shl 8) or (b[off + 2 + i].toUByte().toULong())
            if (exponent == 0 && mantissa == 0UL) return 0.0
            val sign = if (b[off].toInt() and 0x80 != 0) -1.0 else 1.0
            return sign * mantissa.toDouble() * 2.0.pow(exponent - 16383 - 63)
        }
    }
}
