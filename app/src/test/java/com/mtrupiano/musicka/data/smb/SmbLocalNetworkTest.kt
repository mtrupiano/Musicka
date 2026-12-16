package com.mtrupiano.musicka.data.smb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Needs no server: connects to a closed local port so the connection fails immediately. */
class SmbLocalNetworkTest {
    private val closedPort = SmbLocation(host = "127.0.0.1", port = 1, share = "media", path = "")
    private val guest = SmbCredentials(null, null, null)

    @Test
    fun connectFailureWithoutLocalNetworkPermissionExplainsWhy() {
        val manager = SmbConnectionManager({ guest }, { _, _ -> null }, localNetworkAllowed = { false })
        val e = runCatching { manager.share(closedPort) }.exceptionOrNull()
        assertTrue(e is SmbNetworkBlockedException)
        assertEquals(LOCAL_NETWORK_DENIED, e!!.message)
    }

    @Test
    fun connectFailureWithPermissionKeepsTheOriginalError() {
        val manager = SmbConnectionManager({ guest }, { _, _ -> null }, localNetworkAllowed = { true })
        val e = runCatching { manager.share(closedPort) }.exceptionOrNull()
        assertFalse(e is SmbNetworkBlockedException)
        assertTrue(e is java.io.IOException)
    }
}
