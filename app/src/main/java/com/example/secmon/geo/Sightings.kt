package com.example.secmon.geo

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** Every Wi-Fi, BLE and cell signal heard, stamped with where the phone was. Saved on the device between sessions. */
object Sightings {
    data class S(val kind: String, val id: String, val label: String, val rssi: Int, val lat: Double, val lon: Double, val t: Long, val flag: Boolean, val acc: Float = 20f)
    data class Est(
        val kind: String, val id: String, val label: String, val lat: Double, val lon: Double,
        val best: Int, val n: Int, val flag: Boolean, val first: Long, val last: Long, val spreadM: Double,
        val method: String = "centroid", val lastRssi: Int = -100, val located: Boolean = false
    )

    private const val CAP = 20000

    /** What is being heard right now, even when GPS is too weak to place it. */
    data class Live(val kind: String, val id: String, val label: String, val rssi: Int, val t: Long)
    private val liveMap = ConcurrentHashMap<String, Live>()
    fun live(): List<Live> {
        val cut = System.currentTimeMillis() - 600_000L
        liveMap.values.removeIf { it.t < cut }
        return liveMap.values.toList()
    }
    private val all = ArrayList<S>()
    private val lastBy = ConcurrentHashMap<String, S>()
    private val io = Executors.newSingleThreadExecutor()
    private var file: File? = null
    @Volatile private var lastTick = 0L
    val version = MutableStateFlow(0)

    fun attach(ctx: Context) {
        runCatching { File(ctx.filesDir, "sightings.tsv").delete() }
        val f = File(ctx.filesDir, "sightings2.tsv")
        file = f
        if (!f.exists()) return
        val loaded = ArrayList<S>()
        runCatching {
            f.forEachLine { line ->
                val p = line.split('\t')
                if (p.size >= 8) runCatching {
                    loaded.add(S(p[0], p[1], p[2], p[3].toInt(), p[4].toDouble(), p[5].toDouble(), p[6].toLong(), p[7] == "1", p.getOrNull(8)?.toFloatOrNull() ?: 20f))
                }
            }
        }
        val keep = if (loaded.size > CAP) loaded.subList(loaded.size - CAP, loaded.size).toList() else loaded
        synchronized(all) { all.addAll(keep) }
        if (loaded.size > CAP) runCatching { f.writeText(keep.joinToString("") { line(it) }) }
        version.value = version.value + 1
    }

    private fun line(s: S) =
        "${s.kind}\t${s.id}\t${s.label.replace(Regex("[\t\r\n]"), " ")}\t${s.rssi}\t${s.lat}\t${s.lon}\t${s.t}\t${if (s.flag) 1 else 0}\t${s.acc}\n"

    /** Pairs a reading with the GPS fix closest in time to when it was measured (atEl = elapsed-realtime ms). */
    fun record(kind: String, id: String, label: String, rssi: Int, flag: Boolean, atEl: Long = android.os.SystemClock.elapsedRealtime()) {
        liveMap["$kind|$id"] = Live(kind, id, label, rssi, System.currentTimeMillis())
        val f = LocationTracker.nearest(atEl) ?: return
        if (f.acc > 25f) return
        com.example.secmon.core.PerfAudit.count("samples.saved")
        val now = System.currentTimeMillis()
        val t = now - (android.os.SystemClock.elapsedRealtime() - atEl)
        val k = "$kind|$id"
        val prev = lastBy[k]
        if (prev != null && abs(t - prev.t) < 8_000 &&
            Geo.dist(prev.lat, prev.lon, f.lat, f.lon) < 4 && abs(prev.rssi - rssi) < 4
        ) return
        val s = S(kind, id, label, rssi, f.lat, f.lon, t, flag, f.acc)
        lastBy[k] = s
        synchronized(all) {
            all.add(s)
            if (all.size > CAP) all.subList(0, 2000).clear()
        }
        io.execute { runCatching { file?.appendText(line(s)) } }
        if (now - lastTick > 3000) {
            lastTick = now
            version.value = version.value + 1
        }
    }

    fun samples(): List<S> = synchronized(all) { ArrayList(all) }

    private val cache = ConcurrentHashMap<String, Pair<Int, Est>>()

    fun invalidate() {
        cache.clear()
        version.value = version.value + 1
    }

    /**
     * Best guess of where each signal source is. With enough samples spread around the source, it fits a
     * signal-strength model (no assumptions about transmit power). With few samples it falls back to an
     * average of where the signal was heard, weighted toward the strongest readings.
     * Heavy: call from a background thread.
     */
    fun estimates(): List<Est> {
        val snap = samples()
        return snap.groupBy { it.kind + "|" + it.id }.map { (key, l) ->
            val c = cache[key]
            if (c != null && l.size >= c.first && l.size - c.first < 5) c.second
            else estimate(l).also { cache[key] = l.size to it }
        }
    }

