package com.mtrupiano.musicka.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.RouteInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.InetAddress
import kotlin.time.Duration.Companion.seconds

/**
 * Identifies the network the device is on, so SMB credentials are only sent on the network a share
 * was added on. Without this, a share saved as "nas.local" or 192.168.1.10 would be signed in to on
 * any network, letting a machine on public Wi-Fi impersonate it and capture the NTLM hash.
 *
 * For Wi-Fi and Ethernet, the ID is a fingerprint of the network's gateway, subnets and DNS domains. A VPN
 * is identified by its own settings instead (see [vpnCurrent]), and a server is only reached over a trusted
 * VPN if its address is routed into the tunnel (see [throughTunnel]). Two networks with the same
 * default router setup can look alike, so this is paired with pinning the server's own identity (see
 * [com.mtrupiano.musicka.data.smb.ServerIdentity]). The Wi-Fi name isn't used: Android only reveals it
 * with location permission.
 */
class NetworkIdentity(context: Context) {

    /**
     * [routes] is set only for a VPN: the routes it carries, used to check that a share's server is
     * reached through the tunnel rather than around it.
     */
    data class Current(val id: String, val label: String, val routes: List<Route>? = null)

    /** An address with a prefix length: a network (route destination) or an interface address. */
    data class Prefix(val address: InetAddress, val length: Int) {
        /** The network part only, e.g. 10.8.0.6/24 -> 10.8.0.0/24. */
        val network: Prefix
            get() {
                val bytes = address.address.copyOf()
                for (i in bytes.indices) {
                    val keep = (length - i * 8).coerceIn(0, 8)
                    bytes[i] = (bytes[i].toInt() and (0xFF shl (8 - keep))).toByte()
                }
                return Prefix(InetAddress.getByAddress(bytes), length)
            }

        fun contains(a: InetAddress): Boolean {
            val net = address.address
            val other = a.address
            if (net.size != other.size) return false
            return Prefix(a, length).network.address.address.contentEquals(network.address.address)
        }

        override fun toString() = "${address.hostAddress}/$length"
    }

    /** A VPN route. [tunnel] is false for routes the VPN excludes (sent around the tunnel) or blocks. */
    data class Route(val destination: Prefix, val tunnel: Boolean)

    private val cm = context.getSystemService(ConnectivityManager::class.java)
    @Volatile private var caps: NetworkCapabilities? = null
    @Volatile private var link: LinkProperties? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    private val updates = MutableStateFlow(0)

    init {
        register()
    }

    private fun register() {
        // The callback's first report arrives asynchronously, and a background scan can check the network
        // within milliseconds of the process starting; read the current state now so it isn't seen as offline.
        cm.activeNetwork?.let { n ->
            caps = cm.getNetworkCapabilities(n)
            link = cm.getLinkProperties(n)
        }
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                caps = networkCapabilities
                updates.update { it + 1 }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                link = linkProperties
                updates.update { it + 1 }
            }

