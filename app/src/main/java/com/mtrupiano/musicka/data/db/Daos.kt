package com.mtrupiano.musicka.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SourceDao {
    @Query("SELECT * FROM sources ORDER BY type, name COLLATE NOCASE")
    fun observeAll(): Flow<List<SourceEntity>>

    @Query("SELECT * FROM sources ORDER BY type, name COLLATE NOCASE")
    suspend fun getAll(): List<SourceEntity>

    @Query("SELECT * FROM sources WHERE id = :id")
    suspend fun get(id: Long): SourceEntity?

    @Query("SELECT * FROM sources WHERE type = 'SMB'")
    suspend fun getSmbSources(): List<SourceEntity>

    @Insert
    suspend fun insert(source: SourceEntity): Long

    @Update
    suspend fun update(source: SourceEntity)

    @Delete
    suspend fun delete(source: SourceEntity)

    @Query("SELECT * FROM trusted_networks ORDER BY addedAt")
    fun observeTrustedNetworks(): Flow<List<TrustedNetworkEntity>>

    @Query("SELECT * FROM trusted_networks WHERE sourceId = :sourceId ORDER BY addedAt")
    suspend fun trustedNetworks(sourceId: Long): List<TrustedNetworkEntity>

    /** Re-trusting a network keeps its original position but refreshes its label. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTrustedNetwork(network: TrustedNetworkEntity): Long

    @Query("UPDATE trusted_networks SET label = :label WHERE sourceId = :sourceId AND networkId = :networkId")
    suspend fun relabelTrustedNetwork(sourceId: Long, networkId: String, label: String)

    @Query("DELETE FROM trusted_networks WHERE sourceId = :sourceId AND networkId = :networkId")
    suspend fun deleteTrustedNetwork(sourceId: Long, networkId: String)

    @Query("DELETE FROM trusted_networks WHERE sourceId = :sourceId AND networkId LIKE :prefix || '%'")
    suspend fun deleteTrustedNetworksWithPrefix(sourceId: Long, prefix: String)

    @Query("UPDATE sources SET authRejected = :rejected WHERE id = :id")
    suspend fun setAuthRejected(id: Long, rejected: Boolean)

    @Query("UPDATE sources SET lastScanAt = :at, lastScanError = :error, trackCount = (SELECT COUNT(*) FROM tracks WHERE sourceId = :id) WHERE id = :id")
    suspend fun markScanned(id: Long, at: Long, error: String?)
}

@Dao
interface TrackDao {
    @Query("SELECT * FROM tracks ORDER BY title COLLATE NOCASE")
    fun observeByTitle(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks ORDER BY artist COLLATE NOCASE, album COLLATE NOCASE, discNumber, trackNumber")
    fun observeByArtist(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks ORDER BY album COLLATE NOCASE, discNumber, trackNumber")
    fun observeByAlbum(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks ORDER BY dateAdded DESC")
    fun observeByDateAdded(): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT album, albumArtist, MAX(artworkUri) AS artworkUri, MAX(year) AS year,
               COUNT(*) AS trackCount, SUM(durationMs) AS durationMs
        FROM tracks GROUP BY album, albumArtist
        ORDER BY album COLLATE NOCASE, albumArtist COLLATE NOCASE
        """
    )
    fun observeAlbums(): Flow<List<AlbumSummary>>

    @Query(
        """
        SELECT albumArtist AS name, COUNT(DISTINCT album) AS albumCount, COUNT(*) AS trackCount,
               MAX(artworkUri) AS artworkUri
        FROM tracks GROUP BY albumArtist ORDER BY albumArtist COLLATE NOCASE
        """
    )
    fun observeArtists(): Flow<List<ArtistSummary>>

    @Query(
        """
        SELECT t.sourceId AS sourceId, s.name AS sourceName, t.folder AS folder, COUNT(*) AS trackCount
        FROM tracks t JOIN sources s ON s.id = t.sourceId
        GROUP BY t.sourceId, t.folder ORDER BY s.name COLLATE NOCASE, t.folder COLLATE NOCASE
        """
    )
    fun observeFolders(): Flow<List<FolderSummary>>

    @Query("SELECT * FROM tracks WHERE album = :album AND albumArtist = :albumArtist ORDER BY discNumber, trackNumber, fileName")
    fun observeAlbumTracks(album: String, albumArtist: String): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT album, albumArtist, MAX(artworkUri) AS artworkUri, MAX(year) AS year,
               COUNT(*) AS trackCount, SUM(durationMs) AS durationMs
        FROM tracks WHERE albumArtist = :artist GROUP BY album, albumArtist ORDER BY year, album COLLATE NOCASE
        """
    )
    fun observeArtistAlbums(artist: String): Flow<List<AlbumSummary>>

    @Query("SELECT * FROM tracks WHERE albumArtist = :artist OR artist = :artist ORDER BY year, album COLLATE NOCASE, discNumber, trackNumber")
    fun observeArtistTracks(artist: String): Flow<List<TrackEntity>>

    /** The artist's album if it holds every track of theirs, or null if they have others, including as a guest. */
    @Query(
        """
        SELECT CASE WHEN COUNT(DISTINCT albumArtist || char(1) || album) = 1 AND MIN(albumArtist) = :artist THEN MIN(album) END
        FROM tracks WHERE albumArtist = :artist OR artist = :artist
        """
    )
    suspend fun onlyAlbumOf(artist: String): String?

    @Query("SELECT * FROM tracks WHERE sourceId = :sourceId AND folder = :folder ORDER BY discNumber, trackNumber, fileName")
    fun observeFolderTracks(sourceId: Long, folder: String): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT * FROM tracks
        WHERE title LIKE '%' || :q || '%' OR artist LIKE '%' || :q || '%'
           OR album LIKE '%' || :q || '%' OR albumArtist LIKE '%' || :q || '%'
        ORDER BY title COLLATE NOCASE LIMIT 300
        """
    )
    fun search(q: String): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun get(id: Long): TrackEntity?

    @Query("SELECT * FROM tracks WHERE id = :id")
    fun observe(id: Long): Flow<TrackEntity?>

    // A readable file always has a duration, even with no tags, so a missing one is worth retrying.
    // An Album Artist with no Artist was saved before the artist fell back to it ('Unknown artist' is
    // UNKNOWN_ARTIST); re-reading fixes it once, after which the condition no longer holds.
    @Query(
        """
        SELECT id, uri, sizeBytes, lastModified, dateAdded,
               (durationMs = 0 OR (artist = 'Unknown artist' AND albumArtist != 'Unknown artist')) AS incomplete
        FROM tracks WHERE sourceId = :sourceId
        """
    )
    suspend fun getScanKeys(sourceId: Long): List<ScanKey>

    @Insert
    suspend fun insertAll(tracks: List<TrackEntity>)

    @Update
    suspend fun updateAll(tracks: List<TrackEntity>)

    @Query("DELETE FROM tracks WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("SELECT COUNT(*) FROM tracks")
    fun observeCount(): Flow<Int>
}

@Dao
interface PlaylistDao {
    @Query(
        """
        SELECT p.id AS id, p.name AS name, COUNT(t.id) AS trackCount,
               COALESCE(SUM(t.durationMs), 0) AS durationMs, MAX(t.artworkUri) AS artworkUri
        FROM playlists p
        LEFT JOIN playlist_entries e ON e.playlistId = p.id
        LEFT JOIN tracks t ON t.id = e.trackId
        GROUP BY p.id ORDER BY p.name COLLATE NOCASE
        """
    )
    fun observeSummaries(): Flow<List<PlaylistSummary>>

    @Query("SELECT * FROM playlists WHERE id = :id")
    fun observe(id: Long): Flow<PlaylistEntity?>

    @Query(
        """
        SELECT e.id AS entryId, e.position AS position, t.*
        FROM playlist_entries e JOIN tracks t ON t.id = e.trackId
        WHERE e.playlistId = :playlistId ORDER BY e.position
        """
    )
    fun observeTracks(playlistId: Long): Flow<List<PlaylistTrack>>

    @Query("SELECT * FROM playlist_entries WHERE playlistId = :playlistId ORDER BY position")
    suspend fun getEntries(playlistId: Long): List<PlaylistEntryEntity>

    @Insert
    suspend fun insert(playlist: PlaylistEntity): Long

    @Query("UPDATE playlists SET name = :name, updatedAt = :at WHERE id = :id")
    suspend fun rename(id: Long, name: String, at: Long = System.currentTimeMillis())

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun delete(id: Long)

    @Insert
    suspend fun insertEntries(entries: List<PlaylistEntryEntity>)

    @Query("DELETE FROM playlist_entries WHERE playlistId = :playlistId")
    suspend fun clearEntries(playlistId: Long)

    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_entries WHERE playlistId = :playlistId")
    suspend fun maxPosition(playlistId: Long): Int

    @Query("UPDATE playlists SET updatedAt = :at WHERE id = :id")
    suspend fun touch(id: Long, at: Long = System.currentTimeMillis())

    @Transaction
    suspend fun append(playlistId: Long, trackIds: List<Long>) {
        val start = maxPosition(playlistId) + 1
        insertEntries(trackIds.mapIndexed { i, id -> PlaylistEntryEntity(playlistId = playlistId, trackId = id, position = start + i) })
        touch(playlistId)
    }

    /** Rewrites the playlist with the given track order. */
    @Transaction
    suspend fun replaceOrder(playlistId: Long, trackIds: List<Long>) {
        clearEntries(playlistId)
        insertEntries(trackIds.mapIndexed { i, id -> PlaylistEntryEntity(playlistId = playlistId, trackId = id, position = i) })
        touch(playlistId)
    }
}
