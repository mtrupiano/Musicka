package com.mtrupiano.musicka.playback.aiff

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.EOFException
import kotlin.math.min

class AiffExtractorTest {

    @Test
    fun decodes24BitBigEndianToLittleEndian() {
        // Two stereo frames: L=0x123456 R=0xABCDEF, L=0x000001 R=0xFFFFFF
        val pcm = byteArrayOf(0x12, 0x34, 0x56, 0xAB.toByte(), 0xCD.toByte(), 0xEF.toByte(), 0, 0, 1, -1, -1, -1)
        val out = extract(aiff(channels = 2, frames = 2, bits = 24, sampleRate = 96_000, ssnd = pcm))
        assertEquals(C.ENCODING_PCM_24BIT, out.format!!.pcmEncoding)
        assertEquals(96_000, out.format!!.sampleRate)
        val expected = byteArrayOf(0x56, 0x34, 0x12, 0xEF.toByte(), 0xCD.toByte(), 0xAB.toByte(), 1, 0, 0, -1, -1, -1)
        assertArrayEquals(expected, out.samples.toByteArray())
        assertEquals(2L * 1_000_000 / 96_000, out.seekMap!!.durationUs)
    }

    @Test
    fun rejectsHugeCommChunkWithoutAllocating() {
        val bytes = header(30) + "COMM".toByteArray() + u32(0x7FFFFFF0) + ByteArray(18)
        assertParserException(bytes)
    }

    @Test
    fun rejectsAbsurdSampleRate() {
        // Exponent near max: ~1e300 Hz. Must not size buffers from it.
        val ext = byteArrayOf(0x43, 0xFE.toByte()) + ByteArray(8) { -1 }
        assertParserException(aiff(channels = 2, frames = 10, bits = 16, sampleRateExt = ext, ssnd = ByteArray(40)))
    }

    @Test
    fun rejectsSsndOffsetBeyondChunk() {
        val comm = commBody(2, 10, 16, ext80(44_100))
        val bytes = header(4 + 8 + 18 + 8 + 8) + "COMM".toByteArray() + u32(18) + comm +
            "SSND".toByteArray() + u32(8) + u32(0xFFFFFFF0L) + u32(0)
        assertParserException(bytes)
    }

    @Test
    fun skipsUnknownChunksLargerThanIntMax() {
        // An unknown chunk claiming 3 GB must be skipped with Long arithmetic, ending in EOF, not a negative skip.
        val bytes = header(100) + "JUNK".toByteArray() + u32(0xC0000000L) + ByteArray(16)
        try {
            extract(bytes)
            fail("expected EOF")
        } catch (_: EOFException) {
        }
    }

    // ---- helpers ----

    private fun assertParserException(bytes: ByteArray) {
        try {
            extract(bytes)
            fail("expected ParserException")
        } catch (_: ParserException) {
        }
    }

