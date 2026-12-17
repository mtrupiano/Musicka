package com.mtrupiano.musicka.data.smb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The saved "credentials were rejected" flag; no server needed, since nothing may be sent. */
class SmbAuthRejectionTest {
    // Nothing listens here: reaching the network would fail with a plain IOException, not SmbAuthException.
    private val location = SmbLocation(host = "127.0.0.1", port = 1, share = "media", path = "")
    private val rejected = SmbCredentials("tester", "secret123", null, trustedNetworks = setOf("home"), authRejected = true)

    @Test
    fun savedRejectionBlocksWithoutConnecting() {
        val manager = SmbConnectionManager({ rejected }, { _, _ -> null })
        val e = runCatching { manager.share(location) }.exceptionOrNull()
        assertTrue("expected SmbAuthException, got $e", e is SmbAuthException)
        assertTrue((e as SmbAuthException).remembered)
    }

    @Test
    fun untrustedNetworkIsReportedBeforeASavedRejection() {
        val manager = SmbConnectionManager({ rejected }, { _, _ -> "not home" })
        assertTrue(runCatching { manager.share(location) }.exceptionOrNull() is SmbNetworkBlockedException)
    }

    @Test
    fun clearingFailuresClearsTheSavedFlag() {
        val saved = mutableListOf<Boolean>()
        val manager = SmbConnectionManager({ rejected }, { _, _ -> null }, persistAuthRejected = { _, v -> saved += v })
        manager.clearAuthFailures(location)
        assertEquals(listOf(false), saved)
    }
}
