package com.mtrupiano.musicka.data.smb

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.common.SMBRuntimeException
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File
import java.io.IOException
import java.util.EnumSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * The server rejected the credentials, or they can't be used. Never retried automatically.
 * [remembered] is true when nothing was sent this time because of an earlier rejection.
 */
class SmbAuthException(message: String, cause: Throwable? = null, val remembered: Boolean = false) : IOException(message, cause)

/** Connecting was refused locally because the device isn't on the share's trusted network. */
class SmbNetworkBlockedException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Pools authenticated SMB share connections. Thread-safe; a single SMB2/3 connection multiplexes
 * concurrent reads, so playback and scanning can share it.
 *
 * Safety rules:
 * - Only shares that match a configured source are contacted ([credentialsFor] returns null otherwise).
 * - Credentials are only sent while [networkGuard] approves the current network.
 * - The server's NTLM identity is pinned on first sign-in; a server reporting a different identity is
 *   refused before the password-derived response is sent (see [PinningNtlmAuthenticator]).
 * - After the server rejects a login, no further attempts are made with the same credentials until the
 *   user tests or re-adds the share, so a stale password can't trigger an account lockout. The rejection
 *   is also saved ([persistAuthRejected]), so background scans in a new process don't try again either.
 */
class SmbConnectionManager(
    /** Looks up credentials for a share. Called from background threads; may block. */
    private val credentialsFor: (SmbLocation) -> SmbCredentials?,
    /** Returns a user-facing reason to refuse connecting to this share with these credentials, or null to allow. */
    private val networkGuard: (SmbLocation, SmbCredentials) -> String?,
    /** Whether the app may reach devices on the local network (Android 17's ACCESS_LOCAL_NETWORK). */
    private val localNetworkAllowed: () -> Boolean = { true },
    /** Persists a server identity seen on the first sign-in to a share that had none pinned. */
    private val pinServerIdentity: (SmbLocation, ServerIdentity) -> Unit = { _, _ -> },
    /** Saves (true) or clears (false) a share's rejected-credentials flag. */
    private val persistAuthRejected: (SmbLocation, Boolean) -> Unit = { _, _ -> },
) {
    private val client = SMBClient(
        SmbConfig.builder()
            // Android's JCE lacks MD4 (needed for NTLM); use smbj's bundled BouncyCastle provider directly.
            .withSecurityProvider(BCSecurityProvider())
            .withMultiProtocolNegotiate(true)
            .withTimeout(30, TimeUnit.SECONDS)
            .withSoTimeout(60, TimeUnit.SECONDS)
            .withReadBufferSize(1 shl 20)
            .withAuthenticators(PinningNtlmAuthenticator.Factory())
            .build()
    )

    private class Pooled(val connection: Connection, val share: DiskShare)

    private val shares = ConcurrentHashMap<String, Pooled>()

    /** Credential key (+ password hash) -> rejection message. */
    private val authFailures = ConcurrentHashMap<String, String>()

    private fun key(loc: SmbLocation, creds: SmbCredentials?) =
        "${creds?.domain.orEmpty()}\\${creds?.username.orEmpty()}@${loc.host.lowercase()}:${loc.port}/${loc.share.lowercase()}"

    private fun failureKey(loc: SmbLocation, creds: SmbCredentials?) =
        key(loc, creds) + "#" + (creds?.password?.hashCode() ?: 0)

    @Throws(IOException::class)
    fun share(location: SmbLocation, explicit: SmbCredentials? = null): DiskShare {
        val creds = explicit ?: credentialsFor(location)
            ?: throw IOException("${location.host}/${location.share} isn't a configured source")

        if (explicit == null) {
            // Explicit credentials come from the user testing a share right now, on the current network.
            if (creds.passwordUnavailable) {
                throw SmbAuthException("The saved password for ${location.share} can't be decrypted (was the app restored from a backup?). Remove and re-add this share.")
            }
            if (creds.requiresTrustedNetwork) networkGuard(location, creds)?.let { throw SmbNetworkBlockedException(it) }
            authFailures[failureKey(location, creds)]?.let { throw SmbAuthException(it, remembered = true) }
            if (creds.authRejected) throw SmbAuthException(rejectedMessage(location), remembered = true)
        }

        val key = key(location, creds)
        shares[key]?.let { if (it.share.isConnected) return it.share else close(shares.remove(key)) }
        synchronized(this) {
            shares[key]?.let { if (it.share.isConnected) return it.share }
            var connection: Connection? = null
            try {
                connection = client.connect(location.host, location.port)
                val auth = if (creds.username.isNullOrBlank()) {
                    AuthenticationContext.guest()
                } else {
                    PinnedAuthContext(
                        creds.username,
                        (creds.password ?: "").toCharArray(),
                        creds.domain?.ifBlank { null },
                        // A user testing credentials right now is vouching for the server, so don't enforce the pin.
                        expected = if (explicit == null) creds.serverIdentity else null,
                        host = location.host,
                    )
                }
                val session = try {
                    connection.authenticate(auth)
                } catch (e: SMBApiException) {
                    val message = rejectedMessage(location, e.status.toString())
                    authFailures[failureKey(location, creds)] = message
                    if (explicit == null) persistAuthRejected(location, true)
                    throw SmbAuthException(message, e)
                } catch (e: SMBRuntimeException) {
                    val mismatch = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<ServerIdentityMismatchException>().firstOrNull()
                    if (mismatch != null) throw SmbNetworkBlockedException(mismatch.message.orEmpty())
                    throw e
                }
                if (auth is PinnedAuthContext && explicit == null && creds.serverIdentity == null) {
                    auth.observed?.let { pinServerIdentity(location, it) }
                }
                val share = session.connectShare(location.share) as? DiskShare
                    ?: throw IOException("'${location.share}' is not a disk share")
                shares[key] = Pooled(connection, share)
                return share
            } catch (e: Exception) {
                runCatching { connection?.close() }
                if (connection == null && !localNetworkAllowed()) {
                    throw SmbNetworkBlockedException(LOCAL_NETWORK_DENIED, e)
                }
                throw e as? IOException
                    ?: IOException("SMB connection to ${location.host}/${location.share} failed: ${e.message}", e)
            }
        }
    }

    private fun close(pooled: Pooled?) {
        pooled ?: return
        runCatching { pooled.share.close() }
        runCatching { pooled.connection.close() }
    }

    private fun matchesShare(key: String, location: SmbLocation) =
        key.substringAfter('@').substringBefore('#') == "${location.host.lowercase()}:${location.port}/${location.share.lowercase()}"

    /** Drops cached connections to a share, e.g. after a network change made them stale. */
    fun invalidate(location: SmbLocation) {
        shares.keys.filter { matchesShare(it, location) }.forEach { close(shares.remove(it)) }
    }

    /** Allows sign-in attempts again after the user re-enters or re-tests credentials. */
    fun clearAuthFailures(location: SmbLocation) {
        authFailures.keys.removeIf { matchesShare(it, location) }
        persistAuthRejected(location, false)
    }

    private fun rejectedMessage(location: SmbLocation, status: String? = null) =
        "Sign-in to ${location.host} was rejected${status?.let { " ($it)" }.orEmpty()}. " +
            "Check the username and password, then test the share again in Sources."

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

    /**
     * Runs [block] against the share, reconnecting once if the cached connection has gone stale.
     * Rejected or blocked sign-ins are not retried.
     */
    @Throws(IOException::class)
    fun <T> withRetry(location: SmbLocation, block: (DiskShare) -> T): T {
        return try {
            block(share(location))
        } catch (first: Exception) {
            if (first is SmbAuthException || first is SmbNetworkBlockedException) throw first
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
        clearAuthFailures(location)
        val share = share(location, creds)
        if (location.path.isNotEmpty() && !share.folderExists(location.smbPath)) {
            throw IOException("Folder '${location.path}' not found on share '${location.share}'")
        }
        share.list(location.smbPath)
    }
}

const val LOCAL_NETWORK_DENIED =
    "Musicka isn't allowed to reach devices on your local network. Allow \"Nearby devices\" for Musicka in Settings › Apps, then try again."
