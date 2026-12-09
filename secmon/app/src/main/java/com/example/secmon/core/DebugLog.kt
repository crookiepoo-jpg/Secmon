package com.example.secmon.core

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.example.secmon.AppGraph
import com.example.secmon.geo.LocationTracker
import com.example.secmon.geo.Sightings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** In-app diagnostics: a rolling log that survives restarts and crashes, with a one-tap report to share. */
object DebugLog {
    data class Entry(val t: Long, val level: Char, val tag: String, val msg: String)

    private const val MAX = 1500
    private val buf = ArrayList<Entry>()
    private val io = Executors.newSingleThreadExecutor()
    private var file: File? = null
    val version = MutableStateFlow(0)
    val crashedLastRun = MutableStateFlow(false)

    private fun fmt(e: Entry): String {
        if (e.level == 'H') return e.msg
        val ts = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date(e.t))
        return "$ts ${e.level}/${e.tag}: ${e.msg}"
    }

    fun attach(ctx: Context) {
        val f = File(ctx.filesDir, "debuglog.txt")
        file = f
        if (f.exists()) runCatching {
            val lines = f.readLines().takeLast(500)
            var crashed = false
            for (ln in lines.asReversed()) {
                if (ln.contains("F/CRASH")) { crashed = true; break }
                if (ln.contains("D/app: started")) break
            }
            crashedLastRun.value = crashed
            synchronized(buf) { lines.forEach { buf.add(Entry(0L, 'H', "prev", it)) } }
            if (f.length() > 300_000) f.writeText(lines.joinToString("\n", postfix = "\n"))
        }
        installCrashHandler()
        d("app", "started, previous session lines: ${buf.size}")
    }

    private fun installCrashHandler() {
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val en = Entry(System.currentTimeMillis(), 'F', "CRASH", "thread ${t.name}\n" + Log.getStackTraceString(e))
                file?.appendText(fmt(en) + "\n")
            }
            old?.uncaughtException(t, e)
        }
    }

    private fun add(level: Char, tag: String, msg: String) {
        val e = Entry(System.currentTimeMillis(), level, tag, msg)
        synchronized(buf) {
            buf.add(e)
            if (buf.size > MAX) buf.subList(0, 200).clear()
        }
        io.execute { runCatching { file?.appendText(fmt(e) + "\n") } }
        version.update { it + 1 }
    }

    fun d(tag: String, msg: String) = add('D', tag, msg)
    fun w(tag: String, msg: String) = add('W', tag, msg)
    fun e(tag: String, msg: String, t: Throwable? = null) =
        add('E', tag, if (t == null) msg else msg + ": " + t.javaClass.simpleName + " " + (t.message ?: ""))

    fun entries(): List<Entry> = synchronized(buf) { ArrayList(buf) }

    fun clear() {
        synchronized(buf) { buf.clear() }
        runCatching { file?.writeText("") }
        version.update { it + 1 }
    }

    private fun granted(ctx: Context, p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    /** Device facts and recent log lines in one block of text, ready to paste or share. */
    private val MAC = Regex("(?i)\\b([0-9a-f]{2}:){5}[0-9a-f]{2}\\b")
    private val IP4 = Regex("\\b\\d{1,3}(\\.\\d{1,3}){3}\\b")
    private val COORD = Regex("-?\\d{1,3}\\.\\d{4,}")

    /** Removes hardware addresses, IP addresses and coordinates. */
    fun scrub(s: String) = s.replace(MAC, "xx:xx:xx:xx:xx:xx").replace(IP4, "x.x.x.x").replace(COORD, "<coord>")

    fun report(ctx: Context, redact: Boolean = false): String {
        val sb = StringBuilder()
        val ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
        sb.append("SecMon $ver\n")
        sb.append("device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.SUPPORTED_ABIS.firstOrNull()}\n")
        sb.append("time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())}\n")
        sb.append("location permission: ${granted(ctx, Manifest.permission.ACCESS_FINE_LOCATION)}\n")
        if (Build.VERSION.SDK_INT >= 31) sb.append("bluetooth scan permission: ${granted(ctx, Manifest.permission.BLUETOOTH_SCAN)}\n")
        val fx = LocationTracker.fix.value
        sb.append("gps fix: ${if (fx == null) "none" else "+/-${fx.acc.toInt()} m via ${fx.provider}, ${(System.currentTimeMillis() - fx.rx) / 1000}s old"}\n")
        sb.append("scan on: ${AppGraph.scanOn.value}, bridge on: ${AppGraph.bridgeOn.value}\n")
        sb.append("connections: ${AppGraph.sessions.connections.value.size}, saved signal samples: ${Sightings.samples().size}\n")
        val n = AppGraph.netWatch.state.value
        sb.append(if (redact) "network: ${n.kind}, verdict: ${n.verdict}\n" else "network: ${n.kind} ${n.name}, gw ${n.gateway}, verdict: ${n.verdict}\n")
        sb.append("health: ${SelfHealer.status.value}\n")
        sb.append("update feed: ${UpdateChannel.lastResult.value}\n")
        sb.append("---- log (newest last) ----\n")
        entries().takeLast(400).forEach { sb.append(fmt(it)).append('\n') }
        return if (redact) scrub(sb.toString()) else sb.toString()
    }

    fun line(e: Entry) = fmt(e)

    /** Link that opens a prefilled GitHub issue with a redacted report. You review and tap Submit. */
    fun issueUrl(ctx: Context): String {
        val rep = report(ctx, true)
        val head = rep.substringBefore("---- log")
        val tail = rep.substringAfter("---- log (newest last) ----\n", "").takeLast(1800)
        val body = "Redacted report (no coordinates, addresses or network names).\n\n```\n" + head + tail + "\n```"
        return "https://github.com/crookiepoo-jpg/Secmon/issues/new?title=" + java.net.URLEncoder.encode("SecMon report", "UTF-8") +
            "&body=" + java.net.URLEncoder.encode(body, "UTF-8")
    }

    fun save(ctx: Context): String = try {
        val data = report(ctx, true).toByteArray()
        val name = "secmon-log-${System.currentTimeMillis() / 1000}.txt"
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
            if (uri == null) "Save failed." else {
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(data) }
                "Saved to Downloads/$name"
            }
        } else {
            val f = File(ctx.getExternalFilesDir(null), name)
            f.writeBytes(data)
            "Saved to ${f.absolutePath}"
        }
    } catch (e: Exception) {
        "Save failed: ${e.message}"
    }
}
