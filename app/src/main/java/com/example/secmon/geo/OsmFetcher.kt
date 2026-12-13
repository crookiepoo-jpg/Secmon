package com.example.secmon.geo

import android.content.Context
import com.example.secmon.core.DebugLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/** Downloads street, building and landmark data from OpenStreetMap (Overpass API) and keeps a copy for offline use. */
object OsmFetcher {
    class Feature(val kind: String, val sub: String, val name: String, val info: String, val pts: DoubleArray, val addr: String = "")
    class MapData(val features: List<Feature>, val source: String, val lat0: Double, val lon0: Double, val radius: Int)

    // Order matters: the kumi/private.coffee mirrors were returning runtime-error pages in Dec 2026
    // while overpass-api.de answered (slowly). Main server first, mirrors as fallback.
    private val endpoints = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
        "https://overpass.nchc.org.tw/api/interpreter"
    )

    private fun bbox(lat: Double, lon: Double, r: Int): String {
        val dLat = r / 110540.0
        val dLon = r / (111320.0 * Math.cos(Math.toRadians(lat)))
        return "(" + String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", lat - dLat, lon - dLon, lat + dLat, lon + dLon) + ")"
    }

    /** Essential geometry first: buildings (incl. multipolygon relations), roads, water, parks, rail,
     *  cameras/towers/signals. Kept lean so a busy Overpass server can answer inside the timeout. */
    private fun query(lat: Double, lon: Double, r: Int): String {
        val a = bbox(lat, lon, r)
        return "[out:json][timeout:25];(" +
            "way[\"building\"]$a;relation[\"building\"]$a;way[\"highway\"]$a;way[\"waterway\"]$a;way[\"natural\"=\"water\"]$a;" +
            "way[\"leisure\"~\"park|garden|pitch|playground|golf_course\"]$a;" +
            "way[\"landuse\"~\"grass|recreation_ground|forest|meadow|basin|reservoir\"]$a;" +
            "way[\"power\"~\"line|minor_line\"]$a;way[\"railway\"~\"rail|tram|light_rail|subway\"]$a;" +
            "node[\"man_made\"~\"surveillance|mast|tower|antenna|communications_tower\"]$a;" +
            "node[\"tower:type\"=\"communication\"]$a;" +
            "node[\"highway\"~\"traffic_signals|bus_stop\"]$a;" +
            ");out geom qt;"
    }

    /** Places are enrichment: fetched separately, merged best-effort, never block buildings/roads. */
    private fun poiQuery(lat: Double, lon: Double, r: Int): String {
        val a = bbox(lat, lon, r)
        return "[out:json][timeout:15];(node[\"amenity\"]$a;node[\"shop\"]$a;node[\"emergency\"]$a;);out geom qt;"
    }

    /** Parses a server reply, rejecting error pages and server-side runtime errors so they are never cached. */
    private fun parseChecked(text: String): List<Feature> {
        val t = text.trimStart()
        if (!t.startsWith("{")) {
            val msg = t.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").replace("OSM3S Response The data included in this document is from www.openstreetmap.org. The data is made available under ODbL.", "").trim().take(240)
            throw IOException("map server sent an error page: $msg")
        }
        val remark = JSONObject(t).optString("remark", "")
        if (remark.contains("error", true) || remark.contains("timed out", true) || remark.contains("out of memory", true)) {
            throw IOException("map server: ${remark.take(120)}")
        }
        return parse(t)
    }

    fun fetch(ctx: Context, lat: Double, lon: Double, r: Int, force: Boolean = false): MapData {
        val dir = File(ctx.cacheDir, "osm").apply { mkdirs() }
        val key = "v4_${Math.round(lat * 1200)}_${Math.round(lon * 1200)}_$r.json"
        val f = File(dir, key)
        val fresh = !force && f.exists() && System.currentTimeMillis() - f.lastModified() < 7L * 24 * 3600 * 1000
        if (fresh) {
            try {
                return MapData(parseChecked(f.readText()), "saved copy", lat, lon, r)
            } catch (e: Exception) {
                f.delete()
            }
        }
        var err: Exception? = null
        DebugLog.d("map", "download r=$r m at ${String.format(Locale.US, "%.5f,%.5f", lat, lon)}")
        for (round in 1..2) for (ep in endpoints) {
            for (attempt in 1..1) {
                try {
                    val t0 = System.currentTimeMillis()
                    var text = post(ep, query(lat, lon, r))
                    var feats = parseChecked(text)
                    runCatching {
                        // places on their own query: a failure here never costs buildings/roads
                        val t2 = post(ep, poiQuery(lat, lon, r))
                            val extra = parseChecked(t2)
                            if (extra.isNotEmpty()) {
                                val j1 = JSONObject(text)
                                val arr = j1.optJSONArray("elements") ?: JSONArray()
                                val a2 = JSONObject(t2).optJSONArray("elements") ?: JSONArray()
                                for (q in 0 until a2.length()) arr.put(a2.get(q))
                                j1.put("elements", arr)
                                text = j1.toString()
                                feats = parseChecked(text)
                            }
                    }
                    f.writeText(text)
                    com.example.secmon.core.PerfAudit.count("map.downloads")
                    DebugLog.d(
                        "map",
                        "ok ${feats.size} features (${feats.count { it.kind == "BUILDING" }} buildings, ${feats.count { it.kind == "ROAD" }} roads), " +
                            "${text.length / 1024} KB, ${System.currentTimeMillis() - t0} ms from $ep"
                    )
                    return MapData(feats, "live", lat, lon, r)
                } catch (e: Exception) {
                    err = e
                    DebugLog.w("map", "$ep round $round: ${e.message}")
                    Thread.sleep(if (round == 1) 800L else 2500L)
                }
            }
        }
        if (f.exists()) {
            try {
                return MapData(parseChecked(f.readText()), "offline, older copy", lat, lon, r)
            } catch (e: Exception) {
                f.delete()
            }
        }
        throw IOException(err?.message ?: "no connection")
    }

    private fun post(endpoint: String, q: String): String {
        val c = URL(endpoint).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 15_000
            c.readTimeout = 45_000
            c.setRequestProperty("User-Agent", "SecMon/0.46 (android security monitor)")
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write(("data=" + URLEncoder.encode(q, "UTF-8")).toByteArray()) }
            if (c.responseCode != 200) throw IOException("map server answered ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private val infoKeys = listOf("operator", "brand", "direction", "surveillance", "surveillance:zone", "camera:type", "height", "opening_hours")

    fun parse(json: String): List<Feature> {
        val arr = JSONObject(json).optJSONArray("elements") ?: return emptyList()
        val out = ArrayList<Feature>()
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            val tags = e.optJSONObject("tags") ?: JSONObject()
            val name = tags.optString("name", "")
            val info = infoKeys.mapNotNull { k -> tags.optString(k, "").takeIf { it.isNotEmpty() }?.let { "$k=$it" } }.joinToString(", ")
            val addr = listOf(tags.optString("addr:housenumber", ""), tags.optString("addr:street", "")).filter { it.isNotEmpty() }.joinToString(" ")
            if (e.optString("type") == "node") {
                val c = classifyNode(tags) ?: continue
                out.add(Feature(c.first, c.second, name, info, doubleArrayOf(e.optDouble("lat"), e.optDouble("lon")), addr))
            } else if (e.optString("type") == "relation") {
                // Multipolygon buildings: each outer member ring is a footprint.
                val c = classifyWay(tags) ?: continue
                val members = e.optJSONArray("members") ?: continue
                for (m in 0 until members.length()) {
                    val mem = members.optJSONObject(m) ?: continue
                    if (mem.optString("role") == "inner") continue
                    val g = mem.optJSONArray("geometry") ?: continue
                    if (g.length() < 3) continue
                    val pts = DoubleArray(g.length() * 2)
                    for (j in 0 until g.length()) {
                        val pt = g.getJSONObject(j)
                        pts[2 * j] = pt.getDouble("lat")
                        pts[2 * j + 1] = pt.getDouble("lon")
                    }
                    out.add(Feature(c.first, c.second, name, info, pts, addr))
                }
            } else {
                val g = e.optJSONArray("geometry") ?: continue
                if (g.length() < 2) continue
                val c = classifyWay(tags) ?: continue
                val pts = DoubleArray(g.length() * 2)
                for (j in 0 until g.length()) {
                    val p = g.getJSONObject(j)
                    pts[2 * j] = p.getDouble("lat")
                    pts[2 * j + 1] = p.getDouble("lon")
                }
                out.add(Feature(c.first, c.second, name, info, pts, addr))
            }
        }
        return out
    }

    private fun classifyWay(t: JSONObject): Pair<String, String>? {
        fun v(k: String) = t.optString(k, "")
        return when {
            v("building").isNotEmpty() -> "BUILDING" to v("building")
            v("highway").isNotEmpty() -> "ROAD" to v("highway")
            v("waterway").isNotEmpty() -> "STREAM" to v("waterway")
            v("natural") == "water" || v("landuse") == "basin" || v("landuse") == "reservoir" -> "WATER" to "water"
            v("leisure").isNotEmpty() || v("landuse").isNotEmpty() -> "PARK" to (v("leisure") + v("landuse"))
            v("power").isNotEmpty() -> "POWER" to v("power")
            v("railway").isNotEmpty() -> "RAIL" to v("railway")
            else -> null
        }
    }

    private fun classifyNode(t: JSONObject): Pair<String, String>? {
        fun v(k: String) = t.optString(k, "")
        val mm = v("man_made")
        return when {
            mm == "surveillance" -> "CAMERA" to v("surveillance:type").ifEmpty { v("camera:type").ifEmpty { "camera" } }
            mm in setOf("mast", "tower", "antenna", "communications_tower") || v("tower:type") == "communication" -> "TOWER" to mm.ifEmpty { "communication" }
            v("highway") == "traffic_signals" -> "SIGNAL" to "traffic signal"
            v("highway") == "bus_stop" -> "TRANSIT" to "bus stop"
            v("amenity").isNotEmpty() -> "POI" to v("amenity")
            v("shop").isNotEmpty() -> "POI" to v("shop")
            v("emergency").isNotEmpty() -> "POI" to v("emergency")
            else -> null
        }
    }
}
