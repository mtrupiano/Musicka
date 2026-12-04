package com.mtrupiano.musicka.data

import com.mtrupiano.musicka.data.NetworkIdentity.Companion.decide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkIdentityTest {
    private val home = NetworkIdentity.Current("net:wifi|gw=192.168.1.1|sub=192.168.1.0/24|dom=null", "Wi-Fi (gateway 192.168.1.1)")
    private val vpn = NetworkIdentity.Current("net:vpn|gw=|sub=10.6.0.0/24,192.168.1.0/24|dom=null", "VPN (10.6.0.0/24 +1)")
    private val cafe = NetworkIdentity.Current("net:wifi|gw=10.0.0.1|sub=10.0.0.0/24|dom=null", "Wi-Fi (gateway 10.0.0.1)")

    @Test
    fun anyTrustedNetworkAllowsSignIn() {
        val trusted = setOf(home.id, vpn.id)
        assertNull(decide(trusted, home))
        assertNull(decide(trusted, vpn))
    }

    @Test
    fun otherNetworksAreBlockedAndNamed() {
        val reason = decide(setOf(home.id, vpn.id), cafe)
        assertNotNull(reason)
        assertTrue(reason!!.startsWith(cafe.label))
    }

    @Test
    fun noTrustedNetworksOrNoNetworkBlocks() {
        assertNotNull(decide(emptySet(), home))
        assertNotNull(decide(setOf(home.id), null))
    }

    @Test
    fun legacyWifiNamesAskForReTrust() {
        val reason = decide(setOf("ssid:Home"), home)!!
        assertTrue(reason.contains("no longer reads your Wi-Fi name"))
        // A legacy entry alongside a real one doesn't trigger the legacy message.
        assertEquals(decide(setOf(vpn.id), cafe), decide(setOf("ssid:Home", vpn.id), cafe))
    }
}
