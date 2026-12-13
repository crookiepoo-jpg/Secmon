package com.example.secmon.geo

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import com.example.secmon.core.DebugLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

/** Keeps the best recent position. GPS wins over network position when both are fresh. */
@SuppressLint("MissingPermission")
object LocationTracker {
    data class Fix(
        val lat: Double, val lon: Double, val acc: Float, val rx: Long, val provider: String, val el: Long = 0L,
        val speedMps: Float = -1f, val bearingDeg: Float = -1f, val altM: Double = Double.NaN
    )

    private val _fix = MutableStateFlow<Fix?>(null)
    val fix: StateFlow<Fix?> = _fix
    private var started = false
    private val history = ArrayList<Fix>()

    /** The GPS fix closest in time to a moment (elapsed-realtime ms). Null if none within the gap. */
    fun nearest(elapsedMs: Long, maxGapMs: Long = 4000L): Fix? = synchronized(history) {
        history.filter { it.provider == LocationManager.GPS_PROVIDER }
            .minByOrNull { abs(it.el - elapsedMs) }?.takeIf { abs(it.el - elapsedMs) <= maxGapMs }
    }
    private var mgr: LocationManager? = null

    @Volatile private var fastMode = false
    private val holders = HashSet<String>()

    /** 1 Hz GPS only while something needs it (scan on, map open); otherwise 8 s / 5 m to save battery. */
    fun hold(ctx: Context, key: String, on: Boolean) {
        val fast = synchronized(holders) {
            if (on) holders.add(key) else holders.remove(key)
            holders.isNotEmpty()
        }
        if (fast == fastMode) return
        fastMode = fast
        if (started) restart(ctx)
    }

    fun restart(ctx: Context) {
        runCatching { mgr?.removeUpdates(listener) }
        started = false
        start(ctx)
    }

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            accept(location)
        }

        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    private fun accept(l: Location) {
        com.example.secmon.core.PerfAudit.count("gps.fixes")
        val old = _fix.value
        val now = System.currentTimeMillis()
        val prov = l.provider ?: ""
        if (prov == LocationManager.NETWORK_PROVIDER && old != null &&
            old.provider == LocationManager.GPS_PROVIDER && now - old.rx < 15_000
        ) return
        if (old == null) DebugLog.d("gps", "first fix via $prov +/-${l.accuracy.toInt()} m")
        val nf = Fix(
            l.latitude, l.longitude, if (l.hasAccuracy()) l.accuracy else 50f, now, prov,
            l.elapsedRealtimeNanos / 1_000_000L,
            if (l.hasSpeed()) l.speed else -1f,
            if (l.hasBearing()) l.bearing else -1f,
            if (l.hasAltitude()) l.altitude else Double.NaN
        )
        synchronized(history) {
            history.add(nf)
            if (history.size > 150) history.subList(0, 50).clear()
        }
        _fix.value = nf
    }

    fun hasPermission(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun servicesOn(ctx: Context): Boolean {
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return false
        return runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 28) lm.isLocationEnabled
            else lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }.getOrDefault(false)
    }

    /** Safe to call repeatedly. Does nothing until location permission is granted. */
    fun start(ctx: Context) {
        if (started) return
        // Approximate (coarse) permission still places the map; requiring fine only left it blank.
        if (!hasPermission(ctx)) return
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return
        started = true
        mgr = lm
        DebugLog.d("gps", "listening for location")
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            runCatching {
                if (lm.isProviderEnabled(p)) lm.requestLocationUpdates(p, if (fastMode) 1000L else 8000L, if (fastMode) 0f else 5f, listener, Looper.getMainLooper())
            }
            runCatching { lm.getLastKnownLocation(p)?.let { if (_fix.value == null) accept(it) } }
        }
    }
}
