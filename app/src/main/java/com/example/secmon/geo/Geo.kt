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

/** Pure decisions for the tactical map defaults, kept testable off-device. */
object MapDefaults {
    val ALL_LAYERS = setOf("WIFI", "BLE", "CELL", "LAN", "CAM", "BLD", "ROAD", "HEAT", "POI", "LBL", "GRID")
    val PRESETS: Map<String, Set<String>> = mapOf(
        "ALL" to ALL_LAYERS,
        "THREATS" to setOf("WIFI", "BLE", "CELL", "LAN", "CAM", "BLD", "ROAD", "LBL", "GRID"),
        "INFRA" to setOf("CAM", "BLD", "ROAD", "POI", "LBL", "GRID")
    )
    /** Pre-v0.46 a saved "none" often came from cycling the old Base chip, not a deliberate choice.
     *  Migrate it once to Hybrid; after migration an explicit Off is respected. */
    fun resolveBase(saved: String?, migrated: Boolean, hasGoogleKey: Boolean): String = when {
        saved == null -> "hybrid"
        saved == "carto" -> "edark"
        saved == "none" && !migrated -> "hybrid"
        (saved == "gsat" || saved == "groad") && !hasGoogleKey -> "hybrid"
        else -> saved
    }
    fun encodeLayers(layers: Set<String>): String = layers.filter { it in ALL_LAYERS }.sorted().joinToString(",")
    fun decodeLayers(saved: String?): Set<String> =
        if (saved.isNullOrBlank()) ALL_LAYERS else saved.split(",").map { it.trim() }.filter { it in ALL_LAYERS }.toSet()
    /** Focus range Cody asked for: 100 ft to 2 blocks, larger ranges still available. */
    fun resolveRadius(saved: Int): Int = if (saved in listOf(30, 100, 200, 300, 400, 500, 600)) saved else 200
    /** USGS imagery 404s above z16 (verified live Dec 2026). */
    const val USGS_MAX_ZOOM = 16
    const val DEFAULT_BASE = "hybrid"
}

/** Web-mercator tile math, pure so unit tests never touch Android. */
object TileMath {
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
}

/** MGRS grid reference (WGS84 UTM), e.g. 18S UJ 23371 07395. Pure math, no network. */
object Mgrs {
    private val bands = "CDEFGHJKLMNPQRSTUVWXX"
    private val colLetters = listOf("ABCDEFGH", "JKLMNPQR", "STUVWXYZ")
    private val rowLetters = listOf("ABCDEFGHJKLMNPQRSTUV", "FGHJKLMNPQRSTUVABCDE")
    fun format(latIn: Double, lonIn: Double): String {
        if (latIn < -80.0 || latIn > 84.0) return "polar"
        var lon = lonIn
        while (lon < -180.0) lon += 360.0
        while (lon >= 180.0) lon -= 360.0
        var zone = floor((lon + 180.0) / 6.0).toInt() + 1
        // Norway / Svalbard zone exceptions
        if (latIn >= 56.0 && latIn < 64.0 && lon >= 3.0 && lon < 12.0) zone = 32
        if (latIn >= 72.0 && latIn < 84.0) {
            zone = when {
                lon >= 0.0 && lon < 9.0 -> 31
                lon >= 9.0 && lon < 21.0 -> 33
                lon >= 21.0 && lon < 33.0 -> 35
                lon >= 33.0 && lon < 42.0 -> 37
                else -> zone
            }
        }
        val band = bands[floor((latIn + 80.0) / 8.0).toInt().coerceIn(0, 19)]
        // UTM forward projection (WGS84)
        val a = 6378137.0; val f = 1.0 / 298.257223563
        val k0 = 0.9996
        val e2 = f * (2 - f); val ep2 = e2 / (1 - e2)
        val latR = Math.toRadians(latIn)
        val lonR = Math.toRadians(lon)
        val lon0 = Math.toRadians((zone - 1) * 6 - 180 + 3.0)
        val sinLat = kotlin.math.sin(latR); val cosLat = kotlin.math.cos(latR); val tanLat = kotlin.math.tan(latR)
        val n = a / sqrt(1 - e2 * sinLat * sinLat)
        val t = tanLat * tanLat
        val c = ep2 * cosLat * cosLat
        val aa = cosLat * (lonR - lon0)
        val m = a * ((1 - e2 / 4 - 3 * e2 * e2 / 64 - 5 * e2 * e2 * e2 / 256) * latR -
            (3 * e2 / 8 + 3 * e2 * e2 / 32 + 45 * e2 * e2 * e2 / 1024) * kotlin.math.sin(2 * latR) +
            (15 * e2 * e2 / 256 + 45 * e2 * e2 * e2 / 1024) * kotlin.math.sin(4 * latR) -
            (35 * e2 * e2 * e2 / 3072) * kotlin.math.sin(6 * latR))
        var easting = k0 * n * (aa + (1 - t + c) * aa * aa * aa / 6 +
            (5 - 18 * t + t * t + 72 * c - 58 * ep2) * aa * aa * aa * aa * aa / 120) + 500000.0
        var northing = k0 * (m + n * tanLat * (aa * aa / 2 +
            (5 - t + 9 * c + 4 * c * c) * aa * aa * aa * aa / 24 +
            (61 - 58 * t + t * t + 600 * c - 330 * ep2) * aa * aa * aa * aa * aa * aa / 720))
        if (latIn < 0) northing += 10000000.0
        val col = floor(easting / 100000.0).toInt() // 1..8
        val row = floor(northing / 100000.0).toInt() % 20
        val colLetter = colLetters[(zone - 1) % 3][(col - 1).coerceIn(0, 7)]
        val rowLetter = rowLetters[(zone - 1) % 2][row]
        val e5 = floor(easting % 100000.0).toInt()
        val n5 = floor(northing % 100000.0).toInt()
        return String.format(Locale.US, "%d%c %c%c %05d %05d", zone, band, colLetter, rowLetter, e5, n5)
    }
}
