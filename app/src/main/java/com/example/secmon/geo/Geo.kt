package com.example.secmon.geo

import kotlin.math.atan2
import kotlin.math.cos
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt

/** Small flat-earth helpers. Accurate enough for a few hundred metres. */
object Geo {
    fun dist(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val dy = (la2 - la1) * 110540.0
        val dx = (lo2 - lo1) * 111320.0 * cos(Math.toRadians((la1 + la2) / 2))
        return sqrt(dx * dx + dy * dy)
    }

    fun dir(la1: Double, lo1: Double, la2: Double, lo2: Double): String {
        val dy = (la2 - la1) * 110540.0
        val dx = (lo2 - lo1) * 111320.0 * cos(Math.toRadians((la1 + la2) / 2))
        val a = (Math.toDegrees(atan2(dx, dy)) + 360.0) % 360.0
        val names = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        return names[((a + 22.5) / 45.0).toInt() % 8]
    }

    /** Initial bearing from point 1 to point 2, degrees clockwise from north (0..360). */
    fun bearing(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val dy = (la2 - la1) * 110540.0
        val dx = (lo2 - lo1) * 111320.0 * cos(Math.toRadians((la1 + la2) / 2))
        return (Math.toDegrees(atan2(dx, dy)) + 360.0) % 360.0
    }

    /** 16-point compass name for a bearing in degrees. */
    fun compass(deg: Double): String {
        val names = listOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW")
        val a = ((deg % 360.0) + 360.0) % 360.0
        return names[floor((a + 11.25) / 22.5).toInt() % 16]
    }

    /** "38.897700, -77.036500" - six decimals is about 0.1 m. */
    fun fmtCoord(lat: Double, lon: Double): String =
        String.format(Locale.US, "%.6f, %.6f", lat, lon)

    /** Degrees/minutes/seconds with hemisphere letters, e.g. 38°53'51.7"N 77°02'11.4"W. */
    fun fmtDms(lat: Double, lon: Double): String {
        fun part(v: Double, pos: String, neg: String): String {
            val a = abs(v)
            val d = floor(a).toInt()
            val mFull = (a - d) * 60.0
            val m = floor(mFull).toInt()
            val sec = (mFull - m) * 60.0
            return String.format(Locale.US, "%d°%02d'%04.1f\"", d, m, sec) + if (v >= 0) pos else neg
        }
        return part(lat, "N", "S") + " " + part(lon, "E", "W")
    }

    /**
     * Open Location Code (plus code), 10 characters: the same short code Google Maps shows.
     * Pure implementation of the public OLC grid; no key or network needed.
     */
    fun plusCode(latIn: Double, lonIn: Double): String {
        val alphabet = "23456789CFGHJMPQRVWX"
        var lat = latIn.coerceIn(-90.0, 90.0)
        if (lat == 90.0) lat = 90.0 - 0.0000001
        var lon = lonIn
        while (lon < -180.0) lon += 360.0
        while (lon >= 180.0) lon -= 360.0
        var latVal = (lat + 90.0) * 8000.0
        var lonVal = (lon + 180.0) * 8000.0
        val digits = CharArray(10)
        // Pairs from finest (last) to coarsest, alternating lat/lon like the reference encoder.
        for (i in 9 downTo 0 step 2) {
            digits[i] = alphabet[(lonVal % 20.0).toInt()]
            digits[i - 1] = alphabet[(latVal % 20.0).toInt()]
            latVal = floor(latVal / 20.0)
            lonVal = floor(lonVal / 20.0)
        }
        return String(digits, 0, 8) + "+" + String(digits, 8, 2)
    }

    /** Human distance in both units Cody uses: "85 m / 279 ft", "1.24 km / 0.77 mi". */
    fun fmtDist(m: Double): String =
        if (m < 1000.0) String.format(Locale.US, "%.0f m / %.0f ft", m, m * 3.28084)
        else String.format(Locale.US, "%.2f km / %.2f mi", m / 1000.0, m / 1609.344)
}

/** Which map labels are worth drawing at a given view radius, so labels declutter as you zoom out. */
object MapLabels {
    /** Effective radius in metres actually on screen (range preset divided by pinch zoom). */
    fun effRadius(radiusM: Int, zoom: Float): Double = radiusM / zoom.coerceAtLeast(0.1f).toDouble()
    fun roadNames(effM: Double) = effM <= 350.0
    fun minorRoadNames(effM: Double) = effM <= 160.0
    fun buildingNames(effM: Double) = effM <= 130.0
    fun placeNames(effM: Double) = effM <= 300.0
    fun areaNames(effM: Double) = effM <= 600.0
}
