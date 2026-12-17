package com.mtrupiano.musicka.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import androidx.room.withTransaction
import com.mtrupiano.musicka.data.db.MusickaDatabase
import com.mtrupiano.musicka.data.db.PlaylistEntity
import com.mtrupiano.musicka.data.db.SourceEntity
import com.mtrupiano.musicka.data.db.SourceType
import com.mtrupiano.musicka.data.db.TrackEntity
import com.mtrupiano.musicka.data.db.TrustedNetworkEntity
import com.mtrupiano.musicka.data.security.CredentialCipher
import com.mtrupiano.musicka.data.smb.SmbConnectionManager
import com.mtrupiano.musicka.data.smb.SmbCredentials
import com.mtrupiano.musicka.data.smb.SmbLocation
import com.mtrupiano.musicka.data.smb.ServerIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

enum class SongSort(val label: String) { TITLE("Title"), ARTIST("Artist"), ALBUM("Album"), RECENT("Recently added") }

class LibraryRepository(private val db: MusickaDatabase) {
    private val tracks = db.trackDao()

    fun songs(sort: SongSort): Flow<List<TrackEntity>> = when (sort) {
        SongSort.TITLE -> tracks.observeByTitle()
        SongSort.ARTIST -> tracks.observeByArtist()
        SongSort.ALBUM -> tracks.observeByAlbum()
        SongSort.RECENT -> tracks.observeByDateAdded()
    }

    fun albums() = tracks.observeAlbums()
    fun artists() = tracks.observeArtists()
    fun folders() = tracks.observeFolders()
    fun albumTracks(album: String, albumArtist: String) = tracks.observeAlbumTracks(album, albumArtist)
    fun artistAlbums(artist: String) = tracks.observeArtistAlbums(artist)
    fun artistTracks(artist: String) = tracks.observeArtistTracks(artist)
    suspend fun onlyAlbumOf(artist: String) = tracks.onlyAlbumOf(artist)
    fun folderTracks(sourceId: Long, folder: String) = tracks.observeFolderTracks(sourceId, folder)
    fun search(query: String) = tracks.search(query)
    fun track(id: Long) = tracks.observe(id)
    fun trackCount() = tracks.observeCount()

    /** Returns tracks in the same order as [ids], skipping any that no longer exist. */
    suspend fun tracksByIds(ids: List<Long>): List<TrackEntity> {
        if (ids.isEmpty()) return emptyList()
        val byId = ids.distinct().chunked(900).flatMap { tracks.getByIds(it) }.associateBy { it.id }
        return ids.mapNotNull { byId[it] }
    }
}

class PlaylistRepository(private val db: MusickaDatabase) {
    private val dao = db.playlistDao()

    fun playlists() = dao.observeSummaries()
    fun playlist(id: Long) = dao.observe(id)
    fun tracks(id: Long) = dao.observeTracks(id)

    suspend fun create(name: String, trackIds: List<Long> = emptyList()): Long {
        val id = dao.insert(PlaylistEntity(name = name.trim()))
        if (trackIds.isNotEmpty()) dao.append(id, trackIds)
        return id
    }

    suspend fun rename(id: Long, name: String) = dao.rename(id, name.trim())
    suspend fun delete(id: Long) = dao.delete(id)
    suspend fun add(id: Long, trackIds: List<Long>) = dao.append(id, trackIds)

    suspend fun removeAt(id: Long, position: Int) {
        val order = dao.getEntries(id).map { it.trackId }.toMutableList()
        if (position in order.indices) order.removeAt(position)
        dao.replaceOrder(id, order)
    }

    suspend fun move(id: Long, from: Int, to: Int) {
        val order = dao.getEntries(id).map { it.trackId }.toMutableList()
        if (from !in order.indices || to !in order.indices) return
        order.add(to, order.removeAt(from))
        dao.replaceOrder(id, order)
    }
}

