package com.mtrupiano.musicka.data.smb

import android.media.MediaDataSource
import com.hierynomus.smbj.share.File

/** Random-access adapter so [android.media.MediaMetadataRetriever] can read tags straight off a share. */
class SmbMediaDataSource(private val file: File) : MediaDataSource() {
    private val size = file.fileInformation.standardInformation.endOfFile

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= this.size) return -1
        if (size == 0) return 0
        val read = file.read(buffer, position, offset, size)
        return if (read <= 0) -1 else read
    }

    override fun getSize(): Long = size

    override fun close() {
        runCatching { file.close() }
    }
}
