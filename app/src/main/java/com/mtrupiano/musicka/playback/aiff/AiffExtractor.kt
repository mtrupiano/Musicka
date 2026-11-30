package com.mtrupiano.musicka.playback.aiff

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import kotlin.math.min

/**
 * Media3 extractor for AIFF / AIFF-C (uncompressed PCM, "sowt", and 32/64-bit float).
 *
 * Media3 has no AIFF support. Samples are converted to the little-endian PCM encodings that
 * AudioTrack accepts, keeping their full bit depth: 24-bit in stays 24-bit out, and 64-bit float
 * becomes 32-bit float.
 */
@UnstableApi
class AiffExtractor : Extractor {

    private lateinit var extractorOutput: ExtractorOutput
    private lateinit var trackOutput: TrackOutput

    private var format: AiffFormat? = null
    private var dataStart = 0L
    private var dataEnd = 0L
    private var outputBytesPerSample = 0

    private var chunkBuffer = ByteArray(0)
    private var chunkFilled = 0
    private var chunkStartPosition = C.INDEX_UNSET.toLong()
    private val scratch = ParsableByteArray()

    override fun sniff(input: ExtractorInput): Boolean {
        val header = ByteArray(12)
        if (!input.peekFully(header, 0, 12, /* allowEndOfInput = */ true)) return false
        val form = String(header, 0, 4, Charsets.US_ASCII)
        val type = String(header, 8, 4, Charsets.US_ASCII)
        return form == "FORM" && (type == "AIFF" || type == "AIFC")
    }

    override fun init(output: ExtractorOutput) {
        extractorOutput = output
        trackOutput = output.track(0, C.TRACK_TYPE_AUDIO)
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        val fmt = format ?: run {
            if (input.position != 0L) {
                seekPosition.position = 0
                return Extractor.RESULT_SEEK
            }
            parseHeader(input)
        }

        if (input.position >= dataEnd && chunkFilled == 0) return Extractor.RESULT_END_OF_INPUT

        if (chunkFilled == 0) chunkStartPosition = input.position
        val wanted = min(chunkBuffer.size.toLong(), dataEnd - chunkStartPosition).toInt()
        val n = input.read(chunkBuffer, chunkFilled, wanted - chunkFilled)
        if (n == C.RESULT_END_OF_INPUT) {
            flushChunk(fmt, chunkFilled - chunkFilled % fmt.bytesPerFrame)
            return Extractor.RESULT_END_OF_INPUT
        }
        chunkFilled += n
        if (chunkFilled >= wanted) flushChunk(fmt, chunkFilled - chunkFilled % fmt.bytesPerFrame)
        return Extractor.RESULT_CONTINUE
    }

    private fun parseHeader(input: ExtractorInput): AiffFormat {
        val header = ByteArray(12)
        input.readFully(header, 0, 12)
        val isAifc = String(header, 8, 4, Charsets.US_ASCII) == "AIFC"
        var fmt: AiffFormat? = null
        val chunkHeader = ByteArray(8)
        while (true) {
            input.readFully(chunkHeader, 0, 8)
            val id = String(chunkHeader, 0, 4, Charsets.US_ASCII)
            val size = ((chunkHeader[4].toLong() and 0xFF) shl 24) or ((chunkHeader[5].toLong() and 0xFF) shl 16) or
                ((chunkHeader[6].toLong() and 0xFF) shl 8) or (chunkHeader[7].toLong() and 0xFF)
            when (id) {
                "COMM" -> {
                    if (size !in AiffFormat.MIN_COMM_SIZE..AiffFormat.MAX_COMM_SIZE) {
                        throw ParserException.createForMalformedContainer("Bad COMM chunk size $size", null)
                    }
                    val body = ByteArray(size.toInt())
                    input.readFully(body, 0, body.size)
                    if (size % 2 == 1L) input.skipFully(1)
                    fmt = AiffFormat.parse(body, isAifc)
                }
                "SSND" -> {
                    val f = fmt ?: throw ParserException.createForMalformedContainer("SSND before COMM", null)
                    if (!f.isSupported) throw ParserException.createForUnsupportedContainerFeature("AIFF format ${f.compression} ${f.bitsPerSample}-bit ${f.sampleRate} Hz ${f.channels}ch")
                    if (size < 8) throw ParserException.createForMalformedContainer("Bad SSND chunk size $size", null)
                    val ssnd = ByteArray(8)
                    input.readFully(ssnd, 0, 8)
                    val offset = ((ssnd[0].toLong() and 0xFF) shl 24) or ((ssnd[1].toLong() and 0xFF) shl 16) or
                        ((ssnd[2].toLong() and 0xFF) shl 8) or (ssnd[3].toLong() and 0xFF)
                    if (offset > size - 8) throw ParserException.createForMalformedContainer("SSND offset $offset beyond chunk", null)
                    skipLong(input, offset)
                    dataStart = input.position
                    val declaredEnd = dataStart + size - 8 - offset
                    val framesEnd = dataStart + f.sampleFrames * f.bytesPerFrame
                    dataEnd = if (input.length != C.LENGTH_UNSET.toLong()) min(min(declaredEnd, framesEnd), input.length) else min(declaredEnd, framesEnd)
                    publishFormat(f)
                    format = f
                    return f
                }
                else -> skipLong(input, size + (size and 1))
            }
        }
    }

