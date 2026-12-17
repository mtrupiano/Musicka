package com.mtrupiano.musicka.data

import com.mtrupiano.musicka.data.NetworkIdentity.Companion.decide
import com.mtrupiano.musicka.data.NetworkIdentity.Companion.throughTunnel
import com.mtrupiano.musicka.data.NetworkIdentity.Companion.vpnCurrent
import com.mtrupiano.musicka.data.NetworkIdentity.Prefix
import com.mtrupiano.musicka.data.NetworkIdentity.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class NetworkIdentityTest {
    private fun ip(s: String): InetAddress = InetAddress.getByName(s)
    private fun prefix(s: String) = Prefix(ip(s.substringBefore('/')), s.substringAfter('/').toInt())
    private fun tunnel(s: String) = Route(prefix(s), tunnel = true)
    private fun excluded(s: String) = Route(prefix(s), tunnel = false)

    private val nas = listOf(ip("192.168.1.10"))
    private val home = NetworkIdentity.Current("net:wifi|gw=192.168.1.1|sub=192.168.1.0/24|dom=null", "Wi-Fi (gateway 192.168.1.1)")
    private val vpn = vpnCurrent(
        addresses = listOf(prefix("10.6.0.2/32"), prefix("fd00::2/128")),
        dnsServers = listOf(ip("192.168.1.1")),
        domains = null,
        routes = listOf(tunnel("10.6.0.0/24"), tunnel("192.168.1.0/24")),
    )
    private val cafe = NetworkIdentity.Current("net:wifi|gw=10.0.0.1|sub=10.0.0.0/24|dom=null", "Wi-Fi (gateway 10.0.0.1)")

    @Test
    fun anyTrustedNetworkAllowsSignIn() {
        val trusted = setOf(home.id, vpn.id)
        assertNull(decide(trusted, home))
        assertNull(decide(trusted, vpn, "nas", nas))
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

    @Test
    fun vpnIdIgnoresTheNetworkUnderneath() {
        // Same WireGuard tunnel over café Wi-Fi and over 5G: the excluded local routes and default route
        // differ, but the tunnel address, DNS and domains don't.
        val overCafe = vpnCurrent(
            listOf(prefix("10.6.0.2/32")), listOf(ip("192.168.1.1")), null,
            listOf(tunnel("0.0.0.0/0"), excluded("10.0.0.0/24")),
        )
        val over5g = vpnCurrent(
            listOf(prefix("10.6.0.2/32")), listOf(ip("192.168.1.1")), null,
            listOf(tunnel("0.0.0.0/0"), excluded("100.64.12.0/22"), excluded("2607:fb90::/64")),
        )
        assertEquals(overCafe.id, over5g.id)
        assertEquals("VPN (10.6.0.2)", overCafe.label)
    }

    @Test
    fun vpnIdUsesTheTunnelNetworkSoPoolAddressesStillMatch() {
        val a = vpnCurrent(listOf(prefix("10.8.0.6/24")), listOf(ip("10.8.0.1")), null, emptyList())
        val b = vpnCurrent(listOf(prefix("10.8.0.14/24")), listOf(ip("10.8.0.1")), null, emptyList())
        assertEquals(a.id, b.id)
    }

    @Test
    fun differentVpnsGetDifferentIds() {
        val other = vpnCurrent(listOf(prefix("10.2.0.2/32")), listOf(ip("10.2.0.1")), null, emptyList())
        assertNotEquals(vpn.id, other.id)
        val sameAddressOtherDns = vpnCurrent(listOf(prefix("10.6.0.2/32")), listOf(ip("1.1.1.1")), null, emptyList())
        assertNotEquals(vpn.id, sameAddressOtherDns.id)
    }

    @Test
    fun linkLocalAddressesDontAffectTheId() {
        val withLinkLocal = vpnCurrent(
            listOf(prefix("10.6.0.2/32"), prefix("fd00::2/128"), prefix("fe80::1234/64")),
            listOf(ip("192.168.1.1")), null, emptyList(),
        )
        assertEquals(vpn.id, withLinkLocal.id)
    }

    @Test
    fun mostSpecificRouteDecides() {
        val routes = listOf(tunnel("0.0.0.0/0"), excluded("192.168.0.0/16"), tunnel("192.168.1.0/24"))
        assertTrue(throughTunnel(routes, ip("192.168.1.10")))
        assertFalse(throughTunnel(routes, ip("192.168.2.10")))
        assertTrue(throughTunnel(routes, ip("8.8.8.8")))
        // No IPv6 route at all: not through the tunnel.
        assertFalse(throughTunnel(routes, ip("fd00::10")))
        // A tie goes to the exclusion.
        assertFalse(throughTunnel(listOf(tunnel("10.0.0.0/8"), excluded("10.0.0.0/8")), ip("10.1.2.3")))
    }

    @Test
    fun trustedVpnThatExcludesTheServerBlocks() {
        // "Exclude private IPs": the NAS's address goes around the tunnel, to whatever is on the local Wi-Fi.
        val leaky = vpnCurrent(
            listOf(prefix("10.6.0.2/32")), listOf(ip("192.168.1.1")), null,
            listOf(tunnel("0.0.0.0/0"), excluded("192.168.0.0/16")),
        )
        val reason = decide(setOf(leaky.id), leaky, "nas", nas)
        assertNotNull(reason)
        assertTrue(reason!!.contains("192.168.1.10"))
        // Every address must be in the tunnel, not just the first.
        assertNotNull(decide(setOf(vpn.id), vpn, "nas", listOf(ip("192.168.1.10"), ip("172.16.0.5"))))
    }

    @Test
    fun trustedVpnBlocksWhenTheHostDoesntResolve() {
        assertNotNull(decide(setOf(vpn.id), vpn, "nas", null))
        assertNotNull(decide(setOf(vpn.id), vpn, "nas", emptyList()))
    }

    @Test
    fun oldVpnIdsAskForReTrust() {
        val reason = decide(setOf("net:vpn|gw=|sub=10.6.0.0/24,192.168.1.0/24|dom=null"), vpn, "nas", nas)!!
        assertTrue(reason.contains("trust it once more"))
        // Not on a VPN: the usual message.
        assertFalse(decide(setOf("net:vpn|gw=|sub=10.6.0.0/24|dom=null"), home)!!.contains("once more"))
    }

    @Test
    fun vpnIdIgnoresSearchDomainsCopiedFromTheNetworkUnderneath() {
        // Tailscale adds the home ISP's search domain while on home Wi-Fi.
        val away = vpnCurrent(listOf(prefix("100.98.104.25/32")), listOf(ip("100.100.100.100")), "tail3c8ee6.ts.net", emptyList())
        val home = vpnCurrent(listOf(prefix("100.98.104.25/32")), listOf(ip("100.100.100.100")), "tail3c8ee6.ts.net hsd1.wa.comcast.net", emptyList())
        assertEquals(away.id, home.id)
    }

    @Test
    fun vpnTrustedWithDomainsInItsIdStillMatches() {
        val tailscale = vpnCurrent(
            listOf(prefix("100.98.104.25/32")), listOf(ip("100.100.100.100")), "tail3c8ee6.ts.net hsd1.wa.comcast.net",
            listOf(tunnel("192.168.1.0/24")),
        )
        val savedEarlier = "net:vpn2|addr=100.98.104.25/32|dns=100.100.100.100|dom=tail3c8ee6.ts.net"
        assertNull(decide(setOf(savedEarlier), tailscale, "nas", nas))
        assertTrue(NetworkIdentity.matches(savedEarlier, tailscale))
        // A Wi-Fi network can't pass for a VPN that way.
        assertNotNull(decide(setOf("net:wifi|gw=192.168.1.1|sub=192.168.1.0/24|dom=null"), home.copy(id = "net:wifi|gw=192.168.1.1|sub=192.168.1.0/24")))
    }
}
