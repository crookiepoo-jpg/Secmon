package com.example.secmon.core

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Finds this phone's Wireless debugging services on the local network (mDNS), so the pairing and connect
 * ports are filled in automatically. The pairing port only exists while the "Pair device with pairing code"
 * dialog is open on screen.
 */
object AdbHelper {
    data class Hit(val host: String, val port: Int, val name: String)

    val pairing = MutableStateFlow<Hit?>(null)
    val connect = MutableStateFlow<Hit?>(null)
    val active = MutableStateFlow(false)
    /** Every Wireless debugging connect service seen on the network (this phone and others). */
    val seen = MutableStateFlow<List<Hit>>(emptyList())

    private const val T_PAIR = "_adb-tls-pairing._tcp"
    private const val T_CONN = "_adb-tls-connect._tcp"
    private var nsd: NsdManager? = null
    private var listeners = ArrayList<NsdManager.DiscoveryListener>()
    private val main = Handler(Looper.getMainLooper())

    fun start(ctx: Context) {
        if (active.value) return
        val m = ctx.applicationContext.getSystemService(NsdManager::class.java) ?: return
        nsd = m
        active.value = true
        listeners.add(watch(m, T_PAIR, pairing))
        listeners.add(watch(m, T_CONN, connect, true))
        DebugLog.d("adb", "looking for wireless debugging services")
    }

    fun stop() {
        val m = nsd ?: return
        listeners.forEach { runCatching { m.stopServiceDiscovery(it) } }
        listeners.clear()
        active.value = false
    }

    @Suppress("DEPRECATION")
    private fun watch(m: NsdManager, type: String, out: MutableStateFlow<Hit?>, all: Boolean = false): NsdManager.DiscoveryListener {
        fun resolve(s: NsdServiceInfo, tries: Int) {
            m.resolveService(s, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, code: Int) {
                    if (tries < 5) main.postDelayed({ resolve(s, tries + 1) }, 400L)
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    val h = info.host?.hostAddress ?: return
                    out.value = Hit(h, info.port, info.serviceName)
                    if (all) seen.value = (seen.value.filter { it.name != info.serviceName } + Hit(h, info.port, info.serviceName))
                    DebugLog.d("adb", "$type at $h:${info.port}")
                }
            })
        }
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onServiceFound(s: NsdServiceInfo) = resolve(s, 0)
            override fun onServiceLost(s: NsdServiceInfo) {
                if (out.value?.name == s.serviceName) out.value = null
                if (all) seen.value = seen.value.filter { it.name != s.serviceName }
            }

            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                DebugLog.d("adb", "discovery failed $errorCode")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        m.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l)
        return l
    }

    /** Lines the Termux script reads: pair=host:port and connect=host:port. */
    fun info(): String {
        val p = pairing.value
        val c = connect.value
        return buildString {
            if (!active.value) append("# not looking yet: open the ADB panel in the app\n")
            append(if (p != null) "pair=${p.host}:${p.port}\n" else "# pairing: not showing. Open Wireless debugging > Pair device with pairing code\n")
            append(if (c != null) "connect=${c.host}:${c.port}\n" else "# connect: wireless debugging is off or not found\n")
        }.trimEnd()
    }
}