            override fun onLost(network: Network) {
                caps = null
                link = null
                updates.update { it + 1 }
            }
        }
        cm.registerDefaultNetworkCallback(cb)
        callback = cb
    }

    /** Re-registers to get fresh network state, e.g. right after connecting, and returns it. */
    suspend fun refreshAndGet(): Current? {
        val before = updates.value
        synchronized(this) {
            callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
            register()
        }
        withTimeoutOrNull(2.seconds) { updates.first { it > before } }
        return current()
    }

    fun current(): Current? {
        val nc = caps ?: return null
        val wifi = nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val ethernet = nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        val vpn = nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        // Cellular and others: never send share credentials. A VPN is allowed even over cellular, since
        // only a VPN the user has trusted for this share (normally their own, back to home) will match.
        if (!wifi && !ethernet && !vpn) return null

        val lp = link
        if (vpn) {
            return vpnCurrent(
                addresses = lp?.linkAddresses.orEmpty().map { Prefix(it.address, it.prefixLength) },
                dnsServers = lp?.dnsServers.orEmpty(),
                domains = lp?.domains,
                routes = lp?.routes.orEmpty().map {
                    Route(Prefix(it.destination.address, it.destination.prefixLength), it.type == RouteInfo.RTN_UNICAST)
                },
            )
        }
        val gateways = lp?.routes.orEmpty().filter { it.isDefaultRoute }.mapNotNull { it.gateway?.hostAddress }.sorted()
        val subnets = lp?.routes.orEmpty().filter { !it.isDefaultRoute && it.gateway?.isAnyLocalAddress != false }
            .map { it.destination.toString() }.sorted()
        val domains = lp?.domains.orEmpty()
        val kind = if (ethernet) "ethernet" else "wifi"
        val label = (if (ethernet) "Ethernet" else "Wi-Fi") + when {
            gateways.isNotEmpty() -> " (gateway ${gateways.first()})"
            subnets.isNotEmpty() -> " (${subnets.first()}${if (subnets.size > 1) " +${subnets.size - 1}" else ""})"
            else -> ""
        }
        return Current("net:$kind|gw=${gateways.joinToString(",")}|sub=${subnets.joinToString(",")}|dom=$domains", label)
    }

    /**
     * Null if credentials may be sent now to [host] for a share trusted on [trusted] (network IDs);
     * otherwise a user-facing reason. Resolves [host], so call it off the main thread.
     */
    fun check(trusted: Collection<String>, host: String): String? {
        val current = current()
        val addresses = if (current?.routes != null) runCatching { InetAddress.getAllByName(host).toList() }.getOrNull() else null
        return decide(trusted, current, host, addresses)
    }

    companion object {
        /** Shares trusted by older versions stored the Wi-Fi name, which can no longer be checked. */
        const val LEGACY_SSID_PREFIX = "ssid:"

        /**
         * VPN IDs from older versions, built from routes that included the network underneath the VPN,
         * so the same VPN got a new ID on every Wi-Fi network and cell connection.
         */
        const val LEGACY_VPN_PREFIX = "net:vpn|"

        /** Where VPN IDs saved before domains were dropped had their search domains. */
        private const val VPN_DOMAINS = "|dom="

        /**
         * Identifies a VPN by what its own configuration fixes: the tunnel's addresses (as networks, so
         * an address handed out from a pool still matches) and DNS servers. Unlike routes and gateways,
         * these don't change with the Wi-Fi or cell network underneath. Search domains aren't used: some
         * VPNs (Tailscale) add the underlying network's, e.g. the home ISP's, to their own.
         */
        @Suppress("UNUSED_PARAMETER")
        fun vpnCurrent(addresses: List<Prefix>, dnsServers: List<InetAddress>, domains: String?, routes: List<Route>): Current {
            val usable = addresses.filterNot { it.address.isLinkLocalAddress || it.address.isLoopbackAddress }
            val nets = usable.map { it.network.toString() }.distinct().sorted()
            val dns = dnsServers.mapNotNull { it.hostAddress }.distinct().sorted()
            val shown = usable.sortedBy { if (it.address is Inet4Address) 0 else 1 }.firstOrNull()?.address?.hostAddress
            return Current(
                id = "net:vpn2|addr=${nets.joinToString(",")}|dns=${dns.joinToString(",")}",
                label = "VPN" + (shown?.let { " ($it)" } ?: ""),
                routes = routes,
            )
        }

        /**
         * Whether traffic to [address] goes into the tunnel: the most specific matching route must be
         * one the VPN carries. Ties go to excluded routes, to err on the side of not sending.
         */
        fun throughTunnel(routes: List<Route>, address: InetAddress): Boolean {
            val best = routes.filter { it.destination.contains(address) }
                .sortedWith(compareByDescending<Route> { it.destination.length }.thenBy { it.tunnel })
                .firstOrNull()
            return best?.tunnel == true
        }

        /** Whether a saved network ID is [current]. VPNs saved before search domains were left out of the ID still match. */
        fun matches(savedId: String, current: Current): Boolean =
            savedId == current.id || (current.routes != null && savedId.substringBefore(VPN_DOMAINS) == current.id)

        fun decide(
            trusted: Collection<String>,
            current: Current?,
            host: String = "",
            /** [host]'s addresses; needed when [current] is a VPN, null if it couldn't be resolved. */
            hostAddresses: List<InetAddress>? = null,
        ): String? {
            if (trusted.isEmpty()) {
                return "This share isn't tied to a network yet. In Sources, choose “Trusted networks” › “Trust this network” while on your home network or VPN."
            }
            if (current == null) {
                return "Not on Wi-Fi, Ethernet or a VPN. Musicka only signs in to network shares on networks you've trusted."
            }
            if (trusted.any { matches(it, current) }) {
                val routes = current.routes ?: return null
                if (hostAddresses.isNullOrEmpty()) {
                    return "Couldn't look up $host over ${current.label}, so Musicka won't send its password."
                }
                val outside = hostAddresses.firstOrNull { !throughTunnel(routes, it) } ?: return null
                return "${current.label} doesn't carry traffic to $host (${outside.hostAddress}), so it would go over the network " +
                    "underneath instead and Musicka won't send its password. Check that the VPN routes this address, " +
                    "for example by turning off “exclude local/private IPs”."
            }
            if (current.routes != null && trusted.any { it.startsWith(LEGACY_VPN_PREFIX) }) {
                return "Musicka now recognizes a VPN the same way on every network. While connected to your VPN, " +
                    "open “Trusted networks” for this share in Sources and trust it once more."
            }
            if (trusted.all { it.startsWith(LEGACY_SSID_PREFIX) }) {
                return "Musicka no longer reads your Wi-Fi name. While on your home network, open “Trusted networks” for this share in Sources and trust it once."
            }
            return "${current.label} isn't one of this share's trusted networks, so Musicka won't send its password. " +
                "If this network is yours, trust it from “Trusted networks” in Sources."
        }
    }
}
