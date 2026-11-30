package com.mtrupiano.musicka.data.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.security.MessageDigest

/** Persists extracted cover art as JPEG files, de-duplicated by content hash (one file per album, typically). */
class ArtworkStore(context: Context) {
    private val dir = File(context.filesDir, "artwork").apply { mkdirs() }

    /** Returns a file:// URI string for the stored image, or null if the bytes aren't a decodable image. */
    fun save(bytes: ByteArray): String? {
        val hash = MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }
        val file = File(dir, "$hash.jpg")
        if (file.exists()) return file.toURI().toString()

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= MAX_EDGE && bounds.outHeight / (sample * 2) >= MAX_EDGE) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        val tmp = File(dir, "$hash.tmp")
        tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bitmap.recycle()
        tmp.renameTo(file)
        return file.toURI().toString()
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    private companion object {
        const val MAX_EDGE = 1200
    }
}
