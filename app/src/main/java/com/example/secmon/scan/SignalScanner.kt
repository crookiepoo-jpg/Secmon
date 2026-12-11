package com.example.secmon.scan

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.example.secmon.core.DebugLog
import com.example.secmon.core.SessionManager
import com.example.secmon.geo.CellReader
import com.example.secmon.geo.Sightings
import com.example.secmon.core.fmtTime
import com.example.secmon.model.Source
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.sqrt

/** Watches nearby BLE devices, Wi-Fi access points and magnetic-field spikes. Runs while the app is open. */
@SuppressLint("MissingPermission")
class SignalScanner(private val ctx: Context, private val sessions: SessionManager) {
    private val main = Handler(Looper.getMainLooper())
    private val bleIds = ConcurrentHashMap<String, String>()
    private val bleFirst = ConcurrentHashMap<String, Long>()
    private val wifiIds = ConcurrentHashMap<String, String>()
    private var bleCallback: ScanCallback? = null
    private var baseline = 0f
    private var lastSpike = 0L
    private val sensorManager = ctx.getSystemService(SensorManager::class.java)
    private val wifi = ctx.applicationContext.getSystemService(WifiManager::class.java)

    @Volatile
    var running = false
        private set

    @Volatile
    var lastPoll = 0L

    /** Runs one Wi-Fi and cell sweep right now. */
    fun scanNow() {
        if (running) main.post { scanWifi(); CellReader.read(ctx) }
    }

