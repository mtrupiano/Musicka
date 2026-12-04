package com.mtrupiano.musicka.data.smb

import com.hierynomus.ntlm.av.AvId
import com.hierynomus.ntlm.av.AvPair
import com.hierynomus.ntlm.messages.NtlmChallenge
import com.hierynomus.ntlm.messages.TargetInfo
import com.hierynomus.protocol.commons.buffer.Buffer
import com.hierynomus.protocol.commons.buffer.Endian
import com.hierynomus.smbj.auth.AuthenticateResponse
import com.hierynomus.smbj.auth.Authenticator
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.auth.NtlmAuthenticator
import com.hierynomus.smbj.connection.ConnectionContext
import com.hierynomus.spnego.NegTokenTarg
import java.io.IOException

/**
 * The names an SMB server reports about itself in its NTLM CHALLENGE message, which arrives before the
 * client sends anything derived from the password. Pinning these on first sign-in means a different
 * machine answering to the same host name or IP (e.g. on public Wi-Fi) is refused before it can
 * capture a crackable NTLM response.
 */
data class ServerIdentity(
    val netbiosName: String?,
    val netbiosDomain: String?,
    val dnsName: String?,
    val dnsDomain: String?,
) {
    /** Stable, case-insensitive string form stored with the source. */
    val id: String
        get() = listOf(netbiosName, netbiosDomain, dnsName, dnsDomain)
            .joinToString("|") { it.orEmpty().trim().lowercase() }

    val label: String get() = dnsName?.takeIf { it.isNotBlank() } ?: netbiosName.orEmpty()

    companion object {
        /** Null when the server reports no computer name, so there's nothing meaningful to pin. */
        fun from(info: TargetInfo?): ServerIdentity? {
            info ?: return null
            fun str(id: AvId): String? =
                if (info.hasAvPair(id)) (info.getAvPair<AvPair<*>>(id).value as? String)?.takeIf { it.isNotBlank() } else null
            val identity = ServerIdentity(
                netbiosName = str(AvId.MsvAvNbComputerName),
                netbiosDomain = str(AvId.MsvAvNbDomainName),
                dnsName = str(AvId.MsvAvDnsComputerName),
                dnsDomain = str(AvId.MsvAvDnsDomainName),
            )
            return identity.takeIf { it.netbiosName != null || it.dnsName != null }
        }
    }
}

/** The server's reported identity doesn't match the one pinned for this share. Nothing secret was sent. */
class ServerIdentityMismatchException(message: String) : IOException(message)

/**
 * Credentials plus the server identity they may be sent to. [expected] null means "not pinned yet":
 * any server is accepted and its identity is recorded in [observed] for the caller to pin.
 */
class PinnedAuthContext(
    username: String,
    password: CharArray,
    domain: String?,
    val expected: String?,
    private val host: String,
) : AuthenticationContext(username, password, domain) {
    @Volatile var observed: ServerIdentity? = null
        private set

    @Throws(ServerIdentityMismatchException::class)
    fun verify(identity: ServerIdentity?) {
        observed = identity
        if (expected != null && identity?.id != expected) {
            val who = identity?.label?.takeIf { it.isNotBlank() }?.let { "“$it”" } ?: "an unidentified server"
            throw ServerIdentityMismatchException(
                "$host answered as $who, not the server this share was set up with, so Musicka didn't send the password. " +
                    "If you replaced or renamed the server, open “Trusted networks” for this share in Sources and choose “Forget server”."
            )
        }
    }
}

/**
 * smbj's NTLM authenticator, with a check of the server's identity between receiving the CHALLENGE and
 * computing the AUTHENTICATE response. Subclassing (rather than wrapping) keeps smbj's NtlmSealer, which
 * it only applies to [NtlmAuthenticator] instances.
 */
class PinningNtlmAuthenticator : NtlmAuthenticator() {
    private var round = 0

    override fun supports(context: AuthenticationContext): Boolean =
        context is PinnedAuthContext || super.supports(context)

    override fun authenticate(context: AuthenticationContext, gssToken: ByteArray?, connectionContext: ConnectionContext?): AuthenticateResponse? {
        // Round 0 sends NEGOTIATE (no secrets). Round 1 receives the server's CHALLENGE.
        if (round++ == 1 && context is PinnedAuthContext) {
            context.verify(ServerIdentity.from(readChallenge(gssToken).targetInfo))
        }
        return super.authenticate(context, gssToken, connectionContext)
    }

    private fun readChallenge(gssToken: ByteArray?): NtlmChallenge = try {
        val token = NegTokenTarg().read(gssToken).responseToken
        NtlmChallenge().also { it.read(Buffer.PlainBuffer(token, Endian.LE)) }
    } catch (e: Exception) {
        throw IOException("Couldn't read the server's sign-in challenge", e)
    }

    class Factory : com.hierynomus.protocol.commons.Factory.Named<Authenticator> {
        private val ntlm = NtlmAuthenticator.Factory()
        override fun getName(): String = ntlm.name
        override fun create(): Authenticator = PinningNtlmAuthenticator()
    }
}
