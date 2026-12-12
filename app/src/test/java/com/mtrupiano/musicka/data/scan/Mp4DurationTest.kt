package com.mtrupiano.musicka.data.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

class Mp4DurationTest {
    private fun box(type: String, vararg children: ByteArray): ByteArray {
        val body = children.fold(ByteArray(0)) { acc, c -> acc + c }
        return ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(type.toByteArray(Charsets.ISO_8859_1)).put(body).array()
    }

    private fun largeBox(type: String, body: ByteArray): ByteArray =
        ByteBuffer.allocate(16 + body.size).putInt(1).put(type.toByteArray(Charsets.ISO_8859_1)).putLong(16L + body.size).put(body).array()

    /** mvhd/mdhd body: version, flags, creation, modification, timescale, duration (then padding). */
    private fun header(type: String, timescale: Int, duration: Long, version: Int = 0): ByteArray {
        val b = ByteBuffer.allocate(if (version == 0) 100 else 112)
        b.put(version.toByte()).put(ByteArray(3))
        if (version == 0) b.putInt(0).putInt(0).putInt(timescale).putInt(duration.toInt())
        else b.putLong(0).putLong(0).putInt(timescale).putLong(duration)
        return box(type, b.array())
    }

    private fun duration(vararg top: ByteArray): Long? {
        val file = ByteArrayOutputStream().apply { top.forEach { write(it) } }.toByteArray()
        return Mp4Duration.durationMs(file.size.toLong()) { pos, len ->
            if (pos < 0 || pos + len > file.size) null else file.copyOfRange(pos.toInt(), pos.toInt() + len)
        }
    }

    private val ftyp = box("ftyp", "M4A \u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1))
    private val mdat = box("mdat", ByteArray(5_000))

    @Test
    fun readsMovieHeader() {
        assertEquals(245_000L, duration(ftyp, box("moov", header("mvhd", 44_100, 245L * 44_100)), mdat))
    }

    @Test
    fun findsMoovAfterTheAudioData() {
        assertEquals(180_500L, duration(ftyp, mdat, box("moov", header("mvhd", 1_000, 180_500))))
    }

    @Test
    fun readsVersion1HeadersAndLargeBoxes() {
        assertEquals(3_600_000L, duration(ftyp, largeBox("mdat", ByteArray(64)), box("moov", header("mvhd", 48_000, 3_600L * 48_000, version = 1))))
    }

    @Test
    fun fallsBackToLongestTrackWhenMovieDurationIsEmpty() {
        val trak = { ms: Long -> box("trak", box("tkhd", ByteArray(84)), box("mdia", header("mdhd", 1_000, ms))) }
        assertEquals(200_000L, duration(ftyp, box("moov", header("mvhd", 1_000, 0), trak(120_000), trak(200_000)), mdat))
    }

    @Test
    fun missingOrCorruptHeadersGiveNull() {
        assertNull(duration(ftyp, mdat))
        assertNull(duration(ByteArray(3)))
        // A box claiming to be larger than the file.
        assertNull(duration(ByteBuffer.allocate(16).putInt(1_000).put("moov".toByteArray()).putLong(0).array()))
    }
}
