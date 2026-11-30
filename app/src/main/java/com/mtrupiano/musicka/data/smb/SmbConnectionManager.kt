package com.mtrupiano.musicka.data.smb

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File
import java.io.IOException
import java.util.EnumSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Pools authenticated SMB share connections. Thread-safe; a single SMB2/3 connection multiplexes
 * concurrent reads, so playback and scanning can share it.
 */
class SmbConnectionManager(
    /** Looks up credentials for a share. Called from background threads; may block. */
    private val credentialsFor: (SmbLocation) -> SmbCredentials?,
) {
    private val client = SMBClient(
        SmbConfig.builder()
            // Android's JCE lacks MD4 (needed for NTLM); use smbj's bundled BouncyCastle provider directly.
            .withSecurityProvider(BCSecurityProvider())
            .withMultiProtocolNegotiate(true)
            .withTimeout(30, TimeUnit.SECONDS)
            .withSoTimeout(60, TimeUnit.SECONDS)
            .withReadBufferSize(1 shl 20)
            .build()
    )

    private val shares = ConcurrentHashMap<String, DiskShare>()

    private fun key(loc: SmbLocation, creds: SmbCredentials?) =
        "${creds?.domain.orEmpty()}\\${creds?.username.orEmpty()}@${loc.host.lowercase()}:${loc.port}/${loc.share.lowercase()}"

    @Throws(IOException::class)
    fun share(location: SmbLocation, explicit: SmbCredentials? = null): DiskShare {
        val creds = explicit ?: credentialsFor(location)
        val key = key(location, creds)
        shares[key]?.let { if (it.isConnected) return it else shares.remove(key) }
        synchronized(this) {
            shares[key]?.let { if (it.isConnected) return it }
            try {
                val connection = client.connect(location.host, location.port)
                val auth = if (creds?.username.isNullOrBlank()) {
                    AuthenticationContext.guest()
                } else {
                    AuthenticationContext(creds.username, (creds.password ?: "").toCharArray(), creds.domain?.ifBlank { null })
                }
                val session = connection.authenticate(auth)
                val share = session.connectShare(location.share) as? DiskShare
                    ?: throw IOException("'${location.share}' is not a disk share")
                shares[key] = share
                return share
            } catch (e: IOException) {
                throw e
            } catch (e: Exception) {
                throw IOException("SMB connection to ${location.host}/${location.share} failed: ${e.message}", e)
            }
        }
    }

    /** Drops a cached connection, e.g. after a network change made it stale. */
    fun invalidate(location: SmbLocation) {
        val prefix = "@${location.host.lowercase()}:${location.port}/${location.share.lowercase()}"
        shares.keys.filter { it.endsWith(prefix) }.forEach { k ->
            shares.remove(k)?.let { runCatching { it.close() } }
        }
    }

    @Throws(IOException::class)
    fun openRead(location: SmbLocation): File = withRetry(location) { share ->
        share.openFile(
            location.smbPath,
            EnumSet.of(AccessMask.GENERIC_READ),
            EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
            EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ, SMB2ShareAccess.FILE_SHARE_WRITE),
            SMB2CreateDisposition.FILE_OPEN,
            EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
        )
    }

    /** Runs [block] against the share, reconnecting once if the cached connection has gone stale. */
    @Throws(IOException::class)
    fun <T> withRetry(location: SmbLocation, block: (DiskShare) -> T): T {
        return try {
            block(share(location))
        } catch (first: Exception) {
            invalidate(location)
            try {
                block(share(location))
            } catch (second: Exception) {
                throw second as? IOException ?: IOException(second.message ?: second.toString(), second)
            }
        }
    }

    /** Verifies credentials and that [location]'s path exists. Throws with a readable message on failure. */
    @Throws(IOException::class)
    fun test(location: SmbLocation, creds: SmbCredentials) {
        invalidate(location)
        val share = share(location, creds)
        if (location.path.isNotEmpty() && !share.folderExists(location.smbPath)) {
            throw IOException("Folder '${location.path}' not found on share '${location.share}'")
        }
        share.list(location.smbPath)
    }
}
