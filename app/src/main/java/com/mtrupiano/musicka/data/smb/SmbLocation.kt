package com.mtrupiano.musicka.data.smb

import android.net.Uri

/** A parsed smb://host[:port]/share/path URI. [path] uses forward slashes and has no leading slash. */
data class SmbLocation(
    val host: String,
    val port: Int,
    val share: String,
    val path: String,
) {
    /** Path in the backslash form smbj expects. Empty string means the share root. */
    val smbPath: String get() = path.replace('/', '\\')

    val parentPath: String get() = path.substringBeforeLast('/', "")

    val name: String get() = path.substringAfterLast('/')

    fun child(name: String): SmbLocation = copy(path = if (path.isEmpty()) name else "$path/$name")

    fun toUri(): Uri {
        val builder = Uri.Builder().scheme(SCHEME)
            .encodedAuthority(if (port == DEFAULT_PORT) host else "$host:$port")
            .appendPath(share)
        path.split('/').filter { it.isNotEmpty() }.forEach { builder.appendPath(it) }
        return builder.build()
    }

    /** Same server + share, used to match a track URI to the configured source holding its credentials. */
    fun sameShareAs(other: SmbLocation): Boolean =
        host.equals(other.host, ignoreCase = true) && port == other.port && share.equals(other.share, ignoreCase = true)

    override fun toString(): String = toUri().toString()

    companion object {
        const val SCHEME = "smb"
        const val DEFAULT_PORT = 445

        fun parse(uri: Uri): SmbLocation {
            require(uri.scheme.equals(SCHEME, ignoreCase = true)) { "Not an smb:// URI: $uri" }
            val host = requireNotNull(uri.host) { "Missing host in $uri" }
            val segments = uri.pathSegments
            require(segments.isNotEmpty()) { "Missing share name in $uri" }
            return SmbLocation(
                host = host,
                port = if (uri.port > 0) uri.port else DEFAULT_PORT,
                share = segments.first(),
                path = segments.drop(1).joinToString("/"),
            )
        }

        fun parse(uri: String): SmbLocation = parse(Uri.parse(uri))
    }
}

data class SmbCredentials(
    val username: String?,
    val password: String?,
    val domain: String?,
    /** A password is saved but couldn't be decrypted (e.g. restored from a backup without the Keystore key). */
    val passwordUnavailable: Boolean = false,
    /** Network IDs (see [com.mtrupiano.musicka.data.NetworkIdentity]) this share's credentials may be sent on. */
    val trustedNetworks: Set<String> = emptySet(),
    /** [ServerIdentity.id] pinned for this share, or null if not pinned yet. */
    val serverIdentity: String? = null,
    /** The server rejected these credentials before (see [com.mtrupiano.musicka.data.db.SourceEntity.authRejected]). */
    val authRejected: Boolean = false,
) {
    /** Guest access has no secret to leak, so it isn't tied to a network. */
    val requiresTrustedNetwork: Boolean get() = !username.isNullOrBlank()
}
