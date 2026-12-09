package com.example.secmon.core

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.BatteryManager
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.view.Choreographer
import android.view.accessibility.AccessibilityManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * In-app efficiency and UX audit. Measures real behaviour on the device (no adb needed) and turns it
 * into findings. Read it from Termux with `sec perf` or from the hidden Diagnostics page.
 * Frame timing is only sampled while an activity is in the foreground.
 */
object PerfAudit {
    @Volatile var screen: String = "home"

    private class Stat {
        val ring = FloatArray(600)
        var n = 0
        var frames = 0L
        var slow = 0L
        var frozen = 0L
        fun add(ms: Float) = synchronized(this) {
            ring[(n++) % ring.size] = ms
            frames++
            if (ms > 25f) slow++
            if (ms > 700f) frozen++
        }
        fun pct(p: Double): Float = synchronized(this) {
            val k = minOf(n, ring.size)
            if (k == 0) return 0f
            val a = ring.copyOf(k).also { it.sort() }
            a[((k - 1) * p).toInt()]
        }
    }

    private val stats = ConcurrentHashMap<String, Stat>()
    private val counters = ConcurrentHashMap<String, AtomicLong>()

    private var app: Application? = null
    private var startWall = 0L
    private var startCpu = 0L
    private var startBattery = -1
    private var startupMs = -1L
    private var resumed = 0
    private var running = false
    private var lastFrameNs = 0L
    private val main = Handler(Looper.getMainLooper())

    fun count(key: String) {
        counters.getOrPut(key) { AtomicLong() }.incrementAndGet()
    }

    private val cb = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            if (startupMs < 0) startupMs = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
            if (lastFrameNs != 0L) {
                val ms = (frameTimeNanos - lastFrameNs) / 1_000_000f
                if (ms in 1f..1000f) stats.getOrPut(screen) { Stat() }.add(ms)
            }
            lastFrameNs = frameTimeNanos
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun startFrames() {
        if (running) return
        running = true
        lastFrameNs = 0L
        Choreographer.getInstance().postFrameCallback(cb)
    }

    private fun stopFrames() {
        running = false
    }

    /** Call once from AppGraph.init. */
    fun attach(ctx: Context) {
        if (app != null) return
        val a = ctx.applicationContext as? Application ?: return
        app = a
        resetClock(a)
        a.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                resumed++
                main.post { startFrames() }
            }

