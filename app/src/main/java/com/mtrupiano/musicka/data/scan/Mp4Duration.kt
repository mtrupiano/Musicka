package com.mtrupiano.musicka.data.scan

/**
 * Reads an MP4/M4A file's length from its headers, for files where MediaMetadataRetriever reports none.
 * Only box headers and the small header boxes are read, so it's cheap over SMB even when the `moov` box
 * sits after the audio data at the end of the file.
 */
object Mp4Duration {
    /** Returns [length] bytes at [position], or null if they can't be read. */
    fun interface Reader {
        fun read(position: Long, length: Int): ByteArray?
    }

    fun durationMs(size: Long, read: Reader): Long? {
        val moov = find(read, 0, size, "moov") ?: return null
        find(read, moov.first, moov.last, "mvhd")?.let { mvhd ->
            headerDurationMs(read, mvhd.first)?.let { return it }
        }
        // Some files leave the movie header's duration empty; use the longest track's media duration.
        var longest: Long? = null
        boxes(read, moov.first, moov.last) { type, trak ->
            if (type != "trak") return@boxes
            val mdia = find(read, trak.first, trak.last, "mdia") ?: return@boxes
            val mdhd = find(read, mdia.first, mdia.last, "mdhd") ?: return@boxes
            headerDurationMs(read, mdhd.first)?.let { ms -> if (ms > (longest ?: 0)) longest = ms }
        }
        return longest
    }

    /** Content range (start until end) of the first box of [type] directly inside [start, end). */
    private fun find(read: Reader, start: Long, end: Long, type: String): LongRange? {
        var found: LongRange? = null
        boxes(read, start, end) { t, content -> if (found == null && t == type) found = content }
        return found
    }

    /** Calls [visit] with each box's type and content range, where `last` is the exclusive end. */
    private inline fun boxes(read: Reader, start: Long, end: Long, visit: (String, LongRange) -> Unit) {
        var pos = start
        var count = 0
        while (pos + 8 <= end && count++ < MAX_BOXES) {
            val h = read.read(pos, 8) ?: return
            val type = String(h, 4, 4, Charsets.ISO_8859_1)
            var headerSize = 8L
            val boxSize = when (val small = u32(h, 0)) {
                0L -> end - pos // Runs to the end of its parent.
                1L -> {
                    headerSize = 16
                    u64(read.read(pos + 8, 8) ?: return, 0)
                }
                else -> small
            }
            if (boxSize < headerSize || pos + boxSize > end) return // Corrupt; stop rather than guess.
            visit(type, LongRange(pos + headerSize, pos + boxSize))
            pos += boxSize
        }
    }

    /** Duration from an `mvhd` or `mdhd` box, whose version 0 and 1 layouts differ only in field widths. */
    private fun headerDurationMs(read: Reader, content: Long): Long? {
        val version = (read.read(content, 1) ?: return null)[0].toInt()
        val (timescale, duration) = when (version) {
            0 -> {
                val b = read.read(content, 20) ?: return null
                u32(b, 12) to u32(b, 16).takeIf { it != 0xFFFFFFFFL }
            }
            1 -> {
                val b = read.read(content, 32) ?: return null
                u32(b, 20) to u64(b, 24).takeIf { it != -1L }
            }
            else -> return null
        }
        if (timescale <= 0 || duration == null || duration <= 0) return null
        return duration * 1000 / timescale
    }

    private fun u32(b: ByteArray, at: Int): Long =
        ((b[at].toLong() and 0xFF) shl 24) or ((b[at + 1].toLong() and 0xFF) shl 16) or
            ((b[at + 2].toLong() and 0xFF) shl 8) or (b[at + 3].toLong() and 0xFF)

    private fun u64(b: ByteArray, at: Int): Long = (u32(b, at) shl 32) or u32(b, at + 4)

    private const val MAX_BOXES = 10_000
}
