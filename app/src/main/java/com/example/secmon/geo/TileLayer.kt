package com.example.secmon.geo

import android.content.Context
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.secmon.core.DebugLog
import com.example.secmon.core.PerfAudit
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Photo and street tile layers under the signal map. Esri, USGS and CARTO need no key.
 * Google tiles (Map Tiles API) need your own API key and are kept in memory only, as Google's terms require.
 */
object TileLayer {
    class Provider(
        val id: String, val label: String, val url: String, val attr: String,
        val maxZoom: Int, val disk: Boolean, val dim: Float, val needsKey: Boolean = false, val gType: String? = null
    )

    val providers = listOf(
        Provider("none", "Off", "", "", 0, false, 0f),
        Provider(
            "esri", "Satellite",
            "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}",
            "Imagery (c) Esri, Maxar, Earthstar Geographics", 19, true, 0.35f
        ),
        Provider(
            "usgs", "USGS imagery",
            "https://basemap.nationalmap.gov/arcgis/rest/services/USGSImageryOnly/MapServer/tile/{z}/{y}/{x}",
            "USGS The National Map (US only)", 18, true, 0.35f
        ),
        Provider(
            "edark", "Dark gray",
            "https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Dark_Gray_Base/MapServer/tile/{z}/{y}/{x}",
            "Esri, HERE, Garmin, (c) OpenStreetMap contributors", 16, true, 0f
        ),
        Provider(
            "estreet", "Streets",
            "https://server.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile/{z}/{y}/{x}",
            "Esri, HERE, Garmin, (c) OpenStreetMap contributors", 19, true, 0.45f
        ),
        Provider("gsat", "Google hybrid", "", "Imagery and map data (c) Google", 20, false, 0.3f, true, "satellite"),
        Provider("groad", "Google roads", "", "Map data (c) Google", 20, false, 0.2f, true, "roadmap")
    )

    val base = MutableStateFlow(providers[0])
    val version = MutableStateFlow(0)

