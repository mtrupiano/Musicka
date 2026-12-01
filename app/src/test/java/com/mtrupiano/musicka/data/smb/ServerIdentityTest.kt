package com.mtrupiano.musicka.data.smb

import com.hierynomus.ntlm.av.AvId
import com.hierynomus.ntlm.av.AvPairString
import com.hierynomus.ntlm.messages.NtlmNegotiateFlag
import com.hierynomus.ntlm.messages.TargetInfo
import com.hierynomus.protocol.commons.EnumWithValue
import com.hierynomus.protocol.commons.buffer.Buffer
import com.hierynomus.protocol.commons.buffer.Endian
import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.spnego.NegTokenTarg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.EnumSet

class ServerIdentityTest {
    private fun targetInfo(nb: String?, dns: String?) = TargetInfo().apply {
        nb?.let { putAvPair(AvPairString(AvId.MsvAvNbComputerName, it)) }
        putAvPair(AvPairString(AvId.MsvAvNbDomainName, "WORKGROUP"))
        dns?.let { putAvPair(AvPairString(AvId.MsvAvDnsComputerName, it)) }
    }

    /** A SPNEGO-wrapped NTLM CHALLENGE message as a server would send it. */
    private fun challengeToken(info: TargetInfo): ByteArray {
        val av = Buffer.PlainBuffer(Endian.LE).also { info.writeTo(it) }.compactData
        val flags = EnumSet.of(
            NtlmNegotiateFlag.NTLMSSP_NEGOTIATE_UNICODE, NtlmNegotiateFlag.NTLMSSP_NEGOTIATE_NTLM,
            NtlmNegotiateFlag.NTLMSSP_NEGOTIATE_128, NtlmNegotiateFlag.NTLMSSP_NEGOTIATE_TARGET_INFO,
            NtlmNegotiateFlag.NTLMSSP_NEGOTIATE_EXTENDED_SESSIONSECURITY, NtlmNegotiateFlag.NTLMSSP_NEGOTIATE_SIGN,
            NtlmNegotiateFlag.NTLMSSP_NEGOTIATE_KEY_EXCH,
        )
        val headerLen = 56
        val msg = Buffer.PlainBuffer(Endian.LE).apply {
            putRawBytes("NTLMSSP\u0000".toByteArray())
            putUInt32(2)
            putUInt16(0); putUInt16(0); putUInt32(headerLen.toLong()) // empty target name
            putUInt32(EnumWithValue.EnumUtils.toLong(flags))
            putRawBytes(ByteArray(8) { it.toByte() }) // server challenge
            putRawBytes(ByteArray(8))
            putUInt16(av.size); putUInt16(av.size); putUInt32(headerLen.toLong())
            putRawBytes(ByteArray(8)) // version (not negotiated)
            putRawBytes(av)
        }.compactData
        val out = Buffer.PlainBuffer(Endian.LE)
        NegTokenTarg().apply { responseToken = msg }.write(out)
        return out.compactData
    }

    private fun authenticator() = PinningNtlmAuthenticator().apply {
        init(SmbConfig.builder().withSecurityProvider(BCSecurityProvider()).build())
    }

    private fun context(expected: String?) =
        PinnedAuthContext("user", "secret".toCharArray(), null, expected = expected, host = "nas.local")

    private val nas = ServerIdentity("NAS", "WORKGROUP", "nas.home", null)

    @Test
    fun readsNamesCaseInsensitively() {
        val id = ServerIdentity.from(targetInfo("nas", "NAS.home"))
        assertEquals(nas.id, id!!.id)
    }

    @Test
    fun noComputerNameMeansNothingToPin() {
        assertNull(ServerIdentity.from(targetInfo(null, null)))
        assertNull(ServerIdentity.from(null))
    }

    @Test
    fun matchingServerGetsAResponse() {
        val auth = authenticator()
        val ctx = context(expected = nas.id)
        auth.authenticate(ctx, ByteArray(0), null)
        val resp = auth.authenticate(ctx, challengeToken(targetInfo("NAS", "nas.home")), null)
        assertNotNull(resp?.negToken)
        assertEquals(nas.id, ctx.observed?.id)
    }

    @Test
    fun differentServerIsRefusedBeforeAnyResponse() {
        val auth = authenticator()
        val ctx = context(expected = nas.id)
        auth.authenticate(ctx, ByteArray(0), null)
        assertThrows(ServerIdentityMismatchException::class.java) {
            auth.authenticate(ctx, challengeToken(targetInfo("EVIL", "evil.local")), null)
        }
    }

    @Test
    fun serverWithoutNamesIsRefusedWhenPinned() {
        val auth = authenticator()
        val ctx = context(expected = nas.id)
        auth.authenticate(ctx, ByteArray(0), null)
        assertThrows(ServerIdentityMismatchException::class.java) {
            auth.authenticate(ctx, challengeToken(targetInfo(null, null)), null)
        }
    }

    @Test
    fun unpinnedShareRecordsWhoAnswered() {
        val auth = authenticator()
        val ctx = context(expected = null)
        auth.authenticate(ctx, ByteArray(0), null)
        auth.authenticate(ctx, challengeToken(targetInfo("NAS", "nas.home")), null)
        assertEquals(nas.id, ctx.observed?.id)
    }
}