class SourceRepository(
    private val context: Context,
    private val db: MusickaDatabase,
    private val smb: SmbConnectionManager,
    private val network: NetworkIdentity,
) {
    private val dao = db.sourceDao()

    fun sources() = dao.observeAll()

    /** Trusted networks of every source, oldest first; group by [TrustedNetworkEntity.sourceId]. */
    fun trustedNetworks() = dao.observeTrustedNetworks()

    /** The network the device is on now, as Musicka identifies it, or null if it's not one shares can trust. */
    suspend fun currentNetwork(): NetworkIdentity.Current? = withContext(Dispatchers.IO) { network.refreshAndGet() }

    private suspend fun trust(sourceId: Long, current: NetworkIdentity.Current) {
        if (dao.insertTrustedNetwork(TrustedNetworkEntity(sourceId, current.id, current.label)) == -1L) {
            dao.relabelTrustedNetwork(sourceId, current.id, current.label)
        }
        // Wi-Fi-name entries from older versions can never match again; a real network replaces them.
        dao.deleteTrustedNetworksWithPrefix(sourceId, NetworkIdentity.LEGACY_SSID_PREFIX)
        // Likewise old VPN IDs, which changed with every network underneath; the VPN just trusted replaces them.
        if (current.routes != null) dao.deleteTrustedNetworksWithPrefix(sourceId, NetworkIdentity.LEGACY_VPN_PREFIX)
    }

    private fun resetConnection(source: SourceEntity) {
        val location = SmbLocation.parse(source.uri)
        smb.invalidate(location)
        smb.clearAuthFailures(location)
    }

    suspend fun ensureMediaStoreSource(): Long? = withContext(Dispatchers.IO) {
        if (dao.getAll().any { it.type == SourceType.MEDIA_STORE }) null
        else dao.insert(SourceEntity(type = SourceType.MEDIA_STORE, name = "Device music", uri = "mediastore"))
    }

    suspend fun addFolder(treeUri: Uri): Long = withContext(Dispatchers.IO) {
        context.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val name = docId.substringAfterLast(':').substringAfterLast('/').ifBlank { docId.substringBefore(':') }
        dao.insert(SourceEntity(type = SourceType.LOCAL_FOLDER, name = name.ifBlank { "Folder" }, uri = treeUri.toString()))
    }

    suspend fun testSmb(location: SmbLocation, creds: SmbCredentials) = withContext(Dispatchers.IO) {
        smb.test(location, creds)
    }

    /** Adds a share, trusting the network the device is on right now for its credentials. */
    suspend fun addSmb(name: String, location: SmbLocation, creds: SmbCredentials): Long = withContext(Dispatchers.IO) {
        val current = if (creds.requiresTrustedNetwork) network.refreshAndGet() else null
        smb.clearAuthFailures(location)
        db.withTransaction {
            val id = dao.insert(
                SourceEntity(
                    type = SourceType.SMB,
                    name = name.ifBlank { "${location.host}/${location.share}" },
                    uri = location.toString(),
                    username = creds.username?.ifBlank { null },
                    domain = creds.domain?.ifBlank { null },
                    encryptedPassword = creds.password?.takeIf { it.isNotEmpty() }?.let(CredentialCipher::encrypt),
                )
            )
            current?.let { trust(id, it) }
            id
        }
    }

    /**
     * Saves changes to an SMB source. A blank password keeps the stored one; clearing the username makes
     * the share a guest share and drops the password. Trusted networks are kept, or the current one is
     * trusted if the share has none yet. Changing the server drops its pinned identity so the next sign-in re-pins.
     * Returns true when the share's location changed, so it needs a rescan.
     */
    suspend fun updateSmb(source: SourceEntity, name: String, location: SmbLocation, creds: SmbCredentials): Boolean =
        withContext(Dispatchers.IO) {
            val oldLocation = SmbLocation.parse(source.uri)
            val username = creds.username?.ifBlank { null }
            val encryptedPassword = when {
                username == null -> null
                !creds.password.isNullOrEmpty() -> CredentialCipher.encrypt(creds.password)
                else -> source.encryptedPassword
            }
            val untrusted = username != null && dao.trustedNetworks(source.id).isEmpty()
            val current = if (untrusted) network.refreshAndGet() else null
            current?.let { trust(source.id, it) }
            dao.update(
                source.copy(
                    name = name.ifBlank { "${location.host}/${location.share}" },
                    uri = location.toString(),
                    username = username,
                    domain = creds.domain?.ifBlank { null },
                    encryptedPassword = encryptedPassword,
                    serverIdentity = source.serverIdentity.takeIf {
                        username != null && oldLocation.host.equals(location.host, ignoreCase = true) && oldLocation.port == location.port
                    },
                )
            )
            listOf(oldLocation, location).forEach {
                smb.invalidate(it)
                smb.clearAuthFailures(it)
            }
            oldLocation != location
        }

    /** The stored password for an SMB source, or null if it has none or it can't be decrypted. */
    suspend fun storedPassword(source: SourceEntity): String? = withContext(Dispatchers.IO) {
        source.encryptedPassword?.let { runCatching { CredentialCipher.decrypt(it) }.getOrNull() }
    }

    /**
     * Adds the current network to an SMB source's trusted networks, keeping the others and the pinned
     * server identity: the same server answers over each of the owner's networks, so the pin still
     * guards every one of them. Returns the network's label, or null if not on Wi-Fi, Ethernet or a VPN.
     */
    suspend fun trustCurrentNetwork(source: SourceEntity): String? = withContext(Dispatchers.IO) {
        val current = network.refreshAndGet() ?: return@withContext null
        trust(source.id, current)
        resetConnection(source)
        current.label
    }

    suspend fun untrustNetwork(source: SourceEntity, networkId: String) = withContext(Dispatchers.IO) {
        dao.deleteTrustedNetwork(source.id, networkId)
        resetConnection(source)
    }

    /** Forgets the pinned server identity, so the next sign-in on a trusted network pins whatever server answers. */
    suspend fun forgetServerIdentity(source: SourceEntity) = withContext(Dispatchers.IO) {
        dao.get(source.id)?.let { dao.update(it.copy(serverIdentity = null)) }
        resetConnection(source)
    }

    /** Re-reads the row so a stale copy from the UI can't undo flags the SMB layer set meanwhile. */
    suspend fun setEnabled(source: SourceEntity, enabled: Boolean) {
        dao.get(source.id)?.let { dao.update(it.copy(enabled = enabled)) }
    }

    suspend fun remove(source: SourceEntity) = withContext(Dispatchers.IO) {
        if (source.type == SourceType.LOCAL_FOLDER) {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(source.uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        if (source.type == SourceType.SMB) {
            val location = SmbLocation.parse(source.uri)
            smb.invalidate(location)
            smb.clearAuthFailures(location)
        }
        dao.delete(source)
    }

    /** Blocking credential lookup for the SMB layer (called on loader/IO threads, never main). */
    fun credentialsBlocking(location: SmbLocation): SmbCredentials? = runBlocking(Dispatchers.IO) {
        dao.getSmbSources()
            .firstOrNull { runCatching { SmbLocation.parse(it.uri).sameShareAs(location) }.getOrDefault(false) }
            ?.let { s ->
                val password = s.encryptedPassword?.let { runCatching { CredentialCipher.decrypt(it) }.getOrNull() }
                SmbCredentials(
                    username = s.username,
                    password = password,
                    domain = s.domain,
                    // Never fall back to an empty password: that's a guaranteed failed login.
                    passwordUnavailable = s.encryptedPassword != null && password == null,
                    trustedNetworks = dao.trustedNetworks(s.id).mapTo(mutableSetOf()) { it.networkId },
                    serverIdentity = s.serverIdentity,
                    authRejected = s.authRejected,
                )
            }
    }

    /** Saves or clears the rejected-credentials flag of the share at [location]. Called from the SMB layer's threads. */
    fun setAuthRejectedBlocking(location: SmbLocation, rejected: Boolean) = runBlocking(Dispatchers.IO) {
        dao.getSmbSources()
            .filter { it.authRejected != rejected && runCatching { SmbLocation.parse(it.uri).sameShareAs(location) }.getOrDefault(false) }
            .forEach { dao.setAuthRejected(it.id, rejected) }
    }

    /** Pins [identity] to the share at [location] if it has none yet. Called from the SMB layer's threads. */
    fun pinServerIdentityBlocking(location: SmbLocation, identity: ServerIdentity) = runBlocking(Dispatchers.IO) {
        dao.getSmbSources()
            .filter { it.serverIdentity == null && runCatching { SmbLocation.parse(it.uri).sameShareAs(location) }.getOrDefault(false) }
            .forEach { dao.update(it.copy(serverIdentity = identity.id)) }
    }
}
