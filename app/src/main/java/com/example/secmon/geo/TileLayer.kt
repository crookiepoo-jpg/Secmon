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
    /** A transparent reference layer drawn over a base (street names and boundaries on satellite). */
    class Overlay(val id: String, val url: String, val maxZoom: Int)

    class Provider(
        val id: String, val label: String, val url: String, val attr: String,
        val maxZoom: Int, val disk: Boolean, val dim: Float, val needsKey: Boolean = false, val gType: String? = null,
        val desc: String = "", val overlays: List<Overlay> = emptyList()
    )

    private val esriImagery =
        "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
    private val esriLabels = listOf(
        Overlay(
            "esri-roads",
            "https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Transportation/MapServer/tile/{z}/{y}/{x}", 19
        ),
        Overlay(
            "esri-places",
            "https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Boundaries_and_Places/MapServer/tile/{z}/{y}/{x}", 19
        )
    )

    // Hybrid first: it is the fresh-install default, the Google-Maps-style satellite + labels view, no key needed.
    val providers = listOf(
        Provider(
            "hybrid", "Hybrid", esriImagery,
            "Imagery (c) Esri, Maxar, Earthstar Geographics; labels Esri, HERE, Garmin, (c) OpenStreetMap contributors",
            19, true, 0.12f, desc = "Satellite with street and place labels. No key needed.", overlays = esriLabels
        ),
        Provider(
            "estreet", "Streets",
            "https://server.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile/{z}/{y}/{x}",
            "Esri, HERE, Garmin, (c) OpenStreetMap contributors", 19, true, 0.22f,
            desc = "Classic street map with road names and addresses."
        ),
        Provider(
            "esri", "Satellite", esriImagery,
            "Imagery (c) Esri, Maxar, Earthstar Geographics", 19, true, 0.18f,
            desc = "Aerial photos only, no labels."
        ),
        Provider(
            "edark", "Dark gray",
            "https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Dark_Gray_Base/MapServer/tile/{z}/{y}/{x}",
            "Esri, HERE, Garmin, (c) OpenStreetMap contributors", 16, true, 0f,
            desc = "Muted dark basemap; signals stand out."
        ),
        Provider(
            "usgs", "USGS imagery",
            "https://basemap.nationalmap.gov/arcgis/rest/services/USGSImageryOnly/MapServer/tile/{z}/{y}/{x}",
            "USGS The National Map (US only)", MapDefaults.USGS_MAX_ZOOM, true, 0.18f,
            desc = "US government aerial imagery, often sharper in rural areas."
        ),
        Provider("gsat", "Google hybrid", "", "Imagery and map data (c) Google", 20, false, 0.3f, true, "satellite",
            desc = "Google satellite + labels. Needs your own Google API key; tiles stay in memory only."),
        Provider("groad", "Google roads", "", "Map data (c) Google", 20, false, 0.2f, true, "roadmap",
            desc = "Google street map. Needs your own Google API key; tiles stay in memory only."),
        Provider("none", "Off", "", "", 0, false, 0f,
            desc = "No photo or street tiles; OpenStreetMap lines and signals only.")
    )

    val base = MutableStateFlow(providers[0])
    val version = MutableStateFlow(0)
    /** Tile pipeline health for the map status readout: a blank map must explain itself. */
    data class Stats(val loaded: Int = 0, val failed: Int = 0, val lastError: String = "")
    val stats = MutableStateFlow(Stats())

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
        // Fresh install starts on Hybrid. A pre-v0.46 saved "none" is migrated once: it usually came
        // from cycling the old Base chip past Off, and silently defeated the street-map default.
        // After migration an explicit Off choice is respected.
        val migrated = p.getBoolean("base_migrated_v46", false)
        val id = MapDefaults.resolveBase(p.getString("base", null), migrated, googleKey().isNotEmpty())
        base.value = providers.firstOrNull { it.id == id } ?: providers.first { it.id == "hybrid" }
        p.edit().putBoolean("base_migrated_v46", true).putString("base", base.value.id).apply()
        pruneDisk()
    }

    fun googleKey(): String = prefs?.getString("google_key", "").orEmpty()

    fun setKey(key: String) {
        prefs?.edit()?.putString("google_key", key.trim())?.apply()
        sessions.clear()
        if (key.isBlank() && base.value.needsKey) setBase("hybrid")
        DebugLog.d("tiles", if (key.isBlank()) "google key cleared" else "google key saved")
    }

    fun available(): List<Provider> = providers.filter { !it.needsKey || googleKey().isNotEmpty() }

    fun setBase(id: String): Provider {
        val p = available().firstOrNull { it.id == id } ?: providers.first { it.id == "hybrid" }
        base.value = p
        prefs?.edit()?.putString("base", p.id)?.putBoolean("base_migrated_v46", true)?.apply()
        version.value = version.value + 1
        return p
    }

    fun status(): String =
        "base: ${base.value.label} (${base.value.id})\nGoogle key: ${if (googleKey().isEmpty()) "not set" else "set"}\n" +
            "tiles loaded ${stats.value.loaded}, failed ${stats.value.failed}" +
            (if (stats.value.lastError.isNotEmpty()) " (last: ${stats.value.lastError})" else "") + "\nchoices: " + providers.joinToString { it.id + if (it.needsKey && googleKey().isEmpty()) " (needs key)" else "" }

    // ---- tile math (web mercator) ----
    fun lonOf(x: Double, z: Int) = TileMath.lonOf(x, z)
    fun latOf(y: Double, z: Int) = TileMath.latOf(y, z)
    fun tileX(lon: Double, z: Int) = TileMath.tileX(lon, z)
    fun tileY(lat: Double, z: Int) = TileMath.tileY(lat, z)

    // ---- loading ----
    /** Returns the tile if it is in memory, otherwise starts loading it and returns null. */
    fun get(p: Provider, z: Int, x: Int, y: Int): ImageBitmap? = getTile(p.id, p, null, z, x, y)

    /** Same as get(), for a provider's transparent reference overlay (labels over satellite). */
    fun getOverlay(p: Provider, o: Overlay, z: Int, x: Int, y: Int): ImageBitmap? = getTile(o.id, p, o, z, x, y)

    private fun getTile(cacheId: String, p: Provider, o: Overlay?, z: Int, x: Int, y: Int): ImageBitmap? {
        val key = "$cacheId/$z/$x/$y"
        synchronized(mem) { mem[key] }?.let { return it }
        val failed = failedAt[key]
        if (failed != null && System.currentTimeMillis() - failed < 30_000L) return null
        if (!pending.add(key)) return null
        pool.execute {
            try {
                val bmp = load(cacheId, p, o, z, x, y)
                synchronized(mem) { mem[key] = bmp }
                stats.value = stats.value.copy(loaded = stats.value.loaded + 1)
                failedAt.remove(key)
                main.removeCallbacks(tick)
                main.postDelayed(tick, 120L)
            } catch (e: Exception) {
                failedAt[key] = System.currentTimeMillis()
                stats.value = stats.value.copy(failed = stats.value.failed + 1, lastError = e.message ?: "tile failed")
                DebugLog.w("tiles", "$cacheId $z/$x/$y: ${e.message}")
            } finally {
                pending.remove(key)
            }
        }
        return null
    }

    private fun decode(bytes: ByteArray): ImageBitmap =
        (BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw java.io.IOException("bad image")).asImageBitmap()

    private fun load(cacheId: String, p: Provider, o: Overlay?, z: Int, x: Int, y: Int): ImageBitmap {
        val file = if (p.disk) File(cacheRoot, "${cacheId}_${z}_${x}_$y.img") else null
        if (file != null && file.exists() && System.currentTimeMillis() - file.lastModified() < 30L * 24 * 3600 * 1000) {
            runCatching { return decode(file.readBytes()) }
            file.delete()
        }
        val bytes = download(urlFor(p, o, z, x, y), p)
        PerfAudit.count("tiles.fetched")
        if (file != null) runCatching { file.writeBytes(bytes) }
        return decode(bytes)
    }

    private fun urlFor(p: Provider, o: Overlay?, z: Int, x: Int, y: Int): String {
        if (o != null) return o.url.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")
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
