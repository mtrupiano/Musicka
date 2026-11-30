package com.mtrupiano.musicka.ui

import androidx.compose.runtime.staticCompositionLocalOf
import com.mtrupiano.musicka.data.db.TrackEntity

/** App-wide track operations, provided at the root so any list row can use them. */
interface TrackActions {
    fun play(tracks: List<TrackEntity>, startIndex: Int = 0, shuffle: Boolean = false)
    fun playNext(tracks: List<TrackEntity>)
    fun addToQueue(tracks: List<TrackEntity>)
    fun addToPlaylist(trackIds: List<Long>)
    fun openAlbum(album: String, albumArtist: String)
    fun openArtist(name: String)
}

val LocalTrackActions = staticCompositionLocalOf<TrackActions> { error("TrackActions not provided") }
