package com.mtrupiano.musicka.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class SourceType { MEDIA_STORE, LOCAL_FOLDER, SMB }

/** A place music is indexed from: the device MediaStore, a user-picked folder, or an SMB share. */
@Entity(tableName = "sources")
data class SourceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: SourceType,
    val name: String,
    /** "mediastore", a SAF tree URI, or smb://host[:port]/share[/path]. */
    val uri: String,
    val username: String? = null,
    val domain: String? = null,
    /** Password encrypted with an Android Keystore key, see [com.mtrupiano.musicka.data.security.CredentialCipher]. */
    val encryptedPassword: String? = null,
    val enabled: Boolean = true,
    val lastScanAt: Long? = null,
    val lastScanError: String? = null,
    val trackCount: Int = 0,
    /** SMB only: [com.mtrupiano.musicka.data.smb.ServerIdentity.id] pinned on first sign-in. */
    val serverIdentity: String? = null,
    /**
     * SMB only: the server rejected the saved credentials. Kept across restarts so background scans don't
     * keep retrying a wrong password into an account lockout; cleared when the user edits or tests the share.
     */
    @ColumnInfo(defaultValue = "0") val authRejected: Boolean = false,
)

/**
 * A network an SMB source's credentials may be sent on, by [com.mtrupiano.musicka.data.NetworkIdentity] ID.
 * A share can have several, e.g. home Wi-Fi and a VPN back to it.
 */
@Entity(
    tableName = "trusted_networks",
    primaryKeys = ["sourceId", "networkId"],
    foreignKeys = [
        ForeignKey(entity = SourceEntity::class, parentColumns = ["id"], childColumns = ["sourceId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class TrustedNetworkEntity(
    val sourceId: Long,
    val networkId: String,
    val label: String,
    val addedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "tracks",
    indices = [
        Index(value = ["uri"], unique = true),
        Index("sourceId"),
        Index("album", "albumArtist"),
        Index("albumArtist"),
        Index("artist"),
        Index("sourceId", "folder"),
    ],
    foreignKeys = [
        ForeignKey(
            entity = SourceEntity::class,
            parentColumns = ["id"],
            childColumns = ["sourceId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class TrackEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceId: Long,
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    /** Album artist, falling back to [artist] when the file has no album-artist tag. */
    val albumArtist: String,
    val genre: String? = null,
    val year: Int? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val durationMs: Long = 0,
    val mimeType: String? = null,
    /** Lower-case file extension, e.g. "flac". */
    val container: String? = null,
    val sampleRate: Int? = null,
    val bitsPerSample: Int? = null,
    val bitrate: Int? = null,
    val sizeBytes: Long = 0,
    val lastModified: Long = 0,
    val artworkUri: String? = null,
    /** Human-readable parent directory, used for folder browsing. */
    val folder: String,
    val fileName: String,
    val dateAdded: Long = System.currentTimeMillis(),
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "playlist_entries",
    indices = [Index("playlistId", "position"), Index("trackId")],
    foreignKeys = [
        ForeignKey(PlaylistEntity::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(TrackEntity::class, ["id"], ["trackId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class PlaylistEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val trackId: Long,
    val position: Int,
)

// ---- Query projections ----

data class AlbumSummary(
    val album: String,
    val albumArtist: String,
    val artworkUri: String?,
    val year: Int?,
    val trackCount: Int,
    val durationMs: Long,
)

data class ArtistSummary(
    val name: String,
    val albumCount: Int,
    val trackCount: Int,
    val artworkUri: String?,
)

data class FolderSummary(
    val sourceId: Long,
    val sourceName: String,
    val folder: String,
    val trackCount: Int,
)

data class PlaylistSummary(
    val id: Long,
    val name: String,
    val trackCount: Int,
    val durationMs: Long,
    val artworkUri: String?,
)

data class PlaylistTrack(
    val entryId: Long,
    val position: Int,
    @androidx.room.Embedded val track: TrackEntity,
)

data class ScanKey(
    val id: Long,
    val uri: String,
    val sizeBytes: Long,
    val lastModified: Long,
    @ColumnInfo(name = "dateAdded") val dateAdded: Long,
    /**
     * Read by an older version that missed something: no duration (a failed read, or an M4A length it
     * couldn't find) or no artist despite an Album Artist. Re-read even though the file hasn't changed.
     */
    val incomplete: Boolean,
)
