package com.mtrupiano.musicka.ui

import android.net.Uri

object Routes {
    const val LIBRARY = "library"
    const val PLAYLISTS = "playlists"
    const val SEARCH = "search"
    const val SOURCES = "sources"
    const val SETTINGS = "settings"
    const val NOW_PLAYING = "now_playing"
    /** Optional argument of [ALBUM]: ID of the back stack entry whose album cover or row it was opened from. */
    const val ALBUM_ORIGIN = "from"
    const val ALBUM = "album/{album}/{albumArtist}?$ALBUM_ORIGIN={$ALBUM_ORIGIN}"
    const val ARTIST = "artist/{name}"
    const val ARTIST_TRACKS = "artist/{name}/tracks"
    const val FOLDER = "folder/{sourceId}/{folder}"
    const val PLAYLIST = "playlist/{id}"

    // Double-encode: navigation decodes path args once, and names can contain '/'.
    private fun enc(s: String) = Uri.encode(Uri.encode(s))

    fun album(album: String, albumArtist: String, origin: String? = null) =
        "album/${enc(album)}/${enc(albumArtist)}" + origin?.let { "?$ALBUM_ORIGIN=$it" }.orEmpty()
    fun artist(name: String) = "artist/${enc(name)}"
    fun artistTracks(name: String) = "artist/${enc(name)}/tracks"
    fun folder(sourceId: Long, folder: String) = "folder/$sourceId/${enc(folder)}"
    fun playlist(id: Long) = "playlist/$id"
}