    fun neededPermissions(): Array<String> {
        val l = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) {
            l += Manifest.permission.BLUETOOTH_SCAN
            l += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT >= 33) l += Manifest.permission.NEARBY_WIFI_DEVICES
        return l.toTypedArray()
    }

    private fun has(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    fun start() {
        if (running) return
        running = true
        lastPoll = System.currentTimeMillis()
        runCatching {
            val f = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
            if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(scanReceiver, f, Context.RECEIVER_NOT_EXPORTED) else ctx.registerReceiver(scanReceiver, f)
        }
        DebugLog.d("scan", "started (location=${has(Manifest.permission.ACCESS_FINE_LOCATION)})")
        startBle()
        sensorManager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)?.let {
            sensorManager.registerListener(magListener, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
        main.post(poll)
    }

    fun stop() {
        running = false
        runCatching { ctx.unregisterReceiver(scanReceiver) }
        DebugLog.d("scan", "stopped")
        main.removeCallbacks(poll)
        stopBle()
        sensorManager?.unregisterListener(magListener)
    }

    private fun live(map: ConcurrentHashMap<String, String>, key: String): String? {
        val id = map[key] ?: return null
        return if (sessions.get(id)?.endedAt == null) id else null
    }

    private fun proximity(rssi: Int) = when {
        rssi > -50 -> "very close (under 1 m)"
        rssi > -65 -> "near (1 to 3 m)"
        rssi > -80 -> "in the room (3 to 10 m)"
        else -> "far"
    }

    // ---- BLE ----
    private fun startBle() {
        val canScan = if (Build.VERSION.SDK_INT >= 31) has(Manifest.permission.BLUETOOTH_SCAN)
        else has(Manifest.permission.ACCESS_FINE_LOCATION)
        if (!canScan) return
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        if (!adapter.isEnabled) return
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = handleBle(result)
        }
        bleCallback = cb
        try {
            adapter.bluetoothLeScanner?.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build(), cb)
        } catch (e: Exception) {
            bleCallback = null
        }
    }

    private var trackCb: ScanCallback? = null

    private fun companyName(id: Int) = when (id) {
        0x004C -> "Apple"; 0x0006 -> "Microsoft"; 0x00E0 -> "Google"; 0x0075 -> "Samsung"
        0x0059 -> "Nordic"; 0x012D -> "Sony"; 0x009E -> "Bose"; 0x0087 -> "Garmin"
        else -> "0x%04X".format(id)
    }

    private fun advInfo(r: ScanResult): String {
        val rec = r.scanRecord
        val parts = ArrayList<String>()
        parts += if (r.isConnectable) "connectable" else "not connectable"
        val tx = rec?.txPowerLevel ?: Int.MIN_VALUE
        if (tx != Int.MIN_VALUE && tx != 127) parts += "tx $tx dBm"
        val m = rec?.manufacturerSpecificData
        if (m != null && m.size() > 0) parts += "maker " + (0 until m.size()).joinToString("/") { companyName(m.keyAt(it)) }
        val svc = rec?.serviceUuids
        if (svc != null && svc.isNotEmpty()) parts += "services " + svc.take(2).joinToString(",") { it.uuid.toString().substring(0, 8) }
        return parts.joinToString(", ")
    }

    /** Fast scan limited to one address while the BLE tracker is open. Pass null to stop. */
    fun trackBle(addr: String?) {
        val old = trackCb
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter
        if (old != null) {
            runCatching { adapter?.bluetoothLeScanner?.stopScan(old) }
            trackCb = null
        }
        if (addr == null) return
        if (adapter == null || !adapter.isEnabled) {
            com.example.secmon.geo.BleTracker.problem("Bluetooth is off. Turn it on; tracking restarts by itself.")
            return
        }
        val canScan = if (Build.VERSION.SDK_INT >= 31) has(Manifest.permission.BLUETOOTH_SCAN)
        else has(Manifest.permission.ACCESS_FINE_LOCATION)
        if (!canScan) {
            com.example.secmon.geo.BleTracker.problem("Bluetooth scan is not allowed. Open [test] > [grant missing].")
            return
        }
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val el = result.timestampNanos / 1_000_000L
                com.example.secmon.geo.BleTracker.onResult(result.rssi, el, advInfo(result))
                Sightings.record("BLE", addr, result.scanRecord?.deviceName ?: addr, result.rssi, false, el)
            }

            override fun onScanFailed(errorCode: Int) {
                trackCb = null
                val why = when (errorCode) {
                    1 -> "already started"
                    2 -> "app registration failed (restart Bluetooth)"
                    3 -> "internal error"
                    4 -> "not supported"
                    5 -> "out of hardware resources"
                    6 -> "scanning too frequently, wait 30 s"
                    else -> "code $errorCode"
                }
                com.example.secmon.geo.BleTracker.problem("Bluetooth scan failed: $why. It retries every 12 s.")
            }
        }
        trackCb = cb
        try {
            adapter.bluetoothLeScanner?.startScan(
                listOf(ScanFilter.Builder().setDeviceAddress(addr).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb
            )
        } catch (e: Exception) {
            trackCb = null
            DebugLog.w("ble", "track scan failed: ${e.message}")
        }
    }

    private fun stopBle() {
        val cb = bleCallback ?: return
        try {
            ctx.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner?.stopScan(cb)
        } catch (e: Exception) {
        }
        bleCallback = null
    }

    private fun detectTracker(r: ScanResult): String? {
        val rec = r.scanRecord ?: return null
        val apple = rec.manufacturerSpecificData?.get(0x004C)
        if (apple != null && apple.isNotEmpty() && (apple[0].toInt() and 0xFF) == 0x12) return "Apple Find My network device"
        fun has(prefix: String) =
            (rec.serviceUuids?.any { it.uuid.toString().startsWith(prefix) } == true) ||
                (rec.serviceData?.keys?.any { it.uuid.toString().startsWith(prefix) } == true)
        if (has("0000feed") || has("0000fd84")) return "Tile tracker"
        if (has("0000fd5a")) return "Samsung SmartTag"
        return null
    }

    private fun handleBle(r: ScanResult) {
        com.example.secmon.core.PerfAudit.count("ble.results")
        val addr = r.device.address ?: return
        if (sessions.isBlocked(addr)) return
        val now = System.currentTimeMillis()
        val name = r.scanRecord?.deviceName.orEmpty()
        val tracker = detectTracker(r)
        val first = bleFirst.getOrPut(addr) { now }
        val details = mapOf(
            "address" to addr,
            "name" to name.ifEmpty { "(none)" },
            "signal" to "${r.rssi} dBm",
            "proximity" to proximity(r.rssi),
            "tracker" to (tracker ?: "no known tracker signature"),
            "first seen" to fmtTime(first),
            "last seen" to fmtTime(now)
        )
        Sightings.record("BLE", addr, name.ifEmpty { addr }, r.rssi, tracker != null, r.timestampNanos / 1_000_000L)
        val id = live(bleIds, addr)
        if (id == null) {
            bleFirst[addr] = now
            bleIds[addr] = sessions.open(
                Source.BLE, name.ifEmpty { addr },
                if (tracker != null) "possible tracker: $tracker" else null, details
            )
        } else {
            sessions.touch(id, details)
            if (tracker != null && now - first > 10 * 60_000L) {
                sessions.flag(id, "$tracker has been near you for ${(now - first) / 60_000} min")
            }
        }
    }

    // ---- Wi-Fi ----
    private val scanReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (running) runCatching { wifi?.scanResults?.let { handleWifi(it) } }
        }
    }

    private val poll = object : Runnable {
        override fun run() {
            if (!running) return
            lastPoll = System.currentTimeMillis()
            scanWifi()
            CellReader.read(ctx)
            sessions.endStale(Source.BLE, 60_000)
            sessions.endStale(Source.WIFI, 45_000)
            main.postDelayed(this, 12_000)
        }
    }

    private fun scanWifi() {
        val wm = wifi ?: return
        if (!has(Manifest.permission.ACCESS_FINE_LOCATION)) return
        try {
            wm.startScan()
            val results = wm.scanResults ?: return
            com.example.secmon.core.PerfAudit.count("wifi.sweeps")
            handleWifi(results)
        } catch (e: Exception) {
            DebugLog.e("scan", "wifi scan failed", e)
        }
    }

    private fun handleWifi(list: List<android.net.wifi.ScanResult>) {
        fun secured(r: android.net.wifi.ScanResult): Boolean {
            val c = r.capabilities.orEmpty()
            return c.contains("WPA") || c.contains("WEP") || c.contains("SAE")
        }
        val groups = list.filter { !it.SSID.isNullOrEmpty() }.groupBy { it.SSID }
        for (r in list) {
            val bssid = r.BSSID ?: continue
            if (sessions.isBlocked(bssid)) continue
            val ssid = r.SSID.orEmpty()
            val group = groups[ssid].orEmpty()
            val twin = ssid.isNotEmpty() && !secured(r) && group.any { secured(it) }
            val label = if (ssid.isEmpty()) "<hidden>" else ssid
            val details = mapOf(
                "name" to label,
                "bssid" to bssid,
                "signal" to "${r.level} dBm",
                "proximity" to proximity(r.level),
                "frequency" to "${r.frequency} MHz",
                "security" to r.capabilities.orEmpty()
            )
            val ageMs = (SystemClock.elapsedRealtimeNanos() / 1000L - r.timestamp) / 1000L
            if (ageMs in 0..30_000L) Sightings.record("WIFI", bssid, label, r.level, twin, SystemClock.elapsedRealtime() - ageMs)
            val id = live(wifiIds, bssid)
            val reason = if (twin) "possible evil twin: open copy of a secured network name" else null
            if (id == null) {
                wifiIds[bssid] = sessions.open(Source.WIFI, "$label ($bssid)", reason, details)
            } else {
                sessions.touch(id, details)
                if (reason != null) sessions.flag(id, reason)
            }
        }
    }

    // ---- Magnetometer ----
    private val magListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val mag = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
            if (baseline == 0f) baseline = mag
            val dev = abs(mag - baseline)
            baseline += 0.02f * (mag - baseline)
            val now = System.currentTimeMillis()
            if (dev > 60f && now - lastSpike > 8_000) {
                lastSpike = now
                val id = sessions.open(
                    Source.SENSOR, "magnetic spike ${mag.toInt()} uT",
                    "strong magnet or powered device very close",
                    mapOf("field" to "${mag.toInt()} uT", "baseline" to "${baseline.toInt()} uT", "time" to fmtTime(now))
                )
                main.postDelayed({ sessions.end(id) }, 10_000)
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }
}
