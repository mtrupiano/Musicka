package com.mtrupiano.musicka.data.smb

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import com.hierynomus.smbj.share.File
import java.io.IOException
import kotlin.math.min

/**
 * Media3 [DataSource] that streams smb:// URIs with a read-ahead buffer so ExoPlayer's many small
 * reads turn into a few large SMB READ requests.
 */
@UnstableApi
class SmbDataSource(
    private val manager: SmbConnectionManager,
) : BaseDataSource(/* isNetwork = */ true) {

    private var uri: Uri? = null
    private var file: File? = null
    private var position = 0L
    private var bytesRemaining = 0L
    private var opened = false

    private val buffer = ByteArray(READ_AHEAD_BYTES)
    private var bufferStart = 0L
    private var bufferLength = 0

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val location = SmbLocation.parse(dataSpec.uri)
        val f = try {
            manager.openRead(location)
        } catch (e: IOException) {
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        }
        file = f
        val size = f.fileInformation.standardInformation.endOfFile
        if (dataSpec.position > size) {
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        position = dataSpec.position
        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            min(dataSpec.length, size - position)
        } else {
            size - position
        }
        bufferLength = 0
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val f = file ?: throw IOException("SmbDataSource not open")

        if (position < bufferStart || position >= bufferStart + bufferLength) {
            val read = try {
                f.read(buffer, position, 0, buffer.size)
            } catch (e: Exception) {
                throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
            }
            if (read <= 0) return C.RESULT_END_OF_INPUT
            bufferStart = position
            bufferLength = read
        }
        val available = (bufferStart + bufferLength - position).toInt()
        val toCopy = min(min(length.toLong(), bytesRemaining), available.toLong()).toInt()
        System.arraycopy(buffer, (position - bufferStart).toInt(), target, offset, toCopy)
        position += toCopy
        bytesRemaining -= toCopy
        bytesTransferred(toCopy)
        return toCopy
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        try {
            file?.close()
        } catch (_: Exception) {
        } finally {
            file = null
            uri = null
            bufferLength = 0
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    /**
     * Base factory for [androidx.media3.datasource.DefaultDataSource]: DefaultDataSource itself
     * handles file://, content:// and asset URIs, and hands every other scheme to this factory.
     */
    class Factory(private val manager: SmbConnectionManager) : DataSource.Factory {
        private val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)

        override fun createDataSource(): DataSource = SchemeRouter(SmbDataSource(manager), http.createDataSource())
    }

    private class SchemeRouter(
        private val smb: SmbDataSource,
        private val other: DataSource,
    ) : DataSource by other {
        private var active: DataSource? = null

        override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
            smb.addTransferListener(transferListener)
            other.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val source = if (dataSpec.uri.scheme.equals(SmbLocation.SCHEME, true)) smb else other
            active = source
            return source.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            (active ?: throw IOException("Not open")).read(buffer, offset, length)

        override fun getUri(): Uri? = active?.uri

        override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()

        override fun close() {
            try {
                active?.close()
            } finally {
                active = null
            }
        }
    }

    companion object {
        private const val READ_AHEAD_BYTES = 512 * 1024
    }
}
