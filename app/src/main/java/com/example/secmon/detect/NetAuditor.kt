package com.example.secmon.detect

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.provider.Settings
import java.security.KeyStore
import java.security.cert.X509Certificate

/** On-device checks for man-in-the-middle signs. Informational findings have suspicious = false. */
class NetAuditor(private val ctx: Context) {
    data class Finding(val key: String, val suspicious: Boolean, val detail: String)

    fun run(): List<Finding> {
        val out = mutableListOf<Finding>()
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val net = cm.activeNetwork
        val caps = cm.getNetworkCapabilities(net)
        if (caps == null) {
            out += Finding("offline", false, "no active network")
            return out
        }
        val lp = cm.getLinkProperties(net)

        out += Finding(
            "vpn_active", false,
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) "traffic goes through a VPN" else "no VPN active"
        )

        val proxy = cm.defaultProxy
        if (proxy != null) {
            out += Finding("http_proxy_set", true, "system HTTP proxy ${proxy.host}:${proxy.port} can read or change web traffic")
        } else {
            out += Finding("http_proxy_set", false, "no system proxy")
        }

        val userCas = runCatching {
            val ks = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
            ks.aliases().toList().filter { it.startsWith("user:") }.map {
                (ks.getCertificate(it) as? X509Certificate)?.subjectX500Principal?.name ?: it
            }
        }.getOrDefault(emptyList())
        if (userCas.isNotEmpty()) {
            out += Finding("user_ca_installed", true, "${userCas.size} user-installed CA certificate(s): ${userCas.joinToString("; ")}")
        } else {
            out += Finding("user_ca_installed", false, "no user-installed CA certificates")
        }

        val dnsMode = Settings.Global.getString(ctx.contentResolver, "private_dns_mode") ?: "unknown"
        out += Finding("private_dns", dnsMode == "off", "private DNS mode: $dnsMode")

        out += Finding(
            "dns_servers", false,
            lp?.dnsServers?.joinToString { it.hostAddress ?: "?" }.orEmpty().ifEmpty { "none reported" }
        )

        if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)) {
            out += Finding("captive_portal", true, "network is behind a captive portal")
        }
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            out += Finding("not_validated", true, "network has no verified internet access")
        }

        out += wifiBaseline()
        return out
    }

    @Suppress("DEPRECATION")
    private fun wifiBaseline(): List<Finding> {
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java) ?: return emptyList()
        val info = runCatching { wm.connectionInfo }.getOrNull() ?: return emptyList()
        val ssid = info.ssid?.trim('"')
        val bssid = info.bssid
        if (ssid == null || ssid == "<unknown ssid>" || bssid == null || bssid == "02:00:00:00:00:00") return emptyList()
        val prefs = ctx.getSharedPreferences("wifi_baseline", Context.MODE_PRIVATE)
        val known = prefs.getStringSet("bssids_$ssid", emptySet()).orEmpty().toMutableSet()
        val changed = known.isNotEmpty() && bssid !in known
        known.add(bssid)
        prefs.edit().putStringSet("bssids_$ssid", known).apply()
        return listOf(
            Finding(
                "wifi_access_point", changed,
                if (changed) "new access point $bssid for \"$ssid\" (roaming is normal; an evil twin looks the same)"
                else "connected to \"$ssid\" via a known access point"
            )
        )
    }
}
