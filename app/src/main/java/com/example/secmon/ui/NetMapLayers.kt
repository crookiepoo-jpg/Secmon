package com.example.secmon.ui

import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * GEOINT-style layer model for the abstract Network map.
 *
 * Positions on this map are relational only: ring/angle encode trust and
 * grouping, never physical location. Grid coordinates below are arbitrary
 * relative units derived from the ring-layout math (centre = 0,0, edge = ±50),
 * not latitude/longitude. No geo APIs, no location permission.
 *
 * Pure Kotlin (no Android imports) so the math is unit-tested in CI.
 */
enum class MapLayer(val id: String, val label: String, val alwaysOn: Boolean = false) {
    TOPOLOGY("topology", "Topology", alwaysOn = true),
    THREAT("threat", "Threat"),
    APPROVAL("approval", "Approval"),
    ACTIVITY("activity", "Activity"),
    TRAILS("trails", "Trails"),
    SEGMENTS("segments", "Segments"),
    SWEEP("sweep", "Sweep");

    companion object {
        fun byId(id: String): MapLayer? = entries.firstOrNull { it.id == id }
        /** Layers on for a fresh install: everything informative, sweep off (motion on request). */
        val DEFAULTS: Set<MapLayer> = setOf(TOPOLOGY, THREAT, APPROVAL, ACTIVITY, TRAILS, SEGMENTS)
    }
}

/** Persisted layer selection: comma-joined ids. Unknown ids are dropped, topology forced on. */
object NetMapLayerPrefs {
    fun encode(layers: Set<MapLayer>): String =
        (layers + MapLayer.TOPOLOGY).sortedBy { it.ordinal }.joinToString(",") { it.id }

    fun decode(raw: String?): Set<MapLayer> {
        if (raw.isNullOrBlank()) return MapLayer.DEFAULTS
        val out = raw.split(",").mapNotNull { MapLayer.byId(it.trim()) }.toSet()
        return if (out.isEmpty()) MapLayer.DEFAULTS else out + MapLayer.TOPOLOGY
    }

    fun toggle(layers: Set<MapLayer>, layer: MapLayer): Set<MapLayer> = when {
        layer.alwaysOn -> layers + layer
        layer in layers -> layers - layer
        else -> layers + layer
    }
}

object NetMapMath {
    /** Ring layout constants (FACT from the original map): radius and capacity per ring. */
    fun ringRadius(ring: Int): Float = 0.16f + 0.105f * ring
    fun ringCapacity(ring: Int): Int = 6 + 5 * ring
    const val MAX_NODES = 48

    /**
     * Relative grid reference for a normalized canvas position (0..1, centre 0.5).
     * Units are abstract: centre is E+00 N+00, canvas edge is ±50. North is up.
     */
    fun gridRef(x: Float, y: Float): String {
        val e = ((x - 0.5f) * 100f).roundToInt()
        val n = ((0.5f - y) * 100f).roundToInt()
        return "E${signed(e)} N${signed(n)}"
    }

    private fun signed(v: Int): String = (if (v < 0) "-" else "+") + kotlin.math.abs(v).toString().padStart(2, '0')

    /** Activity heat 0..1 from last-seen age: online = 1, else exponential decay, 10-minute half-life. */
    fun heat(lastSeenMs: Long, nowMs: Long, online: Boolean): Float {
        if (online) return 1f
        val ageMin = ((nowMs - lastSeenMs).coerceAtLeast(0L)) / 60_000.0
        return exp(-0.6931471805599453 * ageMin / 10.0).toFloat().coerceIn(0f, 1f)
    }

    /** Trail tick alpha 0..1 by event age: fresh events bright, 6-hour half-life, floor for legibility. */
    fun trailAlpha(eventMs: Long, nowMs: Long): Float {
        val ageH = ((nowMs - eventMs).coerceAtLeast(0L)) / 3_600_000.0
        return (0.12 + 0.88 * exp(-0.6931471805599453 * ageH / 6.0)).toFloat().coerceIn(0f, 1f)
    }

    /**
     * Where along the hub→node spoke a historical event tick sits (0 = hub, 1 = node).
     * Newer events sit nearer the node; events older than a day collapse toward the hub.
     */
    fun trailFraction(eventMs: Long, nowMs: Long): Float {
        val ageH = ((nowMs - eventMs).coerceAtLeast(0L)) / 3_600_000.0
        return (1.0 - 0.75 * (1.0 - exp(-ageH / 12.0))).toFloat().coerceIn(0.25f, 1f)
    }

    /**
     * Segment key for cluster grouping: LAN devices group by /24 subnet, everything
     * else by its remembered network, falling back to source. Abstract grouping only.
     */
    fun segmentKey(source: String, ip: String, net: String): String {
        val parts = ip.split(".")
        if (source == "LAN" && parts.size == 4 && parts.all { it.toIntOrNull() != null }) {
            return "${parts[0]}.${parts[1]}.${parts[2]}.0/24"
        }
        if (net.isNotBlank()) return net.substringBefore("|")
        return source
    }

    /** Human age for HUD/detail readouts: "now", "4m", "3h", "2d". */
    fun ageLabel(thenMs: Long, nowMs: Long): String {
        val s = ((nowMs - thenMs).coerceAtLeast(0L)) / 1000
        return when {
            s < 60 -> "now"
            s < 3600 -> "${s / 60}m"
            s < 86_400 -> "${s / 3600}h"
            else -> "${s / 86_400}d"
        }
    }
}