    private var prefs: SharedPreferences? = null
    private var cacheRoot: File? = null
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(4)
    private val pending = ConcurrentHashMap.newKeySet<String>()
    private val failedAt = ConcurrentHashMap<String, Long>()
    private val sessions = ConcurrentHashMap<String, String>()
    private val mem = object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?) = size > 90
    }
    private val tick = Runnable { version.value = version.value + 1 }

    fun attach(ctx: Context) {
        val p = ctx.applicationContext.getSharedPreferences("tiles", Context.MODE_PRIVATE)
        prefs = p
        cacheRoot = File(ctx.applicationContext.cacheDir, "tiles").apply { mkdirs() }
        // CARTO tiles now need a key and returned watermarked images: drop them and move the choice to Esri dark gray
        cacheRoot?.listFiles()?.filter { it.name.startsWith("carto_") }?.forEach { it.delete() }
        val saved = p.getString("base", "none")
        val id = if (saved == "carto") "edark" else saved
        base.value = providers.firstOrNull { it.id == id && (!it.needsKey || googleKey().isNotEmpty()) } ?: providers[0]
        pruneDisk()
    }

    fun googleKey(): String = prefs?.getString("google_key", "").orEmpty()

    fun setKey(key: String) {
        prefs?.edit()?.putString("google_key", key.trim())?.apply()
        sessions.clear()
        if (key.isBlank() && base.value.needsKey) setBase("none")
        DebugLog.d("tiles", if (key.isBlank()) "google key cleared" else "google key saved")
    }

    fun available(): List<Provider> = providers.filter { !it.needsKey || googleKey().isNotEmpty() }

    fun setBase(id: String): Provider {
        val p = available().firstOrNull { it.id == id } ?: providers[0]
        base.value = p
        prefs?.edit()?.putString("base", p.id)?.apply()
        version.value = version.value + 1
        return p
    }

    fun status(): String =
        "base: ${base.value.label} (${base.value.id})\nGoogle key: ${if (googleKey().isEmpty()) "not set" else "set"}\n" +
            "choices: " + available().joinToString { it.id }

    // ---- tile math (web mercator) ----
    fun lonOf(x: Double, z: Int) = x / (1 shl z) * 360.0 - 180.0
    fun latOf(y: Double, z: Int): Double {
        val n = Math.PI - 2.0 * Math.PI * y / (1 shl z)
        return Math.toDegrees(Math.atan(Math.sinh(n)))
    }
    fun tileX(lon: Double, z: Int) = (lon + 180.0) / 360.0 * (1 shl z)
    fun tileY(lat: Double, z: Int): Double {
        val r = Math.toRadians(lat)
        return (1.0 - Math.log(Math.tan(r) + 1.0 / Math.cos(r)) / Math.PI) / 2.0 * (1 shl z)
    }

    // ---- loading ----
    /** Returns the tile if it is in memory, otherwise starts loading it and returns null. */
    fun get(p: Provider, z: Int, x: Int, y: Int): ImageBitmap? {
        val key = "${p.id}/$z/$x/$y"
        synchronized(mem) { mem[key] }?.let { return it }
        val failed = failedAt[key]
        if (failed != null && System.currentTimeMillis() - failed < 30_000L) return null
        if (!pending.add(key)) return null
        pool.execute {
            try {
                val bmp = load(p, z, x, y)
                synchronized(mem) { mem[key] = bmp }
                failedAt.remove(key)
                main.removeCallbacks(tick)
                main.postDelayed(tick, 120L)
            } catch (e: Exception) {
                failedAt[key] = System.currentTimeMillis()
                DebugLog.w("tiles", "${p.id} $z/$x/$y: ${e.message}")
            } finally {
                pending.remove(key)
            }
        }
        return null
    }

    private fun decode(bytes: ByteArray): ImageBitmap =
        (BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw java.io.IOException("bad image")).asImageBitmap()

    private fun load(p: Provider, z: Int, x: Int, y: Int): ImageBitmap {
        val file = if (p.disk) File(cacheRoot, "${p.id}_${z}_${x}_$y.img") else null
        if (file != null && file.exists() && System.currentTimeMillis() - file.lastModified() < 30L * 24 * 3600 * 1000) {
            runCatching { return decode(file.readBytes()) }
            file.delete()
        }
        val bytes = download(urlFor(p, z, x, y), p)
        PerfAudit.count("tiles.fetched")
        if (file != null) runCatching { file.writeBytes(bytes) }
        return decode(bytes)
    }

    private fun urlFor(p: Provider, z: Int, x: Int, y: Int): String {
        if (p.needsKey) {
            val s = session(p)
            return "https://tile.googleapis.com/v1/2dtiles/$z/$x/$y?session=$s&key=${googleKey()}"
        }
        return p.url.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")
    }

    private fun session(p: Provider): String {
        val t = p.gType ?: throw java.io.IOException("no map type")
        sessions[t]?.let { return it }
        return synchronized(sessions) {
            sessions[t]?.let { return@synchronized it }
            val c = URL("https://tile.googleapis.com/v1/createSession?key=${googleKey()}").openConnection() as HttpURLConnection
            try {
                c.requestMethod = "POST"
                c.doOutput = true
                c.connectTimeout = 10_000
                c.readTimeout = 15_000
                c.setRequestProperty("Content-Type", "application/json")
                val body = JSONObject().put("mapType", t).put("language", "en-US").put("region", "US")
                if (t == "satellite") body.put("layerTypes", org.json.JSONArray().put("layerRoadmap"))
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                if (c.responseCode != 200) {
                    val msg = runCatching { c.errorStream?.bufferedReader()?.readText()?.take(160) }.getOrNull().orEmpty()
                    throw java.io.IOException("Google session ${c.responseCode}: $msg")
                }
                val s = JSONObject(c.inputStream.bufferedReader().readText()).getString("session")
                sessions[t] = s
                s
            } finally {
                c.disconnect()
            }
        }
    }

    private fun download(url: String, p: Provider): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            c.setRequestProperty("User-Agent", "SecMon/0.25 (android security monitor)")
            val code = c.responseCode
            if (code != 200) {
                if (p.needsKey && (code == 400 || code == 403)) sessions.clear()
                throw java.io.IOException("tile server answered $code")
            }
            val data = c.inputStream.use { it.readBytes() }
            if (data.size > 3_000_000) throw java.io.IOException("tile too large")
            return data
        } finally {
            c.disconnect()
        }
    }

    private fun pruneDisk() {
        val dir = cacheRoot ?: return
        pool.execute {
            runCatching {
                val files = dir.listFiles() ?: return@runCatching
                var total = files.sumOf { it.length() }
                if (total > 80L * 1024 * 1024) {
                    for (f in files.sortedBy { it.lastModified() }) {
                        total -= f.length()
                        f.delete()
                        if (total < 60L * 1024 * 1024) break
                    }
                }
            }
        }
    }
}
