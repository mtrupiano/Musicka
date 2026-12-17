package com.mtrupiano.musicka.data.smb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

/**
 * Integration tests against a local SMB server. Skipped unless one is running, e.g.:
 *   smbserver.py -smb2support -port 4445 -username tester -password secret123 media <dir>
 */
class SmbConnectionManagerTest {
    private val location = SmbLocation(host = "127.0.0.1", port = 4445, share = "media", path = "")

    @Before
    fun requireServer() {
        val up = runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", 4445), 500) } }.isSuccess
        assumeTrue("local SMB test server not running on :4445", up)
    }

    private fun creds(password: String, trusted: Set<String> = setOf("home"), unavailable: Boolean = false, pin: String? = null) =
        SmbCredentials("tester", password, null, passwordUnavailable = unavailable, trustedNetworks = trusted, serverIdentity = pin)

    @Test
    fun rejectedLoginIsNotRetried() {
        val guardCalls = AtomicInteger()
        val manager = SmbConnectionManager({ creds("wrong") }, { _, _ -> guardCalls.incrementAndGet(); null })

        val first = runCatching { manager.withRetry(location) { it.list("") } }.exceptionOrNull()
        assertTrue("expected SmbAuthException, got $first", first is SmbAuthException)

        // Further attempts fail fast from the cached rejection instead of signing in again.
        val start = System.nanoTime()
        repeat(20) {
            val e = runCatching { manager.openRead(location.child("x.flac")) }.exceptionOrNull()
            assertTrue(e is SmbAuthException)
        }
        assertTrue("cached rejections should not touch the network", (System.nanoTime() - start) / 1_000_000 < 200)
    }

    @Test
    fun rejectionIsSavedOnlyForStoredCredentials() {
        val saved = mutableListOf<Boolean>()
        val manager = SmbConnectionManager({ creds("wrong") }, { _, _ -> null }, persistAuthRejected = { _, v -> saved += v })
        // A user testing credentials in the dialog doesn't mark the saved ones as rejected...
        runCatching { manager.share(location, explicit = creds("wrong")) }
        assertEquals(emptyList<Boolean>(), saved)
        // ...but a scan or playback with the saved ones does.
        assertTrue(runCatching { manager.share(location) }.exceptionOrNull() is SmbAuthException)
        assertEquals(listOf(true), saved)
    }

    @Test
    fun testingWithNewCredentialsClearsTheRejection() {
        var current = creds("wrong")
        val manager = SmbConnectionManager({ current }, { _, _ -> null })
        assertTrue(runCatching { manager.share(location) }.exceptionOrNull() is SmbAuthException)

        current = creds("secret123")
        manager.test(location, current)
        manager.share(location).list("")
    }

    @Test
    fun untrustedNetworkBlocksBeforeConnecting() {
        val manager = SmbConnectionManager({ creds("secret123") }, { _, _ -> "not home" })
        val e = runCatching { manager.share(location) }.exceptionOrNull()
        assertTrue(e is SmbNetworkBlockedException)
        assertEquals("not home", e!!.message)
    }

    @Test
    fun undecryptablePasswordNeverSignsIn() {
        val manager = SmbConnectionManager({ creds("", unavailable = true) }, { _, _ -> null })
        assertTrue(runCatching { manager.share(location) }.exceptionOrNull() is SmbAuthException)
    }

    @Test
    fun unknownShareIsRefused() {
        val manager = SmbConnectionManager({ null }, { _, _ -> null })
        val e = runCatching { manager.share(location) }.exceptionOrNull()
        assertTrue(e is IOException && e !is SmbAuthException)
    }

    @Test
    fun goodCredentialsOnTrustedNetworkWork() {
        val manager = SmbConnectionManager({ creds("secret123") }, { _, _ -> null })
        manager.share(location).list("Music")
    }

    @Test
    fun firstSignInPinsTheServerAndThePinIsAccepted() {
        var pinned: ServerIdentity? = null
        SmbConnectionManager({ creds("secret123") }, { _, _ -> null }, pinServerIdentity = { _, id -> pinned = id })
            .share(location).list("")
        val id = requireNotNull(pinned) { "server identity wasn't recorded" }

        var pinnedAgain = false
        SmbConnectionManager({ creds("secret123", pin = id.id) }, { _, _ -> null }, pinServerIdentity = { _, _ -> pinnedAgain = true })
            .share(location).list("")
        assertTrue("an already-pinned share shouldn't be re-pinned", !pinnedAgain)
    }

    @Test
    fun differentServerIdentityIsRefusedAndNotRetried() {
        val manager = SmbConnectionManager({ creds("secret123", pin = "other|nas|||") }, { _, _ -> null })
        val e = runCatching { manager.withRetry(location) { it.list("") } }.exceptionOrNull()
        assertTrue("expected SmbNetworkBlockedException, got $e", e is SmbNetworkBlockedException)
    }

    @Test
    fun testingIgnoresAStalePin() {
        val manager = SmbConnectionManager({ creds("secret123", pin = "other|nas|||") }, { _, _ -> null })
        manager.test(location, creds("secret123"))
    }
}
