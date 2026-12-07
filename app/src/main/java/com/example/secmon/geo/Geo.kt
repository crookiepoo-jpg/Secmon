package com.example.secmon.geo

import kotlin.math.atan2
import kotlin.math.cos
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
}
