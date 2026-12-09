package com.example.secmon.detect

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import com.example.secmon.core.DebugLog
import com.example.secmon.core.SessionManager
import com.example.secmon.model.Source
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Tracks the physical network the phone is on (ignores our own VPN) and mirrors it into the connection list. */
class NetWatcher(private val ctx: Context, private val sessions: SessionManager) {
    data class Snap(
        val kind: String = "NONE",
        val name: String = "offline",
        val bssid: String = "",
        val ip: String = "",
        val gateway: String = "",
        val dns: List<String> = emptyList(),
        val validated: Boolean = false,
        val vpn: Boolean = false,
        val proxy: String = "",
        val rssi: Int? = null,
        val speed: Int? = null,
        val verdict: String = "no network"
    )

    private val cm = ctx.getSystemService(ConnectivityManager::class.java)
    private val prefs = ctx.getSharedPreferences("net_baseline", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(Snap())
    val state: StateFlow<Snap> = _state

    @Volatile var currentId: String? = null
        private set
    private var curKey = ""

    fun start() {
        runCatching {
            val req = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
            cm.registerNetworkCallback(req, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = refresh()
                override fun onLost(network: Network) = refresh()
                override fun onCapabilitiesChanged(network: Network, nc: NetworkCapabilities) = refresh()
                override fun onLinkPropertiesChanged(network: Network, lp: android.net.LinkProperties) = refresh()
            })
        }
        refresh()
    }

    @Suppress("DEPRECATION")
    private fun snapshot(): Snap {
        var best: Network? = null
        var bestCaps: NetworkCapabilities? = null
        val act = cm.activeNetwork
        val actCaps = act?.let { cm.getNetworkCapabilities(it) }
        if (act != null && actCaps != null && !actCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            best = act; bestCaps = actCaps
        } else {
            var rank = -1
            for (n in cm.allNetworks) {
                val c = cm.getNetworkCapabilities(n) ?: continue
                if (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                if (!c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
                val r = when {
                    c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 3
                    c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 2
                    else -> 1
                }
                if (r > rank) { rank = r; best = n; bestCaps = c }
            }
        }
        val net = best ?: return Snap()
        val caps = bestCaps ?: return Snap()
        val lp = cm.getLinkProperties(net)
        val vpn = cm.allNetworks.any { n ->
            cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
        val kind = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELLULAR"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETHERNET"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "BLUETOOTH"
            else -> "OTHER"
        }
        var name = kind.lowercase()
        var bssid = ""
        var rssi: Int? = null
        var speed: Int? = null
        if (kind == "WIFI") {
            val info = runCatching {
                ctx.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo
            }.getOrNull()
            val ssid = info?.ssid?.trim('"')
            name = if (ssid == null || ssid == "<unknown ssid>") "Wi-Fi (name hidden, grant location)" else ssid
            val b = info?.bssid
            if (b != null && b != "02:00:00:00:00:00") bssid = b
            rssi = info?.rssi
            speed = info?.linkSpeed
        }
        val ip = lp?.linkAddresses?.map { it.address }?.firstOrNull { it is java.net.Inet4Address }?.hostAddress.orEmpty()
        val gw = lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet4Address }?.gateway?.hostAddress.orEmpty()
        val dns = lp?.dnsServers?.mapNotNull { it.hostAddress }.orEmpty()
        val proxy = cm.defaultProxy?.let { "${it.host}:${it.port}" }.orEmpty()
        return Snap(
            kind, name, bssid, ip, gw, dns,
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED), vpn, proxy, rssi, speed
        )
    }

    fun refreshNow() = refresh()

    @Synchronized
    private fun refresh() {
        val s = runCatching { snapshot() }.getOrDefault(Snap())
        val key = "${s.kind}|${s.name}|${s.bssid}|${s.gateway}|${s.ip}"
        if (key == curKey) {
            _state.value = s.copy(verdict = _state.value.verdict)
            currentId?.let { sessions.touch(it) }
            return
        }
        currentId?.let { sessions.end(it) }
        currentId = null
        curKey = key
        DebugLog.d("net", "network changed: ${s.kind}")
        if (s.kind == "NONE") { _state.value = s; return }

        val seen = prefs.getStringSet("seen", emptySet()).orEmpty().toMutableSet()
        val gws = prefs.getStringSet("gw_${s.name}", emptySet()).orEmpty().toMutableSet()
        val isNew = s.name !in seen
        val gwChanged = !isNew && s.gateway.isNotEmpty() && gws.isNotEmpty() && s.gateway !in gws
        seen.add(s.name)
        if (s.gateway.isNotEmpty()) gws.add(s.gateway)
        prefs.edit().putStringSet("seen", seen).putStringSet("gw_${s.name}", gws).apply()

        val verdict = when {
            gwChanged -> "known name, NEW gateway (possible rogue network)"
            isNew -> "first time on this network"
            else -> "known network"
        }
        val full = s.copy(verdict = verdict)
        _state.value = full
        val d = linkedMapOf(
            "type" to full.kind, "name" to full.name, "verdict" to verdict,
            "ip" to full.ip, "gateway" to full.gateway, "dns" to full.dns.joinToString(),
            "internet verified" to full.validated.toString(), "vpn on device" to full.vpn.toString()
        )
        if (full.bssid.isNotEmpty()) d["bssid"] = full.bssid
        if (full.proxy.isNotEmpty()) d["proxy"] = full.proxy
        full.rssi?.let { d["signal dbm"] = it.toString() }
        full.speed?.let { d["link mbps"] = it.toString() }
        currentId = sessions.open(
            Source.WIFI, "${full.kind.lowercase()}: ${full.name}",
            flagReason = if (gwChanged) verdict else null, details = d
        )
    }
}
