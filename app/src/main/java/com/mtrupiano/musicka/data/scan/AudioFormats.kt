package com.mtrupiano.musicka.data.scan

import java.util.Locale

object AudioFormats {
    /**
     * Extensions that Media3 (plus the FFmpeg decoder and our AIFF extractor) can demux and decode.
     * Files with other extensions are not indexed.
     */
    val PLAYABLE_EXTENSIONS = setOf(
        "mp3", "mp2", "m4a", "m4b", "mp4", "aac", "adts", "3gp",
        "flac", "ogg", "oga", "opus",
        "wav", "wave", "aif", "aiff", "aifc",
        "mka", "webm", "weba",
        "amr", "ac3", "ec3", "eac3", "ac4",
    )

    /** Recognised but not playable by the current engine. Listed in Settings so users know why they're missing. */
    val UNSUPPORTED_EXTENSIONS = setOf("ape", "wv", "dsf", "dff", "wma", "mpc", "tta")

    val AIFF_EXTENSIONS = setOf("aif", "aiff", "aifc")

    val MP4_EXTENSIONS = setOf("m4a", "m4b", "mp4", "3gp")

    val COVER_FILE_NAMES = listOf(
        "cover.jpg", "cover.jpeg", "cover.png", "folder.jpg", "folder.jpeg", "folder.png",
        "front.jpg", "front.jpeg", "front.png", "album.jpg", "album.png", "albumart.jpg",
    )

    fun extensionOf(fileName: String): String = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)

    fun isPlayable(fileName: String): Boolean = extensionOf(fileName) in PLAYABLE_EXTENSIONS

    fun coverRank(fileName: String): Int = COVER_FILE_NAMES.indexOf(fileName.lowercase(Locale.ROOT))

    fun codecLabel(container: String?, mimeType: String?): String {
        val mime = mimeType?.lowercase(Locale.ROOT).orEmpty()
        return when {
            mime.contains("flac") || container == "flac" -> "FLAC"
            mime.contains("alac") -> "ALAC"
            mime.contains("opus") || container == "opus" -> "Opus"
            mime.contains("vorbis") || container in setOf("ogg", "oga") -> "Vorbis"
            mime.contains("mpeg") && (container == "mp3" || mime.endsWith("mpeg")) -> "MP3"
            container in setOf("wav", "wave") -> "WAV"
            container in AIFF_EXTENSIONS -> "AIFF"
            container in setOf("m4a", "m4b", "mp4", "aac", "adts", "3gp") -> "AAC"
            container != null -> container.uppercase(Locale.ROOT)
            else -> "Audio"
        }
    }

    /** e.g. "FLAC · 24-bit · 96 kHz · 2,345 kbps" */
    fun describe(
        container: String?,
        mimeType: String?,
        sampleRate: Int?,
        bitsPerSample: Int?,
        bitrate: Int?,
    ): String = buildList {
        add(codecLabel(container, mimeType))
        bitsPerSample?.takeIf { it > 0 }?.let { add("$it-bit") }
        sampleRate?.takeIf { it > 0 }?.let { add(formatSampleRate(it)) }
        bitrate?.takeIf { it > 0 }?.let { add(String.format(Locale.getDefault(), "%,d kbps", it / 1000)) }
    }.joinToString(" · ")

    fun formatSampleRate(hz: Int): String =
        if (hz % 1000 == 0) "${hz / 1000} kHz" else String.format(Locale.US, "%.1f kHz", hz / 1000.0)

    fun isHiRes(sampleRate: Int?, bitsPerSample: Int?): Boolean =
        (bitsPerSample ?: 0) > 16 || (sampleRate ?: 0) > 48_000
}
