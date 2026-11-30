package com.mtrupiano.musicka.data.scan

import android.media.MediaDataSource
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.nio.ByteBuffer

/** Positional-read [MediaDataSource] over a file descriptor (SAF / MediaStore content URIs). */
class FdMediaDataSource(private val pfd: ParcelFileDescriptor) : MediaDataSource() {
    private val stream = FileInputStream(pfd.fileDescriptor)
    private val channel = stream.channel
    private val size = channel.size()

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= this.size) return -1
        if (size == 0) return 0
        val n = channel.read(ByteBuffer.wrap(buffer, offset, size), position)
        return if (n <= 0) -1 else n
    }

    override fun getSize(): Long = size

    override fun close() {
        runCatching { channel.close() }
        runCatching { stream.close() }
        runCatching { pfd.close() }
    }
}

fun MediaDataSource.readFully(position: Long, length: Int): ByteArray? {
    val out = ByteArray(length)
    var done = 0
    while (done < length) {
        val n = readAt(position + done, out, done, length - done)
        if (n <= 0) return null
        done += n
    }
    return out
}
