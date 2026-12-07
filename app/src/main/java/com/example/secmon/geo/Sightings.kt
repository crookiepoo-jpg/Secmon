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
import kotlin.math.pow
import kotlin.math.sqrt

/** Every Wi-Fi, BLE and cell signal heard, stamped with where the phone was. Saved on the device between sessions. */
object Sightings {
    data class S(val kind: String, val id: String, val label: String, val rssi: Int, val lat: Double, val lon: Double, val t: Long, val flag: Boolean)
    data class Est(
        val kind: String, val id: String, val label: String, val lat: Double, val lon: Double,
        val best: Int, val n: Int, val flag: Boolean, val first: Long, val last: Long, val spreadM: Double
    )

    private const val CAP = 20000
    private val all = ArrayList<S>()
    private val lastBy = ConcurrentHashMap<String, S>()
    private val io = Executors.newSingleThreadExecutor()
    private var file: File? = null
    @Volatile private var lastTick = 0L
    val version = MutableStateFlow(0)

    fun attach(ctx: Context) {
        val f = File(ctx.filesDir, "sightings.tsv")
        file = f
        if (!f.exists()) return
        val loaded = ArrayList<S>()
        runCatching {
            f.forEachLine { line ->
                val p = line.split('\t')
                if (p.size >= 8) runCatching {
                    loaded.add(S(p[0], p[1], p[2], p[3].toInt(), p[4].toDouble(), p[5].toDouble(), p[6].toLong(), p[7] == "1"))
                }
            }
        }
        val keep = if (loaded.size > CAP) loaded.subList(loaded.size - CAP, loaded.size).toList() else loaded
        synchronized(all) { all.addAll(keep) }
        if (loaded.size > CAP) runCatching { f.writeText(keep.joinToString("") { line(it) }) }
        version.value = version.value + 1
    }

    private fun line(s: S) =
        "${s.kind}\t${s.id}\t${s.label.replace(Regex("[\t\r\n]"), " ")}\t${s.rssi}\t${s.lat}\t${s.lon}\t${s.t}\t${if (s.flag) 1 else 0}\n"

    fun record(kind: String, id: String, label: String, rssi: Int, flag: Boolean) {
        val f = LocationTracker.fix.value ?: return
        val now = System.currentTimeMillis()
        if (f.acc > 60f || now - f.rx > 60_000) return
        val k = "$kind|$id"
        val prev = lastBy[k]
        if (prev != null && now - prev.t < 15_000 &&
            Geo.dist(prev.lat, prev.lon, f.lat, f.lon) < 8 && abs(prev.rssi - rssi) < 6
        ) return
        val s = S(kind, id, label, rssi, f.lat, f.lon, now, flag)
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

    /** Best guess of where each signal source is: positions where you heard it, weighted toward the strongest readings. */
    fun estimates(): List<Est> {
        val snap = samples()
        return snap.groupBy { it.kind + "|" + it.id }.map { (_, l) ->
            var sw = 0.0
            var sla = 0.0
            var slo = 0.0
            for (s in l) {
                val w = 10.0.pow(s.rssi / 10.0)
                sw += w; sla += w * s.lat; slo += w * s.lon
            }
            val lat = sla / sw
            val lon = slo / sw
            var v = 0.0
            for (s in l) {
                val d = Geo.dist(lat, lon, s.lat, s.lon)
                v += d * d
            }
            val last = l.last()
            Est(
                last.kind, last.id, last.label, lat, lon,
                l.maxOf { it.rssi }, l.size, l.any { it.flag }, l.minOf { it.t }, l.maxOf { it.t }, sqrt(v / l.size)
            )
        }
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
                                .put("position_spread_m", Math.round(e.spreadM))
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
