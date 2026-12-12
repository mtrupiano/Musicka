package com.mtrupiano.musicka.data.smb

import android.media.MediaDataSource
import com.hierynomus.smbj.share.File

/** Random-access adapter so [android.media.MediaMetadataRetriever] can read tags straight off a share. */
class SmbMediaDataSource(private val file: File) : MediaDataSource() {
    private val size = file.fileInformation.standardInformation.endOfFile

    /**
     * The first read error, if any. MediaMetadataRetriever swallows errors from [readAt] and just reports
     * no tags, so callers check this to tell a dropped connection apart from an untagged file.
     */
    @Volatile var failure: Exception? = null
        private set

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= this.size) return -1
        if (size == 0) return 0
        val read = try {
            file.read(buffer, position, offset, size)
        } catch (e: Exception) {
            if (failure == null) failure = e
            throw e
        }
        return if (read <= 0) -1 else read
    }

    override fun getSize(): Long = size

    override fun close() {
        runCatching { file.close() }
    }
}
