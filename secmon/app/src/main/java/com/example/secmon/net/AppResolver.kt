package com.example.secmon.net

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap

/** Maps a connection to the app that owns it (Android 10+ only, VPN apps are allowed to ask). */
class AppResolver(ctx: Context) {
    private val cm = ctx.getSystemService(ConnectivityManager::class.java)
    private val pm = ctx.packageManager
    private val cache = ConcurrentHashMap<String, String>()

    fun lookup(proto: Int, sport: Int, dstIp: String, dport: Int): String {
        val k = "$proto:$sport:$dstIp:$dport"
        cache[k]?.let { return it }
        var name = "unknown"
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                val uid = cm.getConnectionOwnerUid(proto, InetSocketAddress("10.8.0.2", sport), InetSocketAddress(dstIp, dport))
                if (uid >= 0) name = pm.getPackagesForUid(uid)?.firstOrNull() ?: "uid:$uid"
            } catch (e: Exception) {
            }
        }
        if (cache.size > 5000) cache.clear()
        cache[k] = name
        return name
    }
}
