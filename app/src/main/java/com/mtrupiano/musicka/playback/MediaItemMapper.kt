package com.mtrupiano.musicka.playback

import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.mtrupiano.musicka.data.db.TrackEntity

object MediaItemMapper {
    const val EXTRA_SAMPLE_RATE = "musicka.sampleRate"
    const val EXTRA_BITS_PER_SAMPLE = "musicka.bitsPerSample"
    const val EXTRA_BITRATE = "musicka.bitrate"
    const val EXTRA_CONTAINER = "musicka.container"
    const val EXTRA_MIME = "musicka.mime"

    fun toMediaItem(track: TrackEntity): MediaItem {
        val uri = track.uri.toUri()
        val extras = Bundle().apply {
            track.sampleRate?.let { putInt(EXTRA_SAMPLE_RATE, it) }
            track.bitsPerSample?.let { putInt(EXTRA_BITS_PER_SAMPLE, it) }
            track.bitrate?.let { putInt(EXTRA_BITRATE, it) }
            putString(EXTRA_CONTAINER, track.container)
            putString(EXTRA_MIME, track.mimeType)
        }
        return MediaItem.Builder()
            .setMediaId(track.id.toString())
            .setUri(uri)
            // Survives the controller -> session hop, which strips localConfiguration.
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .setAlbumTitle(track.album)
                    .setAlbumArtist(track.albumArtist)
                    .setGenre(track.genre)
                    .setTrackNumber(track.trackNumber)
                    .setDiscNumber(track.discNumber)
                    .setRecordingYear(track.year)
                    .setDurationMs(track.durationMs.takeIf { it > 0 })
                    .setArtworkUri(track.artworkUri?.toUri())
                    .setIsPlayable(true)
                    .setIsBrowsable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .setExtras(extras)
                    .build()
            )
            .build()
    }
}
