package com.mtrupiano.musicka.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Identifies the network the device is on, so SMB credentials are only sent on the network a share
 * was added on. Without this, a share saved as "nas.local" or 192.168.1.10 would be signed in to on
 * any network, letting a machine on public Wi-Fi impersonate it and capture the NTLM hash.
 *
 * The ID is the Wi-Fi SSID when Android reveals it (needs location permission and location turned
 * on). Otherwise it falls back to a fingerprint of the network's gateway, subnets and DNS domains,
 * which is weaker: two networks using the same default router setup can look alike.
 */
class NetworkIdentity(context: Context) {

    data class Current(val id: String, val label: String, val isSsid: Boolean)

    private val cm = context.getSystemService(ConnectivityManager::class.java)
    @Volatile private var caps: NetworkCapabilities? = null
    @Volatile private var link: LinkProperties? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    private val updates = MutableStateFlow(0)

    init {
        register()
    }

    private fun register() {
        val cb = object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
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

    /** Re-registers (e.g. after location permission is granted, so the SSID becomes visible) and returns fresh state. */
    suspend fun refreshAndGet(): Current? {
        val before = updates.value
        synchronized(this) {
            callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
            register()
        }
        withTimeoutOrNull(2_000) { updates.first { it > before } }
        return current()
    }

    fun current(): Current? {
        val nc = caps ?: return null
        val wifi = nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val ethernet = nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        val vpn = nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        if (!wifi && !ethernet && !vpn) return null // Cellular and others: never send share credentials.

        val ssid = (nc.transportInfo as? WifiInfo)?.ssid
            ?.removeSurrounding("\"")
            ?.takeIf { it.isNotBlank() && it != UNKNOWN_SSID }
        if (ssid != null && !vpn) return Current("ssid:$ssid", "Wi-Fi “$ssid”", isSsid = true)

        val lp = link
        val gateways = lp?.routes.orEmpty().filter { it.isDefaultRoute }.mapNotNull { it.gateway?.hostAddress }.sorted()
        val subnets = lp?.routes.orEmpty().filter { !it.isDefaultRoute && it.gateway?.isAnyLocalAddress != false }
            .map { it.destination.toString() }.sorted()
        val domains = lp?.domains.orEmpty()
        val kind = when {
            vpn -> "vpn"
            ethernet -> "ethernet"
            else -> "wifi"
        }
        val label = when (kind) {
            "vpn" -> "VPN"
            "ethernet" -> "Ethernet"
            else -> "Wi-Fi"
        } + (gateways.firstOrNull()?.let { " (gateway $it)" } ?: "")
        return Current("net:$kind|gw=${gateways.joinToString(",")}|sub=${subnets.joinToString(",")}|dom=$domains", label, isSsid = false)
    }

    /** Null if credentials may be sent now for a share trusted on [trusted]; otherwise a user-facing reason. */
    fun check(trusted: String?, trustedLabel: String? = null): String? {
        val name = trustedLabel ?: "the network it was added on"
        if (trusted == null) {
            return "This share isn't tied to a network yet. In Sources, choose “Trust current network” while on your home network."
        }
        val cur = current() ?: return "Not on Wi-Fi or Ethernet. Musicka only signs in to network shares on $name."
        if (cur.id == trusted) return null
        if (trusted.startsWith("ssid:") && !cur.isSsid) {
            return "Can't confirm you're on $name: Musicka needs location permission and location turned on to read the Wi-Fi name."
        }
        return "Not on $name, so Musicka won't send this share's password. If this network is yours, choose “Trust current network” in Sources."
    }

    private companion object {
        const val UNKNOWN_SSID = "<unknown ssid>"
    }
}
