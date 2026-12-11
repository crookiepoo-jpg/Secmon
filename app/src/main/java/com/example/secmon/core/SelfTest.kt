package com.example.secmon.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.bluetooth.BluetoothManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.example.secmon.AppGraph
import com.example.secmon.geo.BleTracker
import com.example.secmon.geo.LocationTracker
import com.example.secmon.geo.TileLayer
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/** One pass over every feature: is it allowed, switched on, reachable and working. Each failed check says how to fix it. */
object SelfTest {
    enum class S { OK, WARN, FAIL, INFO }

    data class Check(val area: String, val name: String, val s: S, val detail: String, val fix: String = "")

    fun missingPermissions(ctx: Context): List<String> {
        val want = ArrayList<String>()
        want.add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) {
            want.add(Manifest.permission.BLUETOOTH_SCAN)
            want.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            want.add(Manifest.permission.NEARBY_WIFI_DEVICES)
            want.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return want.filter { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED }
    }

    private fun reachable(host: String, port: Int, ms: Int = 400): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(host, port), ms) }
        true
    } catch (_: Exception) {
        false
    }

    fun run(ctx0: Context, deep: Boolean = false): List<Check> {
        val ctx = ctx0.applicationContext
        val out = ArrayList<Check>()
        fun add(area: String, name: String, s: S, detail: String, fix: String = "") { out.add(Check(area, name, s, detail, fix)) }
        fun step(area: String, name: String, f: () -> Unit) {
            try {
                f()
            } catch (e: Throwable) {
                add(area, name, S.FAIL, "check crashed: ${e.javaClass.simpleName} ${e.message ?: ""}".trim())
            }
        }

        step("app", "version") {
            val v = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
            add("app", "version", S.INFO, "SecMon $v, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.SUPPORTED_ABIS.firstOrNull() ?: "?"}")
        }
        step("app", "crashes") {
            val c = Guard.recent()
            add("app", "crash log", if (c.isEmpty()) S.OK else S.WARN, if (c.isEmpty()) "none recorded" else "${c.size} recorded, last: ${c.last().take(70)}",
                if (c.isEmpty()) "" else "Run: sec crash   to read it, sec crash clear to reset")
        }

        // permissions
        val miss = missingPermissions(ctx)
        add("permissions", "runtime permissions", if (miss.isEmpty()) S.OK else S.FAIL,
            if (miss.isEmpty()) "all granted" else "missing: " + miss.joinToString { it.substringAfterLast('.') },
            if (miss.isEmpty()) "" else "Tap [grant missing] below, or allow them in app settings")

        // switches the user controls
        step("system", "location") {
            val lm = ctx.getSystemService(LocationManager::class.java)
            val on = lm != null && LocationManagerCompat.isLocationEnabled(lm)
            add("system", "location services", if (on) S.OK else S.FAIL, if (on) "on" else "off", "Turn on Location in quick settings. The map and trackers need it.")
        }
        step("system", "bluetooth") {
            val ad = ctx.getSystemService(BluetoothManager::class.java)?.adapter
            val on = ad != null && ad.isEnabled
            add("system", "bluetooth", if (on) S.OK else S.WARN, if (ad == null) "no Bluetooth hardware" else if (on) "on" else "off", "Turn on Bluetooth for BLE sources and the tracker.")
        }
        step("system", "wifi") {
            val wm = ctx.getSystemService(WifiManager::class.java)
            val on = wm != null && wm.isWifiEnabled
            add("system", "wi-fi", if (on) S.OK else S.WARN, if (on) "on" else "off", "Turn on Wi-Fi for Wi-Fi sources and the LAN scan.")
        }

        // map
        step("map", "gps") {
            val f = LocationTracker.fix.value
            if (f == null) add("map", "gps fix", S.WARN, "no fix yet", "Go outside or near a window, and keep Location on. Open [map] to speed it up.")
            else add("map", "gps fix", if (f.acc <= 15f) S.OK else S.WARN, "accuracy ${f.acc.toInt()} m via ${f.provider}", if (f.acc <= 15f) "" else "Accuracy over 15 m makes dots drift. Wait for a better fix.")
        }
        step("map", "tiles") {
            val d = File(ctx.cacheDir, "tiles")
            val mb = (d.walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1_048_576L)
            add("map", "base map", S.INFO, TileLayer.status().lines().first() + ", tile cache $mb MB")
        }
        step("map", "sources") {
            val n = com.example.secmon.geo.Sightings.live().size
            add("map", "live sources", if (n > 0) S.OK else S.WARN, "$n sources heard in the last 10 minutes", if (n > 0) "" else "Check Wi-Fi/Bluetooth are on and permissions are granted.")
        }
        step("ble", "tracker") {
            val s = BleTracker.state.value
            add("ble", "tracker", S.INFO, if (s == null) "idle" else "tracking ${s.label}, ${s.samples.size} points")
        }

        // bridge
        step("bridge", "server") {
            val up = AppGraph.cli.running
            add("bridge", "bridge", S.INFO, if (up) "on, port ${com.example.secmon.cli.CliServer.PORT}" else "off", if (up) "" else "Tap [bridge:off] to turn it on if you use Termux.")
            if (up) add("bridge", "loopback listener", if (reachable("127.0.0.1", com.example.secmon.cli.CliServer.PORT)) S.OK else S.FAIL,
                if (reachable("127.0.0.1", com.example.secmon.cli.CliServer.PORT)) "answers on 127.0.0.1" else "does not answer", "Turn the bridge off and on.")
            add("bridge", "token", S.INFO, "${AppGraph.cli.token().length} characters, copy it with [copy token]")
        }

        // LAN
        step("lan", "network") {
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
            var wifi = false
            var vpn = false
            for (n in cm.allNetworks) {
                val c = cm.getNetworkCapabilities(n) ?: continue
                if (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) vpn = true
                else if (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) wifi = true
            }
            add("lan", "scan network", if (wifi) S.OK else S.FAIL, if (wifi) "Wi-Fi network found" + if (vpn) " (VPN also on; scan uses Wi-Fi directly)" else "" else "no Wi-Fi/Ethernet network",
                if (wifi) "" else "Connect to Wi-Fi. The LAN scan cannot run on mobile data.")
        }

        // ADB
        step("adb", "settings") {
            val usb = Settings.Global.getInt(ctx.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
            val wifi = Settings.Global.getInt(ctx.contentResolver, "adb_wifi_enabled", 0) == 1
            add("adb", "debugging switches", S.INFO, "USB debugging ${if (usb) "on" else "off"}, Wireless debugging ${if (wifi) "on" else "off"}")
        }
        step("adb", "key") {
            val has = File(ctx.filesDir, "adbkey.pk8").exists()
            add("adb", "app ADB key", if (has) S.OK else S.INFO, if (has) "exists" else "not created yet (made on first [adb] open)")
        }
        step("adb", "port 5555") {
            val open = reachable("127.0.0.1", 5555)
            add("adb", "classic ADB 5555", if (open) S.WARN else S.OK, if (open) "open: reachable from the whole Wi-Fi" else "closed", if (open) "Use [close 5555] in [adb] when you are done." else "")
        }
        if (deep) {
            step("adb", "shell") {
                val latch = java.util.concurrent.CountDownLatch(1)
                var res = ""
                AdbPair.exec(ctx, "id") { res = it; latch.countDown() }
                val done = latch.await(40, java.util.concurrent.TimeUnit.SECONDS)
                val ok = done && res.contains("uid=")
                add("adb", "shell test (id)", if (ok) S.OK else S.FAIL, if (done) res.lines().first().take(80) else "timed out",
                    if (ok) "" else "Open [adb], make sure Wireless debugging is on and the app is paired.")
            }
        }

        // storage
        step("storage", "space") {
            val mb = ctx.filesDir.usableSpace / 1_048_576L
            add("storage", "free space", if (mb > 200) S.OK else S.WARN, "$mb MB free", if (mb > 200) "" else "Free some storage; tile and packet caches need room.")
        }
        return out
    }

    fun render(l: List<Check>): String = buildString {
        val f = l.count { it.s == S.FAIL }
        val w = l.count { it.s == S.WARN }
        append("selftest: ${l.size} checks, $f failed, $w warnings\n")
        for (c in l) {
            append("[${c.s.name}] ${c.area}/${c.name}: ${c.detail}\n")
            if (c.s == S.FAIL || c.s == S.WARN) if (c.fix.isNotEmpty()) append("    fix: ${c.fix}\n")
        }
    }.trimEnd()
}