    private fun estimate(all: List<S>): Est {
        val last = all.last()
        val kind = last.kind
        val best = all.maxOf { it.rssi }
        val use = all.filter { it.rssi >= best - 22 }.sortedByDescending { it.rssi }.take(120)
        var sw = 0.0
        var sla = 0.0
        var slo = 0.0
        for (s in use) {
            val a = max(3f, s.acc).toDouble()
            val w = 10.0.pow(s.rssi / 10.0) / (a * a)
            sw += w; sla += w * s.lat; slo += w * s.lon
        }
        val cLat = sla / sw
        val cLon = slo / sw
        val mLon = 111320.0 * cos(Math.toRadians(cLat))
        val xs = DoubleArray(use.size) { (use[it].lon - cLon) * mLon }
        val ys = DoubleArray(use.size) { (use[it].lat - cLat) * 110540.0 }
        var ext = 0.0
        val cells = HashSet<Long>()
        for (i in use.indices) {
            ext = max(ext, hypot(xs[i], ys[i]))
            cells.add(Math.floor(xs[i] / 5.0).toLong() * 100000L + Math.floor(ys[i] / 5.0).toLong())
        }
        val picked = ArrayList<S>()
        for (s in all) {
            if (picked.none { Geo.dist(it.lat, it.lon, s.lat, s.lon) <= 10.0 }) {
                picked.add(s)
                if (picked.size >= 3) break
            }
        }
        val located = picked.size >= 3
        val n = if (kind == "BLE") 2.4 else 2.8
        val p0 = if (kind == "BLE") -59.0 else -40.0
        var ex = 0.0
        var ey = 0.0
        var method = "centroid"
        var err: Double

        if (located && kind != "CELL" && use.size >= 6 && ext >= 12.0 && cells.size >= 4) {
            fun cost(x: Double, y: Double): Double {
                var sA = 0.0
                for (i in use.indices) sA += use[i].rssi + 10 * n * log10(max(1.0, hypot(x - xs[i], y - ys[i])))
                val a = sA / use.size
                var c = 0.0
                for (i in use.indices) {
                    val r = use[i].rssi - (a - 10 * n * log10(max(1.0, hypot(x - xs[i], y - ys[i]))))
                    c += r * r
                }
                return c / use.size
            }
            val half = min(60.0, ext + 25.0)
            var bx = 0.0
            var by = 0.0
            var bc = Double.MAX_VALUE
            var gx = -half
            while (gx <= half) {
                var gy = -half
                while (gy <= half) {
                    val c = cost(gx, gy)
                    if (c < bc) { bc = c; bx = gx; by = gy }
                    gy += 4.0
                }
                gx += 4.0
            }
            val cx0 = bx
            val cy0 = by
            var rx = cx0 - 4.0
            while (rx <= cx0 + 4.0) {
                var ry = cy0 - 4.0
                while (ry <= cy0 + 4.0) {
                    val c = cost(rx, ry)
                    if (c < bc) { bc = c; bx = rx; by = ry }
                    ry += 1.0
                }
                rx += 1.0
            }
            // A strong signal means the source is close to where it was heard: keep the fit within reach of that spot
            val reach0 = 10.0.pow((p0 - best) / (10 * n))
            val lim = max(10.0, 4.0 * reach0).coerceAtMost(60.0)
            val d0 = hypot(bx, by)
            if (d0 > lim) { bx *= lim / d0; by *= lim / d0 }
            ex = bx; ey = by; method = "fit"
            err = (3.0 + sqrt(bc) * 1.8 + 60.0 / (1.0 + ext / 5.0)).coerceIn(4.0, 80.0)
        } else if (!located) {
            // not enough spread to place it: only a distance from the latest reading, d = 10^((txPower - RSSI) / (10 n)), n = 2.5
            method = "range"
            err = 10.0.pow((p0 - last.rssi) / 25.0).coerceIn(3.0, 80.0)
        } else {
            val reach = 10.0.pow((p0 - best) / (10 * n))
            err = if (kind == "CELL") 150.0 else max(15.0, reach).coerceAtMost(100.0)
        }
        return Est(
            kind, last.id, last.label, cLat + ey / 110540.0, cLon + ex / mLon,
            best, all.size, all.any { it.flag }, all.minOf { it.t }, all.maxOf { it.t }, err, method, last.rssi, located
        )
    }

    /** Saves the estimated positions as GeoJSON (opens in QGIS, geojson.io, Google Earth). */
    fun exportGeoJson(ctx: Context, ests: List<Est>): String {
        if (ests.isEmpty()) return "Nothing to export yet."
        return try {
            val feats = JSONArray()
            for (e in ests) {
                feats.put(
                    JSONObject()
                        .put("type", "Feature")
                        .put("geometry", JSONObject().put("type", "Point").put("coordinates", JSONArray().put(e.lon).put(e.lat)))
                        .put(
                            "properties", JSONObject()
                                .put("kind", e.kind).put("id", e.id).put("name", e.label)
                                .put("best_dbm", e.best).put("samples", e.n).put("flagged", e.flag)
                                .put("first_heard", e.first).put("last_heard", e.last)
                                .put("estimated_error_m", Math.round(e.spreadM)).put("method", e.method)
                        )
                )
            }
            val data = JSONObject().put("type", "FeatureCollection").put("features", feats).toString(1).toByteArray()
            val name = "secmon-map-${System.currentTimeMillis() / 1000}.geojson"
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "application/geo+json")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return "Export failed."
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(data) }
                "Saved ${ests.size} points to Downloads/$name"
            } else {
                val f = File(ctx.getExternalFilesDir(null), name)
                f.writeBytes(data)
                "Saved ${ests.size} points to ${f.absolutePath}"
            }
        } catch (e: Exception) {
            "Export failed: ${e.message}"
        }
    }
}
