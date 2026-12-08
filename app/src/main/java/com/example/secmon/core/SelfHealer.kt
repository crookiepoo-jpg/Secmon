package com.example.secmon.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import com.example.secmon.AppGraph
import com.example.secmon.geo.LocationTracker
import kotlinx.coroutines.flow.MutableStateFlow

/** Background watchdog. Spots stalled location, scanning or network tracking and restarts it, and logs what it did. */
object SelfHealer {
    val status = MutableStateFlow("starting")
    private val main = Handler(Looper.getMainLooper())
    private var started = false
    private var fixes = 0
    private var lastGps = 0L
    private var lastScan = 0L
    private var lastUpdate = System.currentTimeMillis()
    private lateinit var app: Context

    private val tick = object : Runnable {
        override fun run() {
            runCatching { check() }.onFailure { DebugLog.e("heal", "watchdog error", it) }
            main.postDelayed(this, 30_000)
        }
    }

    fun start(ctx: Context) {
        if (started) return
        started = true
        app = ctx.applicationContext
        main.postDelayed(tick, 20_000)
    }

    private fun check() {
        val now = System.currentTimeMillis()
        val issues = ArrayList<String>()

        val locOk = app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val fx = LocationTracker.fix.value
        if (locOk && (fx == null || now - fx.rx > 90_000)) {
            issues.add("location")
            if (now - lastGps > 120_000) {
                lastGps = now
                LocationTracker.restart(app)
                fixes++
                DebugLog.w("heal", "location had no recent fix, restarted the listener")
            }
        }

        val sc = AppGraph.scanner
        if (AppGraph.scanOn.value && sc.running && now - sc.lastPoll > 90_000) {
            issues.add("scanner")
            if (now - lastScan > 120_000) {
                lastScan = now
                sc.stop()
                sc.start()
                fixes++
                DebugLog.w("heal", "scanner stopped reporting, restarted it")
            }
        }

        runCatching { AppGraph.netWatch.refreshNow() }

        if (now - lastUpdate > 6L * 3600 * 1000) {
            lastUpdate = now
            UpdateChannel.check(app)
        }

        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / 1048576
        val maxMb = rt.maxMemory() / 1048576
        if (usedMb > maxMb * 0.85) {
            issues.add("memory")
            DebugLog.w("heal", "memory high: $usedMb of $maxMb MB")
        }

        status.value = if (issues.isEmpty()) "healthy, fixes applied so far: $fixes" else "recovering (${issues.joinToString()}), fixes so far: $fixes"
    }
}