    private class Output : ExtractorOutput, TrackOutput {
        var format: Format? = null
        var seekMap: SeekMap? = null
        val samples = ByteArrayOutputStream()
        override fun track(id: Int, type: Int): TrackOutput = this
        override fun endTracks() = Unit
        override fun seekMap(seekMap: SeekMap) { this.seekMap = seekMap }
        override fun format(format: Format) { this.format = format }
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val buf = ByteArray(length)
            val n = input.read(buf, 0, length)
            if (n > 0) samples.write(buf, 0, n)
            return n
        }
        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            val buf = ByteArray(length)
            data.readBytes(buf, 0, length)
            samples.write(buf)
        }
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) = Unit
    }

    private fun extract(bytes: ByteArray): Output {
        val extractor = AiffExtractor()
        val input = ByteInput(bytes)
        assertTrue(extractor.sniff(input))
        input.resetPeekPosition()
        val out = Output()
        extractor.init(out)
        val holder = PositionHolder()
        var guard = 0
        while (true) {
            when (extractor.read(input, holder)) {
                Extractor.RESULT_END_OF_INPUT -> return out
                Extractor.RESULT_SEEK -> input.position = holder.position.toInt()
            }
            check(++guard < 10_000) { "extractor did not terminate" }
        }
    }

    private fun header(formSize: Long) = "FORM".toByteArray() + u32(formSize) + "AIFF".toByteArray()

    private fun aiff(channels: Int, frames: Int, bits: Int, sampleRate: Int = 44_100, sampleRateExt: ByteArray = ext80(sampleRate), ssnd: ByteArray): ByteArray {
        val comm = commBody(channels, frames, bits, sampleRateExt)
        val ssndChunk = "SSND".toByteArray() + u32(8L + ssnd.size) + u32(0) + u32(0) + ssnd
        return header(4L + 8 + comm.size + ssndChunk.size) + "COMM".toByteArray() + u32(comm.size.toLong()) + comm + ssndChunk
    }

    private fun commBody(channels: Int, frames: Int, bits: Int, ext: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        DataOutputStream(bos).apply { writeShort(channels); writeInt(frames); writeShort(bits); write(ext) }
        return bos.toByteArray()
    }

    private fun u32(v: Long) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())

    /** Integer sample rate as IEEE 80-bit extended. */
    private fun ext80(rate: Int): ByteArray {
        val exp = 16383 + 31 - Integer.numberOfLeadingZeros(rate)
        val mantissa = rate.toLong() shl (Integer.numberOfLeadingZeros(rate) + 32)
        return byteArrayOf((exp shr 8).toByte(), exp.toByte()) + ByteArray(8) { i -> (mantissa shr (56 - 8 * i)).toByte() }
    }

    /** Minimal in-memory ExtractorInput. */
    private class ByteInput(private val data: ByteArray) : ExtractorInput {
        var position = 0
        private var peek = 0

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position >= data.size) return C.RESULT_END_OF_INPUT
            val n = min(length, data.size - position)
            System.arraycopy(data, position, buffer, offset, n)
            position += n; peek = position
            return n
        }
        override fun readFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            if (position + length > data.size) { if (allowEndOfInput && position == data.size) return false; throw EOFException() }
            System.arraycopy(data, position, target, offset, length); position += length; peek = position; return true
        }
        override fun readFully(target: ByteArray, offset: Int, length: Int) { readFully(target, offset, length, false) }
        override fun skip(length: Int): Int { val n = min(length, data.size - position); position += n; peek = position; return if (n == 0) C.RESULT_END_OF_INPUT else n }
        override fun skipFully(length: Int, allowEndOfInput: Boolean): Boolean {
            require(length >= 0) { "negative skip $length" }
            if (position.toLong() + length > data.size) throw EOFException()
            position += length; peek = position; return true
        }
        override fun skipFully(length: Int) { skipFully(length, false) }
        override fun peek(target: ByteArray, offset: Int, length: Int): Int { val n = min(length, data.size - peek); if (n <= 0) return C.RESULT_END_OF_INPUT; System.arraycopy(data, peek, target, offset, n); peek += n; return n }
        override fun peekFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            if (peek + length > data.size) { if (allowEndOfInput) return false; throw EOFException() }
            System.arraycopy(data, peek, target, offset, length); peek += length; return true
        }
        override fun peekFully(target: ByteArray, offset: Int, length: Int) { peekFully(target, offset, length, false) }
        override fun advancePeekPosition(length: Int, allowEndOfInput: Boolean): Boolean { peek += length; return true }
        override fun advancePeekPosition(length: Int) { peek += length }
        override fun resetPeekPosition() { peek = position }
        override fun getPeekPosition(): Long = peek.toLong()
        override fun getPosition(): Long = position.toLong()
        override fun getLength(): Long = data.size.toLong()
        override fun <E : Throwable> setRetryPosition(position: Long, e: E): Nothing = throw e
    }
}
