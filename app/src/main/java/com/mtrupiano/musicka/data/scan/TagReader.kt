package com.mtrupiano.musicka.data.scan

import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.ApicFrame
import androidx.media3.extractor.metadata.id3.Id3Decoder
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import com.mtrupiano.musicka.playback.aiff.AiffFormat

data class Tags(
    val title: String?,
    val artist: String?,
    val album: String?,
    val albumArtist: String?,
    val genre: String?,
    val year: Int?,
    val trackNumber: Int?,
    val discNumber: Int?,
    val durationMs: Long,
    val mimeType: String?,
    val sampleRate: Int?,
    val bitsPerSample: Int?,
    val bitrate: Int?,
    val picture: ByteArray?,
)

/** Reads tags and stream properties from any random-access source (local fd or SMB). */
object TagReader {

    fun read(source: MediaDataSource, fileName: String): Tags {
        return if (AudioFormats.extensionOf(fileName) in AudioFormats.AIFF_EXTENSIONS) {
            readAiff(source)
        } else {
            readWithRetriever(source, fileName)
        }
    }

    private fun readWithRetriever(source: MediaDataSource, fileName: String): Tags {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(source)
            fun s(key: Int) = mmr.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }
            return Tags(
                title = s(MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = s(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                album = s(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                albumArtist = s(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                genre = s(MediaMetadataRetriever.METADATA_KEY_GENRE),
                year = parseYear(s(MediaMetadataRetriever.METADATA_KEY_YEAR) ?: s(MediaMetadataRetriever.METADATA_KEY_DATE)),
                trackNumber = parseLeadingInt(s(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)),
                discNumber = parseLeadingInt(s(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)),
                durationMs = s(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }
                    // Android reports no length for many M4A files; read it from the file's own headers.
                    ?: mp4DurationMs(source, fileName)
                    ?: 0,
                mimeType = s(MediaMetadataRetriever.METADATA_KEY_MIMETYPE),
                sampleRate = s(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull(),
                bitsPerSample = s(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)?.toIntOrNull(),
                bitrate = s(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull(),
                picture = mmr.embeddedPicture,
            )
        } catch (_: Exception) {
            return EMPTY
        } finally {
            runCatching { mmr.release() }
        }
    }

    private fun mp4DurationMs(source: MediaDataSource, fileName: String): Long? {
        if (AudioFormats.extensionOf(fileName) !in AudioFormats.MP4_EXTENSIONS) return null
        return runCatching { Mp4Duration.durationMs(source.size) { pos, len -> source.readFully(pos, len) } }.getOrNull()
    }

    /** AIFF isn't supported by MediaMetadataRetriever: parse COMM ourselves and decode the embedded ID3 chunk. */
    @OptIn(UnstableApi::class)
    private fun readAiff(source: MediaDataSource): Tags {
        try {
            val header = source.readFully(0, 12) ?: return EMPTY
            if (String(header, 0, 4, Charsets.US_ASCII) != "FORM") return EMPTY
            val isAifc = String(header, 8, 4, Charsets.US_ASCII) == "AIFC"
            var pos = 12L
            var format: AiffFormat? = null
            var id3: ByteArray? = null
            val end = source.size
            while (pos + 8 <= end) {
                val ch = source.readFully(pos, 8) ?: break
                val id = String(ch, 0, 4, Charsets.US_ASCII)
                val size = ((ch[4].toLong() and 0xFF) shl 24) or ((ch[5].toLong() and 0xFF) shl 16) or
                    ((ch[6].toLong() and 0xFF) shl 8) or (ch[7].toLong() and 0xFF)
                when (id) {
                    "COMM" -> if (size in AiffFormat.MIN_COMM_SIZE..AiffFormat.MAX_COMM_SIZE) {
                        format = source.readFully(pos + 8, size.toInt())?.let { AiffFormat.parse(it, isAifc) }
                    }
                    "ID3 ", "id3 " -> if (size < 16_000_000) id3 = source.readFully(pos + 8, size.toInt())
                }
                pos += 8 + size + (size and 1)
            }
            var tags = EMPTY.copy(
                mimeType = "audio/x-aiff",
                durationMs = (format?.durationUs ?: 0) / 1000,
                sampleRate = format?.sampleRate,
                bitsPerSample = format?.bitsPerSample,
                bitrate = format?.let { it.sampleRate * it.channels * it.bitsPerSample },
            )
            val metadata = id3?.let { Id3Decoder().decode(it, it.size) } ?: return tags
            for (i in 0 until metadata.length()) {
                when (val entry = metadata.get(i)) {
                    is TextInformationFrame -> {
                        val v = entry.values.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                        tags = when (entry.id) {
                            "TIT2", "TT2" -> tags.copy(title = v)
                            "TPE1", "TP1" -> tags.copy(artist = v)
                            "TALB", "TAL" -> tags.copy(album = v)
                            "TPE2", "TP2" -> tags.copy(albumArtist = v)
                            "TCON", "TCO" -> tags.copy(genre = v)
                            "TRCK", "TRK" -> tags.copy(trackNumber = parseLeadingInt(v))
                            "TPOS", "TPA" -> tags.copy(discNumber = parseLeadingInt(v))
                            "TDRC", "TYER", "TYE", "TDOR" -> tags.copy(year = tags.year ?: parseYear(v))
                            else -> tags
                        }
                    }
                    is ApicFrame -> if (tags.picture == null || entry.pictureType == 3) tags = tags.copy(picture = entry.pictureData)
                }
            }
            return tags
        } catch (_: Exception) {
            return EMPTY
        }
    }

    fun parseLeadingInt(s: String?): Int? = s?.trim()?.takeWhile { it.isDigit() }?.toIntOrNull()?.takeIf { it > 0 }

    fun parseYear(s: String?): Int? = s?.let { Regex("(\\d{4})").find(it)?.value?.toIntOrNull() }?.takeIf { it in 1000..9999 }

    private val EMPTY = Tags(null, null, null, null, null, null, null, null, 0, null, null, null, null, null)
}
