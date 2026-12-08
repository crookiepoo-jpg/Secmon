package com.example.secmon.geo

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Describes what public map data says is around a signal source: the street, named public places and businesses,
 * and whether a Wi-Fi name looks like one of them. Houses are never matched to a street number.
 */
object PlaceContext {
    private val RESIDENTIAL = setOf(
        "house", "residential", "apartments", "detached", "semidetached_house", "terrace",
        "bungalow", "dormitory", "static_caravan", "cabin", "farm"
    )

    private fun centre(f: OsmFetcher.Feature): DoubleArray {
        val n = f.pts.size / 2
        var la = 0.0
        var lo = 0.0
        for (i in 0 until n) { la += f.pts[2 * i]; lo += f.pts[2 * i + 1] }
        return doubleArrayOf(la / n, lo / n)
    }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** Shortest distance in metres from a point to a road line. */
    private fun roadDist(f: OsmFetcher.Feature, lat: Double, lon: Double): Double {
        val mLon = 111320.0 * Math.cos(Math.toRadians(lat))
        val n = f.pts.size / 2
        var best = Double.MAX_VALUE
        for (i in 0 until n - 1) {
            val ax = (f.pts[2 * i + 1] - lon) * mLon
            val ay = (f.pts[2 * i] - lat) * 110540.0
            val bx = (f.pts[2 * i + 3] - lon) * mLon
            val by = (f.pts[2 * i + 2] - lat) * 110540.0
            val dx = bx - ax
            val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else max(0.0, min(1.0, -(ax * dx + ay * dy) / len2))
            val px = ax + t * dx
            val py = ay + t * dy
            best = min(best, Math.sqrt(px * px + py * py))
        }
        return best
    }

    fun lines(d: OsmFetcher.MapData, lat: Double, lon: Double, ssid: String?): List<String> {
        val out = ArrayList<String>()

        var street: String? = null
        var sd = Double.MAX_VALUE
        for (f in d.features) {
            if (f.kind != "ROAD" || f.name.isEmpty()) continue
            val dd = roadDist(f, lat, lon)
            if (dd < sd) { sd = dd; street = f.name }
        }
        if (street != null && sd < 120) out.add("street: $street, ${sd.roundToInt()} m away")

        class Cand(val f: OsmFetcher.Feature, val dist: Double)
        val cands = ArrayList<Cand>()
        for (f in d.features) {
            if (f.name.isEmpty()) continue
            val ok = f.kind == "POI" || (f.kind == "BUILDING" && f.sub !in RESIDENTIAL)
            if (!ok) continue
            val c = if (f.pts.size == 2) f.pts else centre(f)
            cands.add(Cand(f, Geo.dist(lat, lon, c[0], c[1])))
        }
        cands.sortBy { it.dist }

        val near = cands.filter { it.dist <= 80 }.take(3)
        for (c in near) {
            val a = if (c.f.addr.isNotEmpty()) ", ${c.f.addr}" else ""
            out.add("place: ${c.f.name} (${c.f.sub}), ${c.dist.roundToInt()} m$a")
        }

        val s = ssid?.let { norm(it) }.orEmpty()
        if (s.length >= 4) {
            val m = cands.firstOrNull { c ->
                c.dist <= 200 && norm(c.f.name).let { n -> n.length >= 4 && (s.contains(n) || n.contains(s)) }
            }
            if (m != null) out.add("Wi-Fi name resembles public place \"${m.f.name}\", ${m.dist.roundToInt()} m away")
        }
        if (out.isEmpty()) out.add("no named public places or streets nearby in map data")
        return out
    }
}
