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

        step("system", "security patch") {
            val patch = Build.VERSION.SECURITY_PATCH
            val age = PatchAge.ageDays(patch)
            val accepted = AppGraph.sessions.connections.value.any {
                it.peer == "patch_older_than_180d" && it.approved
            }
            when {
                age == null -> add("system", "security patch", S.INFO, "patch date $patch could not be read")
                !PatchAge.isStale(patch) ->
                    add("system", "security patch", S.OK, "$patch, ${PatchAge.describe(age)}")
                accepted ->
                    add("system", "security patch", S.INFO, "$patch, ${PatchAge.describe(age)} — risk accepted by you, flag kept visible, no score cost")
                else ->
                    add("system", "security patch", S.WARN, "$patch, ${PatchAge.describe(age)}",
                        "Check Settings > Software update. If it says up to date, support has ended and no patch exists: tap this check for mitigations, or approve the patch_older_than_180d finding to accept the risk.")
            }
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

    private fun yes(b: Boolean) = if (b) "yes" else "no"

    private fun permNote(p: String) = when (p.substringAfterLast('.')) {
        "ACCESS_FINE_LOCATION" -> "needed for GPS, Wi-Fi scan results and (Android 11 and lower) Bluetooth scanning"
        "BLUETOOTH_SCAN" -> "needed to find Bluetooth LE devices and run the tracker"
        "BLUETOOTH_CONNECT" -> "needed to read Bluetooth adapter state and names"
        "NEARBY_WIFI_DEVICES" -> "needed for Wi-Fi scans without precise location (Android 13+)"
        "POST_NOTIFICATIONS" -> "needed to show the ADB pairing-code notification"
        else -> ""
    }

    /** Full explanation of one finding: why it matters, live readings gathered now, numbered fix steps and the CLI equivalent. */
    fun dive(ctx0: Context, c: Check): String {
        val ctx = ctx0.applicationContext
        val why = StringBuilder()
        val live = StringBuilder()
        val steps = ArrayList<String>()
        var cli = ""
        try {
            when ("${c.area}/${c.name}") {
                "permissions/runtime permissions" -> {
                    why.append("Android blocks each sensor until you allow it. A missing permission silently turns a feature into an empty screen.")
                    val all = ArrayList<String>()
                    all.add(Manifest.permission.ACCESS_FINE_LOCATION)
                    if (Build.VERSION.SDK_INT >= 31) { all.add(Manifest.permission.BLUETOOTH_SCAN); all.add(Manifest.permission.BLUETOOTH_CONNECT) }
                    if (Build.VERSION.SDK_INT >= 33) { all.add(Manifest.permission.NEARBY_WIFI_DEVICES); all.add(Manifest.permission.POST_NOTIFICATIONS) }
                    for (p in all) live.append(if (ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED) "granted  " else "DENIED   ").append(p.substringAfterLast('.')).append(": ").append(permNote(p)).append('\n')
                    steps.add("Tap [grant missing] in this panel and allow each prompt.")
                    steps.add("If a prompt does not appear, Android has stopped asking: tap [app settings] > Permissions and allow it there.")
                    cli = "sec perms audit"
                }
                "system/location services" -> {
                    why.append("Location is the master switch for GPS and for Wi-Fi/Bluetooth scan results. With it off the map has no position and sources cannot be placed.")
                    val lm = ctx.getSystemService(LocationManager::class.java)
                    for (pr in listOf("gps", "network", "passive", "fused")) live.append(pr).append(": ").append(yes(runCatching { lm.isProviderEnabled(pr) }.getOrDefault(false))).append('\n')
                    steps.add("Swipe down and tap Location, or Settings > Location > On.")
                    steps.add("Set Location accuracy / Google Location Accuracy on for faster fixes.")
                }
                "system/bluetooth" -> {
                    why.append("BLE sources, the tracker and finding trackers or beacons all use the Bluetooth radio. Off means those lists stay empty.")
                    val ad = ctx.getSystemService(BluetoothManager::class.java)?.adapter
                    if (ad == null) live.append("no Bluetooth adapter on this device\n") else {
                        live.append("adapter state: ${when (ad.state) { 10 -> "OFF"; 11 -> "turning on"; 12 -> "ON"; 13 -> "turning off"; else -> ad.state.toString() }}\n")
                        live.append("LE scanner available: ${yes(ad.bluetoothLeScanner != null)}\n")
                        live.append("multiple advertisement support: ${yes(ad.isMultipleAdvertisementSupported)}\n")
                    }
                    if (Build.VERSION.SDK_INT >= 31) live.append("scan permission: ${yes(ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED)}\n")
                    steps.add("Swipe down and tap Bluetooth to turn it on.")
                    steps.add("Tracking restarts by itself within 12 s once the radio is on.")
                    cli = "sec ble track <address>"
                }
                "system/wi-fi" -> {
                    why.append("Wi-Fi gives access points on the map and is required for the LAN scan.")
                    val wm = ctx.getSystemService(WifiManager::class.java)
                    live.append("enabled: ${yes(wm.isWifiEnabled)}\n5 GHz supported: ${yes(wm.is5GHzBandSupported)}\n")
                    @Suppress("DEPRECATION")
                    val wi = wm.connectionInfo
                    if (wi != null) live.append("link: ${wi.linkSpeed} Mbps, ${wi.frequency} MHz, signal ${wi.rssi} dBm\n")
                    if (Build.VERSION.SDK_INT >= 30) live.append("scan throttling by Android: ${yes(wm.isScanThrottleEnabled)} (4 scans per 2 minutes in the foreground)\n")
                    steps.add("Turn Wi-Fi on from quick settings and join your network.")
                    steps.add("If scans look sparse, Developer options > Wi-Fi scan throttling can be turned off.")
                }
                "map/gps fix" -> {
                    why.append("Every dot on the map is placed relative to your GPS fix. A weak or missing fix moves dots by the size of its error.")
                    val f = LocationTracker.fix.value
                    if (f == null) live.append("no fix received yet\n") else live.append("provider ${f.provider}, accuracy ${f.acc.toInt()} m\n")
                    val lm = ctx.getSystemService(LocationManager::class.java)
                    live.append("gps provider on: ${yes(runCatching { lm.isProviderEnabled("gps") }.getOrDefault(false))}\n")
                    steps.add("Move near a window or outside; indoors GPS often stays above 30 m.")
                    steps.add("Open [map]: fast GPS (1 s) turns on while the map is open.")
                    steps.add("Wait for accuracy under 15 m before judging distances.")
                }
                "map/live sources" -> {
                    why.append("Sources are Wi-Fi networks, Bluetooth devices and cell towers heard in the last 10 minutes. Zero means a radio or a permission is off.")
                    live.append("heard now: ${com.example.secmon.geo.Sightings.live().size}\n")
                    steps.add("Check the three rows above: permissions, Location, Bluetooth and Wi-Fi must all be OK.")
                    steps.add("Open [map] and wait about 20 seconds for a scan round.")
                }
                "map/base map" -> {
                    why.append("The picture under the dots comes from tile servers and is cached on the phone to save data.")
                    val d = File(ctx.cacheDir, "tiles")
                    val files = d.walkTopDown().filter { it.isFile }.toList()
                    live.append(TileLayer.status()).append("\ncached tiles: ${files.size}, ${files.sumOf { it.length() } / 1_048_576L} MB\n")
                    steps.add("In [map] > [layers] pick another base if tiles are blank.")
                    steps.add("Google bases need a key: sec map key paste")
                    cli = "sec map base esri"
                }
                "bridge/bridge", "bridge/loopback listener", "bridge/token" -> {
                    why.append("The bridge lets Termux run SecMon commands over loopback with a secret token. Treat the token like a password.")
                    live.append("running: ${yes(AppGraph.cli.running)}\nlast start error: ${AppGraph.cli.lastError.ifEmpty { "none" }}\n")
                    live.append("port ${com.example.secmon.cli.CliServer.PORT} answers: ${yes(reachable("127.0.0.1", com.example.secmon.cli.CliServer.PORT))}\n")
                    steps.add("Tap [bridge:off] to turn it on.")
                    steps.add("Tap [copy token], then in Termux: echo (paste) > ~/.secmon_token")
                    cli = "bash ~/secmon/scripts/sec.sh status"
                }
                "lan/scan network" -> {
                    why.append("The LAN scan sends probes through the Wi-Fi network directly, so it works even with a VPN on, but not on mobile data.")
                    val cm = ctx.getSystemService(ConnectivityManager::class.java)
                    for (n in cm.allNetworks) {
                        val cap = cm.getNetworkCapabilities(n) ?: continue
                        val lp = cm.getLinkProperties(n)
                        val kind = if (cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) "VPN" else if (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) "Wi-Fi" else if (cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) "mobile" else "other"
                        live.append("$kind ${lp?.interfaceName ?: ""} ${lp?.linkAddresses?.joinToString { it.address.hostAddress ?: "" } ?: ""}")
                        val gw = lp?.routes?.firstOrNull { it.isDefaultRoute }?.gateway?.hostAddress
                        if (gw != null) live.append(" gw $gw")
                        live.append('\n')
                    }
                    steps.add("Join your Wi-Fi network, then tap [lan].")
                    cli = "sec lan scan"
                }
                "adb/classic ADB 5555" -> {
                    why.append("Port 5555 is ADB over the network. While it is open, any device on this Wi-Fi can request control; each still needs your tap on Android's approve dialog.")
                    live.append("answers on loopback: ${yes(reachable("127.0.0.1", 5555))}\n")
                    steps.add("Open [adb] and tap [close 5555], or run: adb usb")
                    steps.add("Run bash ~/secmon/scripts/adbshield.sh start to be warned about strangers while it is open.")
                    cli = "bash ~/secmon/scripts/adbshield.sh start"
                }
                "adb/shell test (id)" -> {
                    why.append("This runs a real command through the app's paired ADB connection. It proves pairing, TLS and the shell service all work.")
                    live.append(c.detail).append('\n')
                    steps.add("Turn on Wireless debugging in Developer options.")
                    steps.add("Open [adb], pair with the notification (see the how-to guide), then run [deep test] again.")
                    cli = "sec adb run id"
                }
                "app/crash log" -> {
                    why.append("Background crashes are caught and saved so the app keeps running. Each entry names the thread and the line that failed.")
                    live.append(Guard.readLog().takeLast(1800)).append('\n')
                    steps.add("Send the log lines to your developer, then clear it.")
                    cli = "sec crash   /   sec crash clear"
                }
                "system/security patch" -> {
                    why.append("The security patch fixes known holes in Android itself. The older it is, the more published exploits work against this phone. On end-of-life phones the maker stops shipping patches, so there may be nothing to install — then the job is reducing what an exploit could reach.")
                    live.append("patch: ${Build.VERSION.SECURITY_PATCH}")
                    PatchAge.ageDays(Build.VERSION.SECURITY_PATCH)?.let { live.append(" (${PatchAge.describe(it)})") }
                    live.append("\ndevice: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n")
                    steps.add("Settings > Software update > Download and install. If it says up to date, support has ended; no newer patch exists for this phone.")
                    steps.add("Keep every app updated through Play (Play Store > profile > Manage apps > Updates) — app and browser fixes still arrive even when the system patch does not.")
                    steps.add("Turn on the built-in guard: Samsung Settings > Security and privacy > Auto Blocker, and keep Play Protect on.")
                    steps.add("Keep banking, work and other sensitive accounts off this phone if you can; use a strong screen lock and never install APKs from messages or random sites.")
                    steps.add("To accept the risk: open the patch_older_than_180d finding on the Console tab and tap [approve]. The flag stays visible, but it stops costing security score. Tap [forget] there to undo.")
                    cli = "sec integrity check"
                }
                "storage/free space" -> {
                    why.append("Map tiles, packet captures and reports need room. Low storage makes saves fail.")
                    live.append("free: ${ctx.filesDir.usableSpace / 1_048_576L} MB, tile cache: ${File(ctx.cacheDir, "tiles").walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1_048_576L} MB\n")
                    steps.add("Clear the tile cache from [map] or free storage in Settings.")
                }
                else -> why.append("No extra detail is written for this check. The reading and fix are shown above.")
            }
        } catch (e: Throwable) {
            live.append("deep dive failed: ${e.javaClass.simpleName} ${e.message ?: ""}\n")
        }
        return buildString {
            append("WHY IT MATTERS\n").append(why).append("\n\nLIVE READINGS (taken now)\n").append(live.toString().trimEnd().ifEmpty { c.detail })
            if (steps.isNotEmpty()) { append("\n\nHOW TO FIX\n"); steps.forEachIndexed { i, st -> append("${i + 1}. $st\n") } }
            else if (c.fix.isNotEmpty()) append("\n\nHOW TO FIX\n1. ${c.fix}\n")
            if (cli.isNotEmpty()) append("\nCLI\n$cli")
        }.trimEnd()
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