    /** Chunk sizes are unsigned 32-bit, so they can exceed Int.MAX_VALUE. */
    private fun skipLong(input: ExtractorInput, bytes: Long) {
        var remaining = bytes
        while (remaining > 0) {
            val n = min(remaining, (1 shl 30).toLong()).toInt()
            input.skipFully(n)
            remaining -= n
        }
    }

    private fun publishFormat(f: AiffFormat) {
        val (encoding, outBytes) = when {
            f.isFloat -> C.ENCODING_PCM_FLOAT to 4
            f.bytesPerSample == 1 -> C.ENCODING_PCM_8BIT to 1
            f.bytesPerSample == 2 -> C.ENCODING_PCM_16BIT to 2
            f.bytesPerSample == 3 -> C.ENCODING_PCM_24BIT to 3
            else -> C.ENCODING_PCM_32BIT to 4
        }
        outputBytesPerSample = outBytes
        // ~100 ms of audio per sample buffer.
        val framesPerChunk = maxOf(1, f.sampleRate / 10)
        chunkBuffer = ByteArray(framesPerChunk * f.bytesPerFrame)
        val outputChunkSize = framesPerChunk * f.channels * outBytes
        val bitrate = f.sampleRate * f.channels * f.bytesPerSample * 8
        trackOutput.format(
            Format.Builder()
                .setSampleMimeType(MimeTypes.AUDIO_RAW)
                .setContainerMimeType("audio/x-aiff")
                .setPcmEncoding(encoding)
                .setChannelCount(f.channels)
                .setSampleRate(f.sampleRate)
                .setAverageBitrate(bitrate)
                .setPeakBitrate(bitrate)
                .setMaxInputSize(outputChunkSize)
                .build()
        )
        extractorOutput.seekMap(AiffSeekMap(f, dataStart, dataEnd))
        extractorOutput.endTracks()
    }

    /** Converts [length] bytes of buffered AIFF frames to little-endian PCM and emits them as one sample. */
    private fun flushChunk(f: AiffFormat, length: Int) {
        if (length <= 0) {
            chunkFilled = 0
            return
        }
        val samples = length / f.bytesPerSample
        val out = ByteArray(samples * outputBytesPerSample)
        val inBytes = f.bytesPerSample
        var o = 0
        var i = 0
        while (i < length) {
            when {
                f.isFloat && inBytes == 8 -> {
                    var bits = 0L
                    for (k in 0 until 8) bits = (bits shl 8) or (chunkBuffer[i + k].toLong() and 0xFF)
                    val v = java.lang.Float.floatToRawIntBits(java.lang.Double.longBitsToDouble(bits).toFloat())
                    out[o] = v.toByte(); out[o + 1] = (v shr 8).toByte(); out[o + 2] = (v shr 16).toByte(); out[o + 3] = (v shr 24).toByte()
                }
                f.isLittleEndian -> System.arraycopy(chunkBuffer, i, out, o, inBytes)
                inBytes == 1 -> out[o] = (chunkBuffer[i].toInt() + 128).toByte() // signed -> unsigned 8-bit
                else -> for (k in 0 until inBytes) out[o + k] = chunkBuffer[i + inBytes - 1 - k]
            }
            i += inBytes
            o += outputBytesPerSample
        }
        val frameIndex = (chunkStartPosition - dataStart) / f.bytesPerFrame
        val timeUs = frameIndex * 1_000_000L / f.sampleRate
        scratch.reset(out)
        trackOutput.sampleData(scratch, out.size)
        trackOutput.sampleMetadata(timeUs, C.BUFFER_FLAG_KEY_FRAME, out.size, 0, null)

        // Keep any partial trailing frame for the next read.
        val leftover = chunkFilled - length
        if (leftover > 0) System.arraycopy(chunkBuffer, length, chunkBuffer, 0, leftover)
        chunkStartPosition += length
        chunkFilled = leftover
    }

    override fun seek(position: Long, timeUs: Long) {
        chunkFilled = 0
        chunkStartPosition = position
    }

    override fun release() = Unit

    private class AiffSeekMap(
        private val f: AiffFormat,
        private val dataStart: Long,
        private val dataEnd: Long,
    ) : SeekMap {
        override fun isSeekable() = true
        override fun getDurationUs() = (dataEnd - dataStart) / f.bytesPerFrame * 1_000_000L / f.sampleRate
        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
            val totalFrames = (dataEnd - dataStart) / f.bytesPerFrame
            val frame = (timeUs * f.sampleRate / 1_000_000L).coerceIn(0, maxOf(0, totalFrames - 1))
            return SeekMap.SeekPoints(SeekPoint(frame * 1_000_000L / f.sampleRate, dataStart + frame * f.bytesPerFrame))
        }
    }
}