            override fun onActivityPaused(activity: Activity) {
                resumed = maxOf(0, resumed - 1)
                if (resumed == 0) stopFrames()
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    private fun resetClock(ctx: Context) {
        startWall = SystemClock.elapsedRealtime()
        startCpu = Process.getElapsedCpuTime()
        startBattery = battery(ctx).first
    }

    fun reset() {
        stats.clear()
        counters.clear()
        app?.let { resetClock(it) }
    }

    private fun battery(ctx: Context): Triple<Int, Boolean, Boolean> {
        val i: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val lvl = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (lvl >= 0 && scale > 0) lvl * 100 / scale else -1
        val plugged = (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val ps = ctx.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        return Triple(pct, plugged, ps)
    }

    private fun size(f: File): Long =
        if (f.isFile) f.length() else f.listFiles()?.sumOf { size(it) } ?: 0L

    class Finding(val level: String, val area: String, val text: String, val fix: String)

    class Report(val text: String, val json: JSONObject)

    fun report(ctx: Context): Report {
        val now = SystemClock.elapsedRealtime()
        val upMin = maxOf((now - startWall) / 60000.0, 0.1)
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / 1048576
        val maxMb = rt.maxMemory() / 1048576
        val mi = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
        val pssMb = mi.totalPss / 1024
        val cpuMs = Process.getElapsedCpuTime() - startCpu
        val cpuPct = cpuMs * 100.0 / maxOf(now - startWall, 1L)
        val (batt, plugged, saver) = battery(ctx)
        val threads = Thread.getAllStackTraces().size
        val files = ctx.filesDir
        val sizes = linkedMapOf(
            "sightings" to size(File(files, "sightings2.tsv")),
            "debuglog" to size(File(files, "debuglog.txt")),
            "mapcache" to size(File(ctx.cacheDir, "osm"))
        )
        val cfg = ctx.resources.configuration
        val fontScale = cfg.fontScale
        val density = ctx.resources.displayMetrics.density
        val am = ctx.getSystemService(AccessibilityManager::class.java)
        val talkback = am?.isTouchExplorationEnabled == true
        val anim = runCatching {
            Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        val night = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

        val perScreen = JSONObject()
        val screenLines = ArrayList<String>()
        val findings = ArrayList<Finding>()
        for ((name, s) in stats.entries.sortedBy { it.key }) {
            if (s.frames < 30) continue
            val p50 = s.pct(0.5); val p95 = s.pct(0.95); val p99 = s.pct(0.99)
            val slowPct = s.slow * 100.0 / s.frames
            screenLines += "  %-8s frames %-5d p50 %.0f  p95 %.0f  p99 %.0f ms  slow %.1f%%  frozen %d"
                .format(name, s.frames, p50, p95, p99, slowPct, s.frozen)
            perScreen.put(name, JSONObject().put("frames", s.frames).put("p50", p50.toDouble())
                .put("p95", p95.toDouble()).put("p99", p99.toDouble()).put("slowPct", slowPct).put("frozen", s.frozen))
            if (p95 > 32f) findings += Finding("WARN", "frames", "$name: p95 frame ${p95.toInt()} ms (visible stutter)",
                "Reduce work in draw scope, avoid per-frame allocations, keep animations off screens that do not need them.")
            if (s.frozen > 0) findings += Finding("WARN", "frames", "$name: ${s.frozen} frozen frames (>700 ms)",
                "Something blocked the main thread. Move disk and network work to a background thread.")
        }

        val c = counters.mapValues { it.value.get() }
        fun rate(k: String) = (c[k] ?: 0L) / upMin
        if (startupMs > 2500) findings += Finding("WARN", "startup", "cold start $startupMs ms",
            "Defer AppGraph work (audits, update check) until after the first frame.")
        if (usedMb * 100 / maxOf(maxMb, 1) > 85) findings += Finding("BAD", "memory", "heap ${usedMb}/${maxMb} MB (over 85%)",
            "Cap in-memory lists and downsample packet storage.")
        else if (usedMb * 100 / maxOf(maxMb, 1) > 70) findings += Finding("WARN", "memory", "heap ${usedMb}/${maxMb} MB (over 70%)",
            "Watch for growth; trim caches.")
        if (cpuPct > 25 && upMin > 1) findings += Finding("WARN", "cpu", "average CPU %.0f%% of one core".format(cpuPct),
            "Lower scan rates or pause animations when idle.")
        if (rate("ble.results") > 600) findings += Finding("WARN", "ble", "%.0f BLE callbacks/min".format(rate("ble.results")),
            "Use SCAN_MODE_BALANCED or throttle duplicate results per address.")
        if (rate("gps.fixes") > 30) findings += Finding("WARN", "gps", "%.0f GPS fixes/min".format(rate("gps.fixes")),
            "Use a slower interval unless scanning or the map is open.")
        if (!plugged && startBattery >= 0 && batt >= 0 && startBattery - batt >= 2 && upMin > 5) {
            val perHour = (startBattery - batt) * 60.0 / upMin
            if (perHour > 10) findings += Finding("WARN", "battery", "%.1f%%/hour drain while measured".format(perHour),
                "Stop scanning when the screen is off and the map is closed.")
        }
        if (threads > 80) findings += Finding("WARN", "threads", "$threads threads alive", "Use a shared executor.")
        if ((sizes["sightings"] ?: 0L) > 8_000_000) findings += Finding("WARN", "storage", "sightings file over 8 MB", "Prune or compact old samples.")
        if (fontScale >= 1.3f) findings += Finding("INFO", "ux", "font scale %.2f in use".format(fontScale),
            "Check that panels do not clip at large text. Test the map and sniffer screens.")
        if (talkback) findings += Finding("INFO", "ux", "TalkBack is on",
            "Every control needs a contentDescription; the map canvas has one summary label.")
        if (anim == 0f) findings += Finding("INFO", "ux", "system animations are off", "Respect it: skip decorative loops.")
        if (saver) findings += Finding("INFO", "battery", "battery saver is on", "Scan rates may be throttled by the system.")
        if (findings.none { it.level != "INFO" }) findings += Finding("OK", "all", "no efficiency problems detected in this window",
            "Use the app for a few minutes on each screen, then run the audit again.")

        val sb = StringBuilder()
        sb.append("SECMON PERF AUDIT\n")
        sb.append("window: %.1f min  screen now: %s\n".format(upMin, screen))
        sb.append("startup: ${if (startupMs >= 0) "$startupMs ms" else "not measured"}\n")
        sb.append("memory: heap ${usedMb}/${maxMb} MB, pss ${pssMb} MB, threads $threads\n")
        sb.append("cpu: %.1f%% of one core avg\n".format(cpuPct))
        sb.append("battery: ${if (batt >= 0) "$batt%" else "?"}${if (startBattery >= 0 && batt >= 0) " (was $startBattery%)" else ""}" +
            "${if (plugged) " charging" else ""}${if (saver) " saver" else ""}\n")
        sb.append("storage: " + sizes.entries.joinToString("  ") { "${it.key} ${it.value / 1024} KB" } + "\n")
        sb.append("rates/min: ble %.0f  wifi sweeps %.1f  samples %.1f  gps %.1f  map dl %d\n".format(
            rate("ble.results"), rate("wifi.sweeps"), rate("samples.saved"), rate("gps.fixes"), c["map.downloads"] ?: 0L))
        sb.append("env: font %.2f  density %.2f  talkback %s  anim x%.1f  %s\n".format(
            fontScale, density, if (talkback) "on" else "off", anim, if (night) "night" else "day"))
        if (screenLines.isNotEmpty()) sb.append("frames:\n").append(screenLines.joinToString("\n")).append("\n")
        else sb.append("frames: none yet (open each screen for a few seconds)\n")
        sb.append("findings:\n")
        for (f in findings) sb.append("  [${f.level}] ${f.area}: ${f.text}\n        -> ${f.fix}\n")

        val j = JSONObject()
            .put("windowMin", upMin).put("screen", screen).put("startupMs", startupMs)
            .put("heapMb", usedMb).put("heapMaxMb", maxMb).put("pssMb", pssMb).put("threads", threads)
            .put("cpuPct", cpuPct).put("battery", batt).put("batteryStart", startBattery)
            .put("fontScale", fontScale.toDouble()).put("talkback", talkback).put("animScale", anim.toDouble())
            .put("screens", perScreen)
            .put("counters", JSONObject(c as Map<*, *>))
            .put("sizes", JSONObject(sizes as Map<*, *>))
            .put("findings", JSONArray().also { arr ->
                findings.forEach { arr.put(JSONObject().put("level", it.level).put("area", it.area).put("text", it.text).put("fix", it.fix)) }
            })
        return Report(sb.toString().trimEnd(), j)
    }
}
