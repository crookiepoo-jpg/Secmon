package com.example.secmon.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.secmon.AppGraph
import com.example.secmon.core.fmtTime
import com.example.secmon.geo.Geo
import com.example.secmon.geo.Heading
import com.example.secmon.geo.MapDefaults
import com.example.secmon.geo.MapLabels
import com.example.secmon.geo.Mgrs
import com.example.secmon.geo.LocationTracker
import com.example.secmon.geo.OsmFetcher
import com.example.secmon.geo.PlaceContext
import com.example.secmon.geo.BleTracker
import com.example.secmon.geo.Sightings
import com.example.secmon.geo.TileLayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.concurrent.thread
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

// Restrained ISR palette: desaturated signal colours, amber/red reserved for warning/threat.
private val C_WIFI = Color(0xFF5FB8C9)
private val C_BLE = Color(0xFF9A8AC2)
private val C_CELL = Color(0xFFC9A44C)
private val C_CAM = Color(0xFFD9534F)
private val C_POI = Color(0xFF8A97A5)
private val C_WATER = Color(0xFF4E7FA0)
private val C_PARK = Color(0xFF4E7D5A)
private val C_SIGNAL = Color(0xFFC98A4C)
private val C_TRANSIT = Color(0xFF5B84B8)
private val C_LAN = Color(0xFF7FA88F)
private val C_BLD_FILL = Color(0xFFE8E4D8)
private val C_BLD_LINE = Color(0xFFF2EEE2)

private val radiusOptions = listOf(30 to "100ft", 100 to "1", 200 to "2", 300 to "3", 400 to "4", 500 to "5", 600 to "6")

private class Pick(
    val title: String, val color: Color, val lines: List<String>, val id: String? = null,
    val track: String? = null, val roughLat: Double? = null, val roughLon: Double? = null
)
private class Hit(val at: Offset, val obj: Any)

/** A name worth drawing on the map. priority: lower draws first when labels compete for space. */
private class MapLabel(val text: String, val kind: String, val lat: Double, val lon: Double, val priority: Int)

private class MapLayers(
    val bld: Path, val roadMajor: Path, val roadMinor: Path, val trail: Path,
    val water: Path, val stream: Path, val park: Path, val power: Path, val rail: Path,
    val points: List<OsmFetcher.Feature>, val labels: List<MapLabel>,
    val nBld: Int, val nRoad: Int, val nCam: Int, val nTower: Int, val nPoi: Int
)

private val MAJOR = setOf("motorway", "trunk", "primary", "secondary", "motorway_link", "trunk_link", "primary_link", "secondary_link")
private val TRAIL = setOf("footway", "path", "cycleway", "steps", "pedestrian", "track", "bridleway", "corridor")

private fun buildLayers(d: OsmFetcher.MapData): MapLayers {
    val mLat = 110540.0
    val mLon = 111320.0 * cos(Math.toRadians(d.lat0))
    val bld = Path(); val major = Path(); val minor = Path(); val trail = Path()
    val water = Path(); val stream = Path(); val park = Path(); val power = Path(); val rail = Path()
    val pts = ArrayList<OsmFetcher.Feature>()
    val labels = ArrayList<MapLabel>()
    val seenLabel = HashSet<String>()
    var nb = 0; var nr = 0; var nc = 0; var nt = 0; var np = 0
    fun centre(g: DoubleArray): Pair<Double, Double> {
        val n = g.size / 2
        var la = 0.0; var lo = 0.0
        for (i in 0 until n) { la += g[2 * i]; lo += g[2 * i + 1] }
        return (la / n) to (lo / n)
    }
    fun label(text: String, kind: String, g: DoubleArray, priority: Int) {
        val t = text.trim()
        if (t.isEmpty() || !seenLabel.add(kind + "|" + t.lowercase())) return
        val c = centre(g)
        labels.add(MapLabel(t, kind, c.first, c.second, priority))
    }
    fun add(p: Path, g: DoubleArray, close: Boolean) {
        val n = g.size / 2
        for (i in 0 until n) {
            val x = ((g[2 * i + 1] - d.lon0) * mLon).toFloat()
            val y = (-(g[2 * i] - d.lat0) * mLat).toFloat()
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        if (close) p.close()
    }
    for (f in d.features) when (f.kind) {
        "BUILDING" -> {
            add(bld, f.pts, true); nb++
            // Named buildings and street addresses were fetched but never shown before.
            label(f.name.ifEmpty { f.addr }, "BUILDING", f.pts, 5)
        }
        "ROAD" -> {
            nr++
            when (f.sub) {
                in MAJOR -> { add(major, f.pts, false); label(f.name, "ROAD_MAJOR", f.pts, 1) }
                in TRAIL -> { add(trail, f.pts, false); label(f.name, "TRAIL", f.pts, 6) }
                else -> { add(minor, f.pts, false); label(f.name, "ROAD_MINOR", f.pts, 3) }
            }
        }
        "WATER" -> { add(water, f.pts, true); label(f.name, "WATER", f.pts, 2) }
        "STREAM" -> { add(stream, f.pts, false); label(f.name, "WATER", f.pts, 4) }
        "PARK" -> { add(park, f.pts, true); label(f.name, "PARK", f.pts, 2) }
        "POWER" -> add(power, f.pts, false)
        "RAIL" -> { add(rail, f.pts, false); label(f.name, "RAIL", f.pts, 4) }
        "CAMERA" -> { pts.add(f); nc++ }
        "TOWER" -> { pts.add(f); nt++ }
        else -> { pts.add(f); np++ }
    }
    labels.sortBy { it.priority }
    return MapLayers(bld, major, minor, trail, water, stream, park, power, rail, pts, labels, nb, nr, nc, nt, np)
}

private fun kindColor(k: String) = when (k) {
    "WIFI" -> C_WIFI
    "BLE" -> C_BLE
    else -> C_CELL
}

private fun kindName(k: String) = when (k) {
    "WIFI" -> "Wi-Fi access point"
    "BLE" -> "Bluetooth LE device"
    else -> "Cell tower"
}

private class SrcRow(val kind: String, val id: String, val label: String, val rssi: Int, val t: Long, val est: Sightings.Est?)

private fun rangeM(kind: String, rssi: Int): Double {
    val p0 = if (kind == "BLE") -59.0 else -40.0
    return Math.pow(10.0, (p0 - rssi) / 25.0).coerceIn(1.0, 150.0)
}

private fun buildRows(live: List<Sightings.Live>, ests: List<Sightings.Est>, layers: Set<String>): List<SrcRow> {
    val lm = live.associateBy { it.kind + "|" + it.id }
    val em = ests.associateBy { it.kind + "|" + it.id }
    val now = System.currentTimeMillis()
    val rows = (lm.keys + em.keys).mapNotNull { k ->
        val l = lm[k]
        val e = em[k]
        val kind = l?.kind ?: e?.kind ?: return@mapNotNull null
        if (kind !in layers) return@mapNotNull null
        SrcRow(kind, l?.id ?: e!!.id, l?.label ?: e!!.label, l?.rssi ?: e!!.lastRssi, l?.t ?: e!!.last, e)
    }
    return rows.sortedWith(compareByDescending<SrcRow> { now - it.t < 120_000L }.thenByDescending { it.rssi }).take(80)
}

@Composable
private fun SourceList(rows: List<SrcRow>, fx: LocationTracker.Fix?, onPick: (SrcRow) -> Unit, onExport: () -> Unit, onClose: () -> Unit) {
    val now = System.currentTimeMillis()
    Column(Modifier.heightIn(max = 280.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("> SOURCES ${rows.size}", color = Mx.Phosphor, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(start = 12.dp))
            TextButton(help = "map.geojson", onClick = onExport, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("[geojson]", color = Mx.Phosphor, fontSize = 12.sp) }
            TextButton(help = "close", onClick = onClose, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("[x]", color = Mx.Dim, fontSize = 12.sp) }
        }
        if (rows.isEmpty()) Text("Nothing heard yet. Turn [scan] on from the home screen.", color = Mx.Dim, fontSize = 11.sp, modifier = Modifier.padding(12.dp))
        androidx.compose.foundation.lazy.LazyColumn {
            items(rows.size) { i ->
                val r = rows[i]
                val e = r.est
                val where = when {
                    r.kind == "CELL" -> "cell"
                    e != null && e.located && fx != null ->
                        "${Geo.dist(fx.lat, fx.lon, e.lat, e.lon).roundToInt()} m ${Geo.dir(fx.lat, fx.lon, e.lat, e.lon)}"
                    else -> "~${rangeM(r.kind, r.rssi).roundToInt()} m, direction unknown"
                }
                val s = (now - r.t) / 1000
                val ago = if (s < 60) "${s}s" else "${s / 60}m"
                Row(
                    Modifier.fillMaxWidth().helpClick("map.sourcerow") { onPick(r) }.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(if (e?.flag == true) C_CAM else kindColor(r.kind)))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(r.label.ifEmpty { r.id }, color = Mx.Phosphor, fontSize = 12.sp, maxLines = 1)
                        Text("${r.rssi} dBm  |  $where  |  $ago ago", color = Mx.Dim, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

private fun strength(rssi: Int) = ((rssi + 95) / 60f).coerceIn(0f, 1f)

private fun DrawScope.txt(p: android.graphics.Paint, s: String, x: Float, y: Float, argb: Int, size: Float) {
    p.color = argb
    p.textSize = size * density
    drawContext.canvas.nativeCanvas.drawText(s, x, y, p)
}

/** Label text with a dark halo so names stay readable over satellite imagery. */
private fun DrawScope.haloTxt(p: android.graphics.Paint, s: String, x: Float, y: Float, argb: Int, size: Float) {
    p.style = android.graphics.Paint.Style.STROKE
    p.strokeWidth = 3f * density
    txt(p, s, x, y, Color.Black.copy(alpha = 0.75f).toArgb(), size)
    p.style = android.graphics.Paint.Style.FILL
    txt(p, s, x, y, argb, size)
}

private fun DrawScope.marker(kind: String, c: Offset, r: Float, col: Color, ring: Color?) {
    val sw = 2.dp.toPx()
    when (kind) {
        "WIFI" -> {
            drawCircle(col.copy(alpha = 0.18f), r * 1.8f, c)
            drawCircle(col, r * 0.45f, c)
            for (k in 1..2) {
                val rr = r * k * 0.9f
                drawArc(
                    col, -135f, 90f, false, Offset(c.x - rr, c.y - rr), Size(rr * 2f, rr * 2f),
                    style = Stroke(width = sw, cap = StrokeCap.Round)
                )
            }
        }
        "BLE" -> {
            val p = Path()
            for (i in 0 until 6) {
                val a = Math.toRadians(60.0 * i - 30.0)
                val x = c.x + (r * 1.3 * cos(a)).toFloat()
                val y = c.y + (r * 1.3 * sin(a)).toFloat()
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            p.close()
            drawPath(p, col.copy(alpha = 0.25f))
            drawPath(p, col, style = Stroke(width = sw, join = StrokeJoin.Round))
            drawCircle(col, r * 0.35f, c)
        }
        "CELL", "TOWER" -> {
            val p = Path()
            p.moveTo(c.x, c.y - r * 1.4f); p.lineTo(c.x + r * 1.2f, c.y + r); p.lineTo(c.x - r * 1.2f, c.y + r); p.close()
            drawPath(p, col.copy(alpha = 0.25f))
            drawPath(p, col, style = Stroke(width = sw, join = StrokeJoin.Round))
        }
        "CAMERA" -> {
            drawRect(col.copy(alpha = 0.25f), Offset(c.x - r, c.y - r), Size(r * 2f, r * 2f))
            drawRect(col, Offset(c.x - r, c.y - r), Size(r * 2f, r * 2f), style = Stroke(width = sw))
            drawCircle(col, r * 0.4f, c)
        }
        "SIGNAL" -> {
            val p = Path()
            p.moveTo(c.x, c.y - r * 1.2f); p.lineTo(c.x + r * 1.2f, c.y); p.lineTo(c.x, c.y + r * 1.2f); p.lineTo(c.x - r * 1.2f, c.y); p.close()
            drawPath(p, col.copy(alpha = 0.3f))
            drawPath(p, col, style = Stroke(width = sw, join = StrokeJoin.Round))
            drawCircle(col, r * 0.3f, c)
        }
        "TRANSIT" -> {
            drawRoundRect(col.copy(alpha = 0.3f), Offset(c.x - r, c.y - r * 1.2f), Size(r * 2f, r * 2.4f), androidx.compose.ui.geometry.CornerRadius(r * 0.5f, r * 0.5f))
            drawRoundRect(col, Offset(c.x - r, c.y - r * 1.2f), Size(r * 2f, r * 2.4f), androidx.compose.ui.geometry.CornerRadius(r * 0.5f, r * 0.5f), style = Stroke(width = sw))
            drawCircle(col, r * 0.3f, Offset(c.x, c.y - r * 0.4f))
        }
        else -> drawCircle(col, r * 0.6f, c)
    }
    if (ring != null) drawCircle(ring, r * 2.3f, c, style = Stroke(width = 1.5.dp.toPx()))
}

/** Draws photo or street tiles under everything else, aligned to the same metre grid as the signal layers. */
private fun DrawScope.drawTiles(p: TileLayer.Provider, fx: LocationTracker.Fix, cx: Float, cy: Float, ppm: Float, w: Float, h: Float, mLonF: Double) {
    val cosLat = cos(Math.toRadians(fx.lat))
    fun lonAt(x: Float) = fx.lon + ((x - cx) / ppm) / mLonF
    fun latAt(y: Float) = fx.lat + ((cy - y) / ppm) / 110540.0
    var z = ceil(ln(156543.03392 * cosLat * ppm) / ln(2.0)).toInt().coerceIn(3, p.maxZoom)
    var x0 = 0; var x1 = 0; var y0 = 0; var y1 = 0
    while (true) {
        val n = (1 shl z) - 1
        x0 = Math.floor(TileLayer.tileX(lonAt(0f), z)).toInt().coerceIn(0, n)
        x1 = Math.floor(TileLayer.tileX(lonAt(w), z)).toInt().coerceIn(0, n)
        y0 = Math.floor(TileLayer.tileY(latAt(0f), z)).toInt().coerceIn(0, n)
        y1 = Math.floor(TileLayer.tileY(latAt(h), z)).toInt().coerceIn(0, n)
        if ((x1 - x0 + 1) * (y1 - y0 + 1) <= 80 || z <= 3) break
        z--
    }
    fun tileRect(tx: Int, ty: Int): Pair<IntOffset, IntSize> {
        val left = cx + ((TileLayer.lonOf(tx.toDouble(), z) - fx.lon) * mLonF * ppm).toFloat()
        val right = cx + ((TileLayer.lonOf(tx + 1.0, z) - fx.lon) * mLonF * ppm).toFloat()
        val top = cy - ((TileLayer.latOf(ty.toDouble(), z) - fx.lat) * 110540.0 * ppm).toFloat()
        val bottom = cy - ((TileLayer.latOf(ty + 1.0, z) - fx.lat) * 110540.0 * ppm).toFloat()
        return IntOffset(left.roundToInt(), top.roundToInt()) to
            IntSize((right - left).roundToInt() + 1, (bottom - top).roundToInt() + 1)
    }
    for (ty in y0..y1) for (tx in x0..x1) {
        val bmp = TileLayer.get(p, z, tx, ty) ?: continue
        val (off, sz) = tileRect(tx, ty)
        drawImage(bmp, srcOffset = IntOffset.Zero, srcSize = IntSize(bmp.width, bmp.height), dstOffset = off, dstSize = sz)
    }
    if (p.dim > 0f) drawRect(Color.Black.copy(alpha = p.dim), Offset.Zero, Size(w, h))
    // Reference overlays (street names, boundaries) go over the dim so labels stay readable: true hybrid.
    for (o in p.overlays) {
        val oz = minOf(z, o.maxZoom)
        if (oz != z) continue
        for (ty in y0..y1) for (tx in x0..x1) {
            val bmp = TileLayer.getOverlay(p, o, oz, tx, ty) ?: continue
            val (off, sz) = tileRect(tx, ty)
            drawImage(bmp, srcOffset = IntOffset.Zero, srcSize = IntSize(bmp.width, bmp.height), dstOffset = off, dstSize = sz)
        }
    }
}

/** Floating card chrome: big radius, soft shadow, translucent graphite - modern map-app style. */
@Composable
private fun Glass(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier.shadow(10.dp, shape).clip(shape).background(Mx.Panel.copy(alpha = 0.92f))
            .border(1.dp, Mx.Line.copy(alpha = 0.7f), shape)
    ) { content() }
}

@Composable
private fun LegendRow(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(8.dp))
        Text(text, color = Mx.Dim, fontSize = 11.sp)
    }
}

@Composable
private fun Chip(text: String, color: Color, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.clip(shape).background(if (on) color.copy(alpha = 0.2f) else Color.Transparent)
            .border(1.dp, if (on) color else Mx.Line, shape).helpClick(com.example.secmon.core.Help.keyFor(text)) { onClick() }
            .semantics { role = Role.Button; selected = on }
            .heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (on) color else Mx.Dim.copy(alpha = 0.5f)))
        Spacer(Modifier.width(6.dp))
        Text(text, fontSize = 12.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on) color else Mx.Dim)
    }
}

private fun pickFor(o: Any, fx: LocationTracker.Fix?, conns: List<com.example.secmon.model.Connection>, md: OsmFetcher.MapData?): Pick {
    val lines = ArrayList<String>()
    if (o is Sightings.Est) {
        lines.add(kindName(o.kind))
        lines.add("id: ${o.id}")
        lines.add("best signal: ${o.best} dBm")
        lines.add("heard ${o.n} times, ${fmtTime(o.first)} to ${fmtTime(o.last)}")
        lines.add("estimated error +/- ${o.spreadM.roundToInt()} m, ${o.n} samples")
        lines.add(
            when {
                o.kind == "CELL" -> "tower position cannot be measured from signal strength"
                !o.located -> "not placed yet: heard from fewer than 3 spots 10 m apart"
                o.method == "fit" -> "method: signal-strength fit from several angles"
                else -> "method: average of where heard. Walk around it, 15 m or more, to sharpen"
            }
        )
        if (fx != null) lines.add("${Geo.dist(fx.lat, fx.lon, o.lat, o.lon).roundToInt()} m ${Geo.dir(fx.lat, fx.lon, o.lat, o.lon)} of you")
        val c = conns.firstOrNull { it.details["bssid"] == o.id || it.details["address"] == o.id }
        if (c != null) {
            lines.add("status: ${c.state.label()}${if (c.approved) " (approved)" else ""}")
            for (k in listOf("security", "frequency", "proximity", "tracker")) c.details[k]?.let { lines.add("$k: $it") }
        }
        if (o.flag) lines.add("! flagged as suspicious")
        if (md != null && o.kind != "CELL") {
            lines.add("public map context:")
            PlaceContext.lines(md, o.lat, o.lon, if (o.kind == "WIFI" && o.label != "<hidden>") o.label else null).forEach { lines.add("  $it") }
        }
        return Pick(
            o.label.ifEmpty { o.id }, if (o.flag) C_CAM else kindColor(o.kind), lines, o.kind + "|" + o.id,
            track = if (o.kind == "BLE") o.id else null,
            roughLat = if (o.located) o.lat else null, roughLon = if (o.located) o.lon else null
        )
    }
    if (o is com.example.secmon.model.Connection) {
        lines.add("LAN device (position unknown: on your network, not placed on the map)")
        lines.add("status: ${o.state.label()}${if (o.approved) " (approved)" else ""}")
        o.flagReason?.let { lines.add("! $it") }
        for ((k, v) in o.details) lines.add("$k: $v")
        lines.add("last seen ${fmtTime(o.lastSeen)}")
        return Pick(o.peer, if (o.flagged) C_CAM else C_LAN, lines, "LAN|" + o.id)
    }
    val f = o as OsmFetcher.Feature
    lines.add("${f.kind.lowercase()}: ${f.sub}")
    if (f.addr.isNotEmpty()) lines.add("address: ${f.addr}")
    if (f.info.isNotEmpty()) lines.add(f.info)
    if (fx != null && f.pts.size >= 2) lines.add("${Geo.dist(fx.lat, fx.lon, f.pts[0], f.pts[1]).roundToInt()} m ${Geo.dir(fx.lat, fx.lon, f.pts[0], f.pts[1])} of you")
    lines.add("source: OpenStreetMap")
    return Pick(f.name.ifEmpty { f.sub }, when (f.kind) { "CAMERA" -> C_CAM; "TOWER" -> C_CELL; "SIGNAL" -> C_SIGNAL; "TRANSIT" -> C_TRANSIT; else -> C_POI }, lines)
}

@Composable
fun MapScreen(onBack: () -> Unit, onRequestPermissions: () -> Unit) {
    val ctx = LocalContext.current
    val fix by LocationTracker.fix.collectAsState()
    val ver by Sightings.version.collectAsState()
    val conns by AppGraph.sessions.connections.collectAsState()

    val mapPrefs = remember { ctx.getSharedPreferences("map", android.content.Context.MODE_PRIVATE) }
    var radiusM by remember { mutableStateOf(MapDefaults.resolveRadius(mapPrefs.getInt("radius", 200))) }
    var data by remember { mutableStateOf<OsmFetcher.MapData?>(null) }
    var loading by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }
    var forceNext by remember { mutableStateOf(false) }
    var attempts by remember { mutableStateOf(0) }
    var topPx by remember { mutableStateOf(0f) }
    var botPx by remember { mutableStateOf(0f) }
    var legendOn by remember { mutableStateOf(false) }
    var zoom by remember { mutableStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var layers by remember { mutableStateOf(MapDefaults.decodeLayers(mapPrefs.getString("layers", null))) }
    var headingUp by remember { mutableStateOf(mapPrefs.getBoolean("heading_up", false)) }
    var sel by remember { mutableStateOf<Pick?>(null) }
    val trk by BleTracker.state.collectAsState()
    var note by remember { mutableStateOf("") }
    var listOn by remember { mutableStateOf(false) }
    var layersOn by remember { mutableStateOf(false) }
    var live by remember { mutableStateOf<List<Sightings.Live>>(emptyList()) }
    val lastPpm = remember { FloatArray(1) { 1f } }
    val baseMap by TileLayer.base.collectAsState()
    val heading by Heading.deg.collectAsState()
    val tileVer by TileLayer.version.collectAsState()
    val tileStats by TileLayer.stats.collectAsState()

    val hits = remember { ArrayList<Hit>() }
    val fixState = androidx.compose.runtime.rememberUpdatedState(fix)
    val connState = androidx.compose.runtime.rememberUpdatedState(conns)
    val dataState = androidx.compose.runtime.rememberUpdatedState(data)
    val textPaint = remember { android.graphics.Paint().apply { isAntiAlias = true; typeface = android.graphics.Typeface.MONOSPACE } }

    LaunchedEffect(Unit) { LocationTracker.start(ctx) }

    val cellKey = fix?.let { (it.lat * 1200).roundToInt() to (it.lon * 1200).roundToInt() }
    LaunchedEffect(radiusM, cellKey, reload) {
        val f = LocationTracker.fix.value ?: return@LaunchedEffect
        val force = forceNext
        forceNext = false
        loading = true
        err = null
        val r = withContext(Dispatchers.IO) { runCatching { OsmFetcher.fetch(ctx, f.lat, f.lon, max(radiusM + 100, 250), force) } }
        r.onSuccess { data = it; attempts = 0 }.onFailure {
            err = it.message ?: "map download failed"
            attempts += 1
            com.example.secmon.core.DebugLog.w("map", "download failed (attempt $attempts): $err")
        }
        loading = false
    }

    // self-healing: retry failed downloads with growing pauses, up to five times
    LaunchedEffect(err, attempts) {
        if (err != null && attempts in 1..5) {
            delay(minOf(120_000L, 15_000L * (1L shl (attempts - 1))))
            reload++
        }
    }

    val ld = remember(data) { data?.let { buildLayers(it) } }
    var ests by remember { mutableStateOf<List<Sightings.Est>>(emptyList()) }
    LaunchedEffect(ver) { ests = withContext(Dispatchers.Default) { Sightings.estimates() } }
    var dots by remember { mutableStateOf(true) }
    LaunchedEffect(listOn) {
        while (listOn) { live = Sightings.live(); delay(2000) }
    }
    val shownEsts = remember(ests, layers) {
        ests.filter { (it.kind == "WIFI" && "WIFI" in layers) || (it.kind == "BLE" && "BLE" in layers) || (it.kind == "CELL" && "CELL" in layers) }
    }
    val heatBy = remember(shownEsts) { shownEsts.filter { it.located }.groupBy { it.kind } }
    val approvedIds = remember(conns) {
        conns.filter { it.approved }.flatMap { listOfNotNull(it.details["bssid"], it.details["address"]) }.toSet()
    }
    val nWifi = ests.count { it.kind == "WIFI" }
    val nBle = ests.count { it.kind == "BLE" }
    val nCell = ests.count { it.kind == "CELL" }

    // Only animate while a flagged source is on the map; otherwise the canvas stays still (saves battery).
    val animate = ests.any { it.flag }
    val pulse = if (animate) {
        val inf = rememberInfiniteTransition(label = "pulse")
        val p by inf.animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Restart), label = "p"
        )
        p
    } else 0f

    androidx.compose.runtime.DisposableEffect(Unit) {
        LocationTracker.hold(ctx.applicationContext, "map", true)
        Heading.start(ctx)
        onDispose {
            LocationTracker.hold(ctx.applicationContext, "map", false)
            Heading.stop()
        }
    }

    // Nearest street / named place for the info card, from data already downloaded.
    val placeLines = remember(data, fix?.lat?.let { (it * 2000).roundToInt() }, fix?.lon?.let { (it * 2000).roundToInt() }) {
        val d = data; val f = fix
        if (d == null || f == null) emptyList() else PlaceContext.lines(d, f.lat, f.lon, null)
    }

    fun setLayers(next: Set<String>) {
        layers = next
        mapPrefs.edit().putString("layers", MapDefaults.encodeLayers(next)).apply()
    }
    fun toggle(k: String) = setLayers(if (k in layers) layers - k else layers + k)

    fun pickRow(r: SrcRow) {
        val e = r.est
        if (e != null) {
            sel = pickFor(e, fix, conns, data)
            val fx = fix
            if (e.located && fx != null) {
                val base = lastPpm[0] / zoom
                val nz = max(zoom, 2f)
                val dx = (e.lon - fx.lon) * 111320.0 * cos(Math.toRadians(fx.lat))
                val dy = (e.lat - fx.lat) * 110540.0
                zoom = nz
                pan = Offset((-dx * base * nz).toFloat(), (dy * base * nz).toFloat())
            }
        } else {
            sel = Pick(r.label.ifEmpty { r.id }, kindColor(r.kind), listOf(
                kindName(r.kind), "id: ${r.id}", "signal: ${r.rssi} dBm",
                "not placed: GPS was too weak or you have not moved. Distance is only about ${rangeM(r.kind, r.rssi).roundToInt()} m, direction unknown."
            ), track = if (r.kind == "BLE") r.id else null)
        }
    }

    Box(Modifier.fillMaxSize().background(Mx.Bg)) {
        Canvas(
            Modifier.fillMaxSize()
                .semantics { contentDescription = "Signal map. $nWifi Wi-Fi, $nBle Bluetooth LE and $nCell cell sources nearby. Pinch to zoom, drag to pan." }
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, panChange, zoomChange, _ ->
                        val nz = (zoom * zoomChange).coerceIn(0.5f, 10f)
                        val k = nz / zoom
                        val c0 = Offset(size.width / 2f, size.height / 2f)
                        pan = (centroid - c0) - ((centroid - c0) - pan) * k + panChange
                        zoom = nz
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { pan = Offset.Zero; zoom = 1f },
                        onTap = { o ->
                            val thr = 30.dp.toPx()
                            var best: Hit? = null
                            var bd = thr
                            for (h in hits) {
                                val dx = h.at.x - o.x
                                val dy = h.at.y - o.y
                                val d = kotlin.math.sqrt(dx * dx + dy * dy)
                                if (d < bd) { bd = d; best = h }
                            }
                            sel = best?.let { pickFor(it.obj, fixState.value, connState.value, dataState.value) }
                        }
                    )
                }
        ) {
            hits.clear()
            val fx = fix ?: return@Canvas
            val w = size.width
            val h = size.height
            val rM = radiusM.toFloat()
            val step = if (radiusM < 100) 10f else 100f
            val freeH = (h - topPx - botPx).coerceAtLeast(120f)
            val ppm = (minOf(w, freeH) / 2f * 0.94f) / rM * zoom
            lastPpm[0] = ppm
            val cx = w / 2f + pan.x
            val cy = topPx + freeH / 2f + pan.y
            val you = Offset(cx, cy)
            val mLonF = 111320.0 * cos(Math.toRadians(fx.lat))
            fun px(lon: Double) = cx + ((lon - fx.lon) * mLonF * ppm).toFloat()
            fun py(lat: Double) = cy - ((lat - fx.lat) * 110540.0 * ppm).toFloat()
            fun vis(o: Offset) = o.x > -40f && o.x < w + 40f && o.y > -40f && o.y < h + 40f
            // Heading-up: rotate the whole map plane around you; taps are mapped back through the same rotation.
            val hdgNow = heading ?: fx.bearingDeg.takeIf { it >= 0f }
            val rotDeg = if (headingUp && hdgNow != null) -hdgNow else 0f
            fun hitPt(o: Offset): Offset {
                if (rotDeg == 0f) return o
                val a = Math.toRadians(rotDeg.toDouble())
                val dx = o.x - cx; val dy = o.y - cy
                return Offset(cx + (dx * cos(a) - dy * sin(a)).toFloat(), cy + (dx * sin(a) + dy * cos(a)).toFloat())
            }
            if (rotDeg != 0f) {
                drawContext.canvas.nativeCanvas.save()
                drawContext.canvas.nativeCanvas.rotate(rotDeg, cx, cy)
            }

            // photo or street tiles underneath everything
            if (tileVer >= 0 && baseMap.id != "none") {
                drawTiles(baseMap, fx, cx, cy, ppm, w, h, mLonF)
                txt(textPaint, baseMap.attr, 12.dp.toPx(), topPx + freeH - 6.dp.toPx(), Color.White.copy(alpha = 0.85f).toArgb(), 9f)
            }

            // Tactical grid: subtle lines, coordinate ticks on the edges, cardinal sector lines.
            if ("GRID" in layers) {
                for (k in -20..20) {
                    val gx = cx + k * step * ppm
                    val gy = cy + k * step * ppm
                    if (gx in 0f..w) {
                        drawLine(Mx.Line.copy(alpha = if (k == 0) 0.45f else 0.22f), Offset(gx, 0f), Offset(gx, h), 1f)
                        if (k != 0 && step * ppm > 46.dp.toPx()) {
                            val lonTick = fx.lon + (k * step) / mLonF
                            haloTxt(textPaint, String.format(java.util.Locale.US, "%.4f", lonTick), gx + 3f, topPx + 12.dp.toPx(), Mx.Dim.copy(alpha = 0.85f).toArgb(), 8f)
                        }
                    }
                    if (gy in 0f..h) {
                        drawLine(Mx.Line.copy(alpha = if (k == 0) 0.45f else 0.22f), Offset(0f, gy), Offset(w, gy), 1f)
                        if (k != 0 && step * ppm > 46.dp.toPx()) {
                            val latTick = fx.lat - (k * step) / 110540.0
                            haloTxt(textPaint, String.format(java.util.Locale.US, "%.4f", latTick), 6.dp.toPx(), gy - 3f, Mx.Dim.copy(alpha = 0.85f).toArgb(), 8f)
                        }
                    }
                }
                // bearing sectors every 45 degrees, labelled at the outer ring
                val sectorR = rM * ppm
                for (b in 0 until 8) {
                    val a = Math.toRadians(b * 45.0)
                    val end = Offset(cx + (sectorR * sin(a)).toFloat(), cy - (sectorR * cos(a)).toFloat())
                    drawLine(Mx.Line.copy(alpha = 0.28f), you, end, 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 8f)))
                    haloTxt(textPaint, Geo.compass(b * 45.0), end.x - 8.dp.toPx(), end.y + 4.dp.toPx(), Mx.Dim.toArgb(), 9f)
                }
            }

            // map data, drawn in metre space for speed
            val d = data
            if (ld != null && d != null) {
                val mLon0 = 111320.0 * cos(Math.toRadians(d.lat0))
                val ox = cx + ((d.lon0 - fx.lon) * mLon0 * ppm).toFloat()
                val oy = cy - ((d.lat0 - fx.lat) * 110540.0 * ppm).toFloat()
                val u = 1f / ppm
                withTransform({ translate(ox, oy); scale(ppm, ppm, Offset.Zero) }) {
                    drawPath(ld.park, C_PARK.copy(alpha = 0.10f))
                    drawPath(ld.water, C_WATER.copy(alpha = 0.22f))
                    drawPath(ld.stream, C_WATER.copy(alpha = 0.5f), style = Stroke(width = 2.dp.toPx() * u))
                    if ("BLD" in layers) {
                        // Footprints must read over satellite/streets: warm fill, near-white outline, dark casing.
                        drawPath(ld.bld, C_BLD_FILL.copy(alpha = 0.20f))
                        drawPath(ld.bld, Color.Black.copy(alpha = 0.55f), style = Stroke(width = 2.2.dp.toPx() * u, join = StrokeJoin.Round))
                        drawPath(ld.bld, C_BLD_LINE.copy(alpha = 0.92f), style = Stroke(width = 1.2.dp.toPx() * u, join = StrokeJoin.Round))
                    }
                    if ("ROAD" in layers) {
                        val cap = StrokeCap.Round
                        val jn = StrokeJoin.Round
                        drawPath(ld.trail, Mx.Dim.copy(alpha = 0.4f), style = Stroke(width = 1.dp.toPx() * u, cap = cap, join = jn))
                        drawPath(ld.roadMinor, Color(0xFFD8DDE2).copy(alpha = 0.75f), style = Stroke(width = 2.2.dp.toPx() * u, cap = cap, join = jn))
                        drawPath(ld.roadMajor, Color(0xFFF0E6C8).copy(alpha = 0.85f), style = Stroke(width = 4.dp.toPx() * u, cap = cap, join = jn))
                        drawPath(ld.rail, C_POI.copy(alpha = 0.7f), style = Stroke(width = 2.dp.toPx() * u))
                    }
                    drawPath(
                        ld.power, Mx.Amber.copy(alpha = 0.5f),
                        style = Stroke(width = 1.dp.toPx() * u, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f * u, 6f * u)))
                    )
                }
            }

            // place / road / building names, decluttered in screen space, zoom-gated
            val labelBoxes = ArrayList<FloatArray>()
            fun labelFree(x: Float, y: Float, wPx: Float): Boolean {
                for (b in labelBoxes) {
                    if (x < b[2] && x + wPx > b[0] && y - 14.dp.toPx() < b[3] && y + 4.dp.toPx() > b[1]) return false
                }
                labelBoxes.add(floatArrayOf(x, y - 14.dp.toPx(), x + wPx, y + 4.dp.toPx()))
                return true
            }
            if ("LBL" in layers && ld != null) {
                val eff = MapLabels.effRadius(radiusM, zoom)
                for (lab in ld.labels) {
                    val show = when (lab.kind) {
                        "ROAD_MAJOR" -> MapLabels.roadNames(eff) && "ROAD" in layers
                        "ROAD_MINOR" -> MapLabels.minorRoadNames(eff) && "ROAD" in layers
                        "TRAIL" -> MapLabels.buildingNames(eff) && "ROAD" in layers
                        "BUILDING" -> MapLabels.buildingNames(eff) && "BLD" in layers
                        "WATER", "PARK" -> MapLabels.areaNames(eff)
                        "RAIL" -> MapLabels.roadNames(eff) && "ROAD" in layers
                        else -> false
                    }
                    if (!show) continue
                    val lp = Offset(px(lab.lon), py(lab.lat))
                    if (!vis(lp)) continue
                    val t = lab.text.take(26)
                    val sizeSp = if (lab.priority <= 2) 11f else 10f
                    textPaint.textSize = sizeSp * density
                    val tw = textPaint.measureText(t)
                    val lx = lp.x - tw / 2f
                    if (!labelFree(lx, lp.y, tw)) continue
                    val col = when (lab.kind) {
                        "WATER" -> C_WATER
                        "PARK" -> C_PARK
                        "BUILDING" -> Mx.Dim
                        else -> Mx.Text
                    }
                    haloTxt(textPaint, t, lx, lp.y, col.copy(alpha = 0.92f).toArgb(), sizeSp)
                }
            }

            // range rings, one per block
            val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 10f))
            val nRings = (rM / step).roundToInt().coerceAtLeast(1)
            for (b in 1..nRings) {
                val rr = b * step * ppm
                drawCircle(
                    Mx.Phosphor.copy(alpha = if (b == nRings) 0.4f else 0.14f), rr, you,
                    style = Stroke(width = 1.dp.toPx(), pathEffect = dash)
                )
                if (rr > 40f) txt(textPaint, if (step < 100f) "${((b * step * 3.28f) / 5f).roundToInt() * 5} ft" else "$b blk", cx + 4f, cy - rr - 4f, Mx.Dim.copy(alpha = 0.8f).toArgb(), 10f)
            }

            // signal heat: soft layered discs per placed source (cheap to draw), scaled so crowds don't saturate
            if ("HEAT" in layers) {
                for ((kind, list) in heatBy) {
                    val norm = 1f / kotlin.math.sqrt(max(1f, list.size / 3f))
                    val col = kindColor(kind)
                    for (e in list) {
                        val p = Offset(px(e.lon), py(e.lat))
                        if (!vis(p)) continue
                        val r = e.spreadM.toFloat().times(ppm).coerceIn(10f, 90.dp.toPx())
                        val a = (0.06f + 0.18f * strength(e.best)) * norm
                        drawCircle(col.copy(alpha = a * 0.5f), r, p, blendMode = BlendMode.Plus)
                        drawCircle(col.copy(alpha = a * 0.6f), r * 0.6f, p, blendMode = BlendMode.Plus)
                        drawCircle(col.copy(alpha = a * 0.8f), r * 0.3f, p, blendMode = BlendMode.Plus)
                    }
                }
            }

            // landmarks
            for (f in ld?.points.orEmpty()) {
                val isCam = f.kind == "CAMERA"
                val isTower = f.kind == "TOWER"
                if (isCam && "CAM" !in layers) continue
                if (!isCam && !isTower && "POI" !in layers) continue
                val p = Offset(px(f.pts[1]), py(f.pts[0]))
                if (!vis(p)) continue
                val col = when (f.kind) {
                    "CAMERA" -> C_CAM; "TOWER" -> C_CELL; "SIGNAL" -> C_SIGNAL; "TRANSIT" -> C_TRANSIT; else -> C_POI
                }
                val r = if (isCam || isTower) 6.dp.toPx() else if (f.kind == "SIGNAL" || f.kind == "TRANSIT") 5.dp.toPx() else 3.5.dp.toPx()
                marker(f.kind, p, r, col, null)
                if ("LBL" in layers && (isCam || isTower || MapLabels.placeNames(MapLabels.effRadius(radiusM, zoom)))) {
                    val t = f.name.ifEmpty { if (isCam || isTower) f.sub else "" }.take(22)
                    if (t.isNotEmpty()) {
                        textPaint.textSize = 10f * density
                        val tw = textPaint.measureText(t)
                        if (labelFree(p.x + r + 4f, p.y + 4f, tw)) {
                            haloTxt(textPaint, t, p.x + r + 4f, p.y + 4f, col.copy(alpha = 0.95f).toArgb(), 10f)
                        }
                    }
                }
                if (isCam || isTower || "POI" in layers) hits.add(Hit(hitPt(p), f))
            }

            // heard signals
            val unplacedIndex = HashMap<String, Int>()
            for (e in shownEsts) {
                val col = kindColor(e.kind)
                if (!e.located) {
                    // Direction unknown, distance estimated: ring at that range plus a marker on the
                    // ring (spread along the top arc) so every heard signal is visible and tappable.
                    if (System.currentTimeMillis() - e.last > 600_000) continue
                    val rr = (e.spreadM.toFloat() * ppm).coerceAtMost(rM * ppm)
                    drawCircle(col.copy(alpha = 0.22f), rr, you, style = Stroke(width = 1.dp.toPx(), pathEffect = dash))
                    val idx = unplacedIndex.getOrPut(e.kind + "|" + e.id) { unplacedIndex.size }
                    val ang = Math.toRadians(-160.0 + (idx % 24) * 13.0)
                    val mp = Offset(cx + (rr * sin(ang)).toFloat(), cy - (rr * cos(ang)).toFloat())
                    marker(e.kind, mp, 5.dp.toPx(), col.copy(alpha = 0.85f), if (e.flag) C_CAM else null)
                    hits.add(Hit(hitPt(mp), e))
                    continue
                }
                val p = Offset(px(e.lon), py(e.lat))
                if (!vis(p)) continue
                val sr = e.spreadM.toFloat() * ppm
                if (sr > 6.dp.toPx()) {
                    drawCircle(col.copy(alpha = 0.06f), sr, p)
                    drawCircle(col.copy(alpha = 0.35f), sr, p, style = Stroke(width = 1.dp.toPx(), pathEffect = dash))
                }
                val r = (4f + 4f * strength(e.best)).dp.toPx()
                val approved = e.id in approvedIds
                val ring = if (e.flag) C_CAM else if (approved) Blue else null
                if (e.flag) {
                    drawCircle(C_CAM.copy(alpha = (1f - pulse) * 0.6f), r * (1.5f + 2.5f * pulse), p, style = Stroke(width = 2.dp.toPx()))
                }
                if (dots) {
                    val dr = 4.5.dp.toPx()
                    val conf = if (e.spreadM <= 10) 1f else if (e.spreadM <= 25) 0.75f else 0.5f
                    drawCircle(Color.Black, dr + 1.5.dp.toPx(), p)
                    drawCircle(col.copy(alpha = conf), dr, p)
                    if (ring != null) drawCircle(ring, dr + 4.dp.toPx(), p, style = Stroke(width = 1.5.dp.toPx()))
                } else {
                    marker(e.kind, p, r, col, ring)
                }
                if ("LBL" in layers && (zoom >= 1.4f || radiusM <= 200)) {
                    val dM = Geo.dist(fx.lat, fx.lon, e.lat, e.lon)
                    val brg = Geo.bearing(fx.lat, fx.lon, e.lat, e.lon).roundToInt()
                    val isNew = System.currentTimeMillis() - e.first < 600_000L
                    val t = "${e.label.take(14)} ${dM.roundToInt()}m/${(dM * 3.28).roundToInt()}ft ${brg}°" + if (isNew) " NEW" else ""
                    textPaint.textSize = 9.5f * density
                    val tw = textPaint.measureText(t)
                    if (labelFree(p.x + r + 5f, p.y + 4f, tw)) {
                        haloTxt(textPaint, t, p.x + r + 5f, p.y + 4f, col.copy(alpha = 0.95f).toArgb(), 9.5f)
                    }
                }
                if (sel?.id == e.kind + "|" + e.id) drawCircle(Color.White, 14.dp.toPx(), p, style = Stroke(width = 2.dp.toPx()))
                hits.add(Hit(hitPt(p), e))
            }

            // LAN devices: no position exists, so they sit on the outer ring (bottom arc), tappable.
            if ("LAN" in layers) {
                val lan = conns.filter { it.source == com.example.secmon.model.Source.LAN && it.endedAt == null }
                lan.take(24).forEachIndexed { i, c ->
                    val ang = Math.toRadians(115.0 + i * 11.0)
                    val rr = rM * ppm * 0.97f
                    val mp = Offset(cx + (rr * sin(ang)).toFloat(), cy - (rr * cos(ang)).toFloat())
                    drawRect((if (c.flagged) C_CAM else C_LAN).copy(alpha = 0.9f), Offset(mp.x - 4.dp.toPx(), mp.y - 4.dp.toPx()), Size(8.dp.toPx(), 8.dp.toPx()))
                    if (c.approved) drawCircle(Blue, 8.dp.toPx(), mp, style = Stroke(width = 1.5.dp.toPx()))
                    hits.add(Hit(hitPt(mp), c))
                }
                if (lan.isNotEmpty()) haloTxt(textPaint, "LAN ${lan.size} (ring = unplaced)", cx - 52.dp.toPx(), cy + rM * ppm - 6.dp.toPx(), C_LAN.toArgb(), 9f)
            }

            // BLE tracker: walk trail coloured by signal, best fix with its error ring, and the suggested waypoint
            trk?.let { t ->
                for (s in t.samples) {
                    val sp = Offset(px(s.lon), py(s.lat))
                    if (!vis(sp)) continue
                    drawCircle(androidx.compose.ui.graphics.lerp(Color(0xFF2E7DFF), Color(0xFFFF3B30), strength(s.rssi.roundToInt())), 3.dp.toPx(), sp)
                }
                val tl = t.estLat
                val to = t.estLon
                if (tl != null && to != null) {
                    val e = Offset(px(to), py(tl))
                    val er = (t.errM.toFloat() * ppm).coerceAtLeast(10f)
                    drawCircle(Color.White.copy(alpha = 0.16f), er, e)
                    drawCircle(Color.White.copy(alpha = 0.8f), er, e, style = Stroke(width = 1.dp.toPx()))
                    val arm = 10.dp.toPx()
                    drawLine(Color.White, Offset(e.x - arm, e.y), Offset(e.x + arm, e.y), 2.dp.toPx())
                    drawLine(Color.White, Offset(e.x, e.y - arm), Offset(e.x, e.y + arm), 2.dp.toPx())
                    drawLine(Color.White.copy(alpha = 0.5f), you, e, 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
                    val dm = Geo.dist(fx.lat, fx.lon, tl, to).roundToInt()
                    txt(textPaint, "$dm m +/-${t.errM.roundToInt()}", e.x + 12.dp.toPx(), e.y - 12.dp.toPx(), Color.White.toArgb(), 11f)
                }
                val wl = t.wayLat
                val wo = t.wayLon
                if (wl != null && wo != null) {
                    val w = Offset(px(wo), py(wl))
                    val path = Path().apply {
                        moveTo(w.x, w.y - 10.dp.toPx()); lineTo(w.x + 8.dp.toPx(), w.y)
                        lineTo(w.x, w.y + 10.dp.toPx()); lineTo(w.x - 8.dp.toPx(), w.y); close()
                    }
                    drawPath(path, Mx.Amber)
                    txt(textPaint, "walk here", w.x + 12.dp.toPx(), w.y + 4.dp.toPx(), Mx.Amber.toArgb(), 10f)
                }
            }

            // you: heading cone (device compass, else GPS course), accuracy, ripple, dot
            val hdg = heading ?: fx.bearingDeg.takeIf { it >= 0f }
            if (hdg != null) {
                val coneR = 44.dp.toPx()
                drawArc(
                    Brush.radialGradient(
                        listOf(Mx.Phosphor.copy(alpha = 0.35f), Mx.Phosphor.copy(alpha = 0f)),
                        center = you, radius = coneR
                    ),
                    startAngle = hdg - 90f - 28f, sweepAngle = 56f, useCenter = true,
                    topLeft = Offset(cx - coneR, cy - coneR), size = Size(coneR * 2f, coneR * 2f)
                )
            }
            val acc = (fx.acc * ppm).coerceAtLeast(8f)
            drawCircle(Mx.Phosphor.copy(alpha = 0.08f), acc, you)
            drawCircle(Mx.Phosphor.copy(alpha = 0.25f), acc, you, style = Stroke(width = 1.dp.toPx()))
            drawCircle(Mx.Phosphor.copy(alpha = (1f - pulse) * 0.5f), (8f + 36f * pulse).dp.toPx(), you, style = Stroke(width = 2.dp.toPx()))
            drawCircle(Color.Black, 8.dp.toPx(), you)
            drawCircle(Mx.Phosphor, 6.dp.toPx(), you)

            if (rotDeg != 0f) drawContext.canvas.nativeCanvas.restore()

            // scale bar
            val opts = listOf(5f, 10f, 25f, 50f, 100f, 200f, 500f)
            val m = opts.lastOrNull { it * ppm <= 110.dp.toPx() } ?: opts.first()
            val bx = 16.dp.toPx()
            val by = topPx + freeH - 26.dp.toPx()
            drawLine(Mx.Phosphor, Offset(bx, by), Offset(bx + m * ppm, by), 2.dp.toPx())
            drawLine(Mx.Phosphor, Offset(bx, by - 5.dp.toPx()), Offset(bx, by + 5.dp.toPx()), 2.dp.toPx())
            drawLine(Mx.Phosphor, Offset(bx + m * ppm, by - 5.dp.toPx()), Offset(bx + m * ppm, by + 5.dp.toPx()), 2.dp.toPx())
            txt(textPaint, if (radiusM < 100) "${m.toInt()} m / ${(m * 3.28f).roundToInt()} ft" else "${m.toInt()} m", bx, by - 10.dp.toPx(), Mx.Phosphor.toArgb(), 10f)
            // compass rose: north stays up (map is north-up); needle shows where the phone points
            val roseC = Offset(w - 34.dp.toPx(), topPx + 34.dp.toPx())
            drawCircle(Mx.Panel.copy(alpha = 0.85f), 22.dp.toPx(), roseC)
            drawCircle(Mx.Line, 22.dp.toPx(), roseC, style = Stroke(width = 1.dp.toPx()))
            val needle = Path().apply {
                moveTo(roseC.x, roseC.y - 16.dp.toPx()); lineTo(roseC.x + 5.dp.toPx(), roseC.y + 4.dp.toPx())
                lineTo(roseC.x - 5.dp.toPx(), roseC.y + 4.dp.toPx()); close()
            }
            drawPath(needle, C_CAM)
            haloTxt(textPaint, "N", roseC.x - 4.dp.toPx(), roseC.y + 16.dp.toPx(), Mx.Text.toArgb(), 10f)
            if (hdg != null) {
                val a = Math.toRadians(hdg.toDouble())
                val tip = Offset(roseC.x + (18.dp.toPx() * sin(a)).toFloat(), roseC.y - (18.dp.toPx() * cos(a)).toFloat())
                drawLine(Mx.Phosphor, roseC, tip, 2.5.dp.toPx(), StrokeCap.Round)
                drawCircle(Mx.Phosphor, 3.dp.toPx(), tip)
            }
        }

        // top floating info card (modern map style): title, base + range, pill range presets
        Column(
            Modifier.onSizeChanged { topPx = it.height.toFloat() }.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Glass(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(help = "back", onClick = onBack, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)) {
                            Text("<", color = Mx.Dim, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Map", color = Mx.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            val rangeLab = radiusOptions.firstOrNull { it.first == radiusM }?.second ?: "$radiusM"
                            Text(
                                "${baseMap.label} · ${if (radiusM < 100) "100 ft" else "$rangeLab block${if (rangeLab == "1") "" else "s"}"} (${Geo.fmtDist(radiusM.toDouble())})",
                                color = Mx.Dim, fontSize = 12.sp, maxLines = 1
                            )
                        }
                        TextButton(help = "map.sync", onClick = {
                            forceNext = true; attempts = 0; reload++; com.example.secmon.AppGraph.refreshAll(); note = "Refreshing all layers..."
                        }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)) {
                            Text(if (loading) "Syncing…" else "Sync", color = Mx.Phosphor, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 2.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for ((mt, lab) in radiusOptions) {
                                Chip(if (mt < 100) lab else "$lab blk", Mx.Phosphor, radiusM == mt) {
                                    radiusM = mt; mapPrefs.edit().putInt("radius", mt).apply(); zoom = 1f; pan = Offset.Zero
                                }
                            }
                        }
                        if (zoom != 1f || pan != Offset.Zero) {
                            Spacer(Modifier.width(8.dp))
                            Chip("Center", Mx.Amber, true) { pan = Offset.Zero; zoom = 1f; sel = null }
                        }
                    }
                }
            }
            AnimatedVisibility(
                visible = layersOn,
                enter = fadeIn() + slideInVertically { -it / 3 },
                exit = fadeOut() + slideOutVertically { -it / 3 }
            ) {
                Glass(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Map type", color = Mx.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            TextButton(help = "close", onClick = { layersOn = false }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
                                Text("Done", color = Mx.Phosphor, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                        // Google-style base-map picker: every provider, key requirement shown up front
                        for (prov in TileLayer.providers) {
                            val usable = !prov.needsKey || TileLayer.googleKey().isNotEmpty()
                            val selected = baseMap.id == prov.id
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (selected) Mx.Phosphor.copy(alpha = 0.14f) else Mx.Surface2.copy(alpha = 0.55f))
                                    .border(1.dp, if (selected) Mx.Phosphor else Mx.Line.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                                    .semantics { role = Role.Button; this.selected = selected; contentDescription = "Base map ${prov.label}" }
                                    .then(if (usable) Modifier.helpClick("map.basemap") { TileLayer.setBase(prov.id) } else Modifier)
                                    .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier.size(12.dp).clip(CircleShape)
                                        .background(if (selected) Mx.Phosphor else Mx.Dim.copy(alpha = 0.45f))
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(prov.label, color = if (usable) Mx.Text else Mx.Dim, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    Text(
                                        if (usable) prov.desc else prov.desc + " Set one with: map key <KEY>",
                                        color = Mx.Dim, fontSize = 11.sp
                                    )
                                }
                                if (prov.needsKey) Pill("key", Mx.Amber)
                            }
                        }
                        Text("Overlays", color = Mx.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for ((name, preset) in MapDefaults.PRESETS) {
                                Chip(name.lowercase().replaceFirstChar { it.uppercase() }, Mx.Phosphor, layers == preset) { setLayers(preset) }
                            }
                            Chip(if (headingUp) "Heading-up" else "North-up", Mx.Phosphor, headingUp) {
                                headingUp = !headingUp
                                mapPrefs.edit().putBoolean("heading_up", headingUp).apply()
                            }
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Chip("Wi-Fi $nWifi", C_WIFI, "WIFI" in layers) { toggle("WIFI") }
                            Chip("BLE $nBle", C_BLE, "BLE" in layers) { toggle("BLE") }
                            Chip("Cell $nCell", C_CELL, "CELL" in layers) { toggle("CELL") }
                            Chip("Cameras ${ld?.nCam ?: 0}", C_CAM, "CAM" in layers) { toggle("CAM") }
                            Chip("LAN ${conns.count { it.source == com.example.secmon.model.Source.LAN && it.endedAt == null }}", C_LAN, "LAN" in layers) { toggle("LAN") }
                            Chip("Places ${ld?.nPoi ?: 0}", C_POI, "POI" in layers) { toggle("POI") }
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Chip("Labels", Mx.Text, "LBL" in layers) { toggle("LBL") }
                            Chip("Buildings ${ld?.nBld ?: 0}", Mx.Dim, "BLD" in layers) { toggle("BLD") }
                            Chip("Roads ${ld?.nRoad ?: 0}", Mx.Phosphor, "ROAD" in layers) { toggle("ROAD") }
                            Chip("Heat", Mx.Amber, "HEAT" in layers) { toggle("HEAT") }
                            Chip("Grid", Mx.Dim, "GRID" in layers) { toggle("GRID") }
                            Chip(if (dots) "Dots" else "Icons", Mx.Phosphor, true) { dots = !dots }
                        }
                    }
                }
            }
        }

        // right-edge floating buttons, clear of the canvas centre and the bottom sheet
        Column(
            Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            MapFab("layers", "Map layers and base map picker", active = layersOn, help = "map.layers") { layersOn = !layersOn }
            MapFab("list", "List of signal sources", active = listOn, help = "map.list") {
                listOn = !listOn; if (listOn) live = Sightings.live()
            }
            MapFab("compass", "Legend and compass key", active = legendOn, help = "map.key") { legendOn = !legendOn }
            MapFab("plus", "Zoom in", help = "map.zoom") { zoom = (zoom * 1.5f).coerceAtMost(10f) }
            MapFab("minus", "Zoom out", help = "map.zoom") { zoom = (zoom / 1.5f).coerceAtLeast(0.5f) }
            MapFab("compass", if (headingUp) "Heading-up on, tap for north-up" else "North-up, tap for heading-up", active = headingUp, help = "map.heading") {
                headingUp = !headingUp
                mapPrefs.edit().putBoolean("heading_up", headingUp).apply()
            }
            MapFab("target", "Recenter map on me", help = "map.center") { pan = Offset.Zero; zoom = 1f; sel = null }
        }

        // bottom panel
        Column(
            Modifier.align(Alignment.BottomCenter).onSizeChanged { if (sel == null && !listOn) botPx = it.height.toFloat() }
                .fillMaxWidth().navigationBarsPadding().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (legendOn) {
                Glass(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LegendRow(C_WIFI, "Wi-Fi access point")
                        LegendRow(C_BLE, "Bluetooth LE device")
                        LegendRow(C_CELL, "Cell signal or tower")
                        LegendRow(C_CAM, "Camera (OpenStreetMap), or a red pulse = flagged")
                        LegendRow(C_SIGNAL, "Traffic signal (OpenStreetMap)")
                        LegendRow(C_TRANSIT, "Bus stop (OpenStreetMap)")
                        LegendRow(Mx.Phosphor, "Mint cone = where the phone points; accuracy circle around you")
                        LegendRow(Blue, "Blue ring = approved by you")
                        Text("Faint circle = estimated error. Dot fades as the error grows. Positions of signals are estimates from where you heard them.", color = Mx.Dim, fontSize = 11.sp)
                    }
                }
            }
            if (trk != null) {
                Glass(Modifier.fillMaxWidth()) {
                    TrackPanel(
                        s = trk!!, myLat = fix?.lat, myLon = fix?.lon,
                        onStop = { BleTracker.stop(ctx) },
                        onFocus = {
                            val t = trk
                            val fx = fix
                            if (t?.estLat != null && t.estLon != null && fx != null) {
                                val base = lastPpm[0] / zoom
                                val dx = (t.estLon - fx.lon) * 111320.0 * cos(Math.toRadians(fx.lat))
                                val dy = (t.estLat - fx.lat) * 110540.0
                                zoom = max(zoom, 2f)
                                pan = Offset((-dx * base * zoom).toFloat(), (dy * base * zoom).toFloat())
                            }
                        }
                    )
                }
            }
            if (listOn) {
                Glass(Modifier.fillMaxWidth()) {
                    SourceList(
                        rows = buildRows(live, ests, layers), fx = fix, onPick = { pickRow(it) },
                        onExport = { thread { note = Sightings.exportGeoJson(ctx, Sightings.estimates()) } },
                        onClose = { listOn = false }
                    )
                }
            }
            AnimatedVisibility(
                visible = sel != null,
                enter = fadeIn() + slideInVertically { it / 3 },
                exit = fadeOut() + slideOutVertically { it / 3 }
            ) {
            sel?.let { p ->
                Glass(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                        // bottom-sheet drag handle
                        Box(
                            Modifier.align(Alignment.CenterHorizontally).size(width = 40.dp, height = 4.dp)
                                .clip(RoundedCornerShape(50)).background(Mx.Dim.copy(alpha = 0.55f))
                        )
                        Spacer(Modifier.size(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(p.color))
                            Spacer(Modifier.width(8.dp))
                            Text(p.title, color = p.color, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            TextButton(help = "close", onClick = { sel = null }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                                Text("[x]", color = Mx.Dim, fontSize = 12.sp)
                            }
                        }
                        Column(Modifier.heightIn(max = 150.dp).verticalScroll(rememberScrollState())) {
                            for (l in p.lines) Text(l, color = if (l.startsWith("!")) Mx.Amber else Mx.Dim, fontSize = 11.sp)
                        }
                        if (p.track != null) {
                            TextButton(
                                help = "ble.track",
                                onClick = {
                                    BleTracker.start(ctx, p.track, p.title, p.roughLat, p.roughLon)
                                    radiusM = 30; zoom = 1f; pan = Offset.Zero
                                    listOn = false
                                    sel = null
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp)
                            ) { Text("[track this device]", color = Mx.Phosphor, fontSize = 13.sp) }
                        }
                    }
                }
            }
            }
            if (trk == null) Glass(Modifier.fillMaxWidth()) {
                val src = data?.source ?: "no map yet"
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val f = fix
                    if (f != null) {
                        Text(
                            "${Geo.fmtCoord(f.lat, f.lon)}  ·  ${Geo.plusCode(f.lat, f.lon)}",
                            color = Mx.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1
                        )
                        val bits = ArrayList<String>()
                        bits.add("GPS ±${f.acc.roundToInt()} m (${f.provider})")
                        heading?.let { bits.add("heading ${it.roundToInt()}° ${Geo.compass(it.toDouble())}") }
                            ?: f.bearingDeg.takeIf { it >= 0f }?.let { bits.add("course ${it.roundToInt()}° ${Geo.compass(it.toDouble())}") }
                        if (f.speedMps >= 0.5f) bits.add(String.format(java.util.Locale.US, "%.1f mph", f.speedMps * 2.23694f))
                        if (!f.altM.isNaN()) bits.add("alt ${f.altM.roundToInt()} m")
                        bits.add("zoom ${String.format(java.util.Locale.US, "%.1f", zoom)}x")
                        Text(bits.joinToString("  ·  "), color = Mx.Dim, fontSize = 11.sp, maxLines = 1)
                        for (line in placeLines.take(2)) {
                            Text(line, color = Mx.Dim, fontSize = 11.sp, maxLines = 1)
                        }
                        Text("MGRS ${Mgrs.format(f.lat, f.lon)}  ·  ${Geo.fmtDms(f.lat, f.lon)}", color = Mx.Dim.copy(alpha = 0.9f), fontSize = 10.sp, maxLines = 1)
                    } else {
                        Text("Waiting for location…", color = Mx.Dim, fontSize = 12.sp)
                    }
                    val flaggedN = ests.count { it.flag }
                    val newN = ests.count { System.currentTimeMillis() - it.first < 600_000L }
                    Text(
                        "SIGNALS Wi-Fi $nWifi · BLE $nBle · Cell $nCell · LAN ${conns.count { it.source == com.example.secmon.model.Source.LAN && it.endedAt == null }}  |  flagged $flaggedN · new $newN",
                        color = if (flaggedN > 0) Mx.Amber else Mx.Dim, fontSize = 11.sp, maxLines = 1
                    )
                    Text(
                        "BASE ${baseMap.label} · tiles ${tileStats.loaded} ok / ${tileStats.failed} failed" +
                            (if (tileStats.failed > 0 && tileStats.loaded == 0) " (${tileStats.lastError})" else "") +
                            "  |  OSM $src · ${ld?.nBld ?: 0} bldg ${ld?.nRoad ?: 0} rd ${ld?.nCam ?: 0} cam ${ld?.nPoi ?: 0} places",
                        color = Mx.Dim, fontSize = 11.sp, maxLines = 1
                    )
                    if (baseMap.id == "none") {
                        Text("Base map is Off: tap the layers button and pick Hybrid or Streets for street/building tiles.", color = Mx.Amber, fontSize = 11.sp)
                    }
                    fix?.let {
                        if (it.acc > 25f) Text("GPS ±${it.acc.roundToInt()} m is too weak to place sources (needs 25 m or better). Move near a window or outside. Sources still show in the list.", color = Mx.Amber, fontSize = 11.sp)
                    }
                    if (data != null && (ld?.nBld ?: 0) == 0) {
                        Text("No building footprints in the downloaded map data for this area. Tap Sync to retry; street tiles still show buildings.", color = Mx.Amber, fontSize = 11.sp)
                    }
                    err?.let { Text("Map download failed: $it (showing signals only)", color = Mx.Amber, fontSize = 11.sp) }
                    if (ests.any { !it.located && it.kind == "WIFI" }) {
                        Text("Unplaced sources: walk 10 m+ around them. See the list button.", color = Mx.Dim, fontSize = 11.sp)
                    }
                    if (note.isNotEmpty()) Text(note, color = Mx.Phosphor, fontSize = 11.sp)
                }
            }
        }

        if (fix == null) {
            val hasPerm = LocationTracker.hasPermission(ctx)
            val svcOn = LocationTracker.servicesOn(ctx)
            Glass(Modifier.align(Alignment.Center).padding(24.dp)) {
                Column(Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    ProIcon("map", Mx.Phosphor, 36.dp)
                    Spacer(Modifier.size(8.dp))
                    Text(
                        when {
                            !hasPerm -> "Location permission needed"
                            !svcOn -> "Location is turned off"
                            else -> "Waiting for your location"
                        },
                        color = Mx.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        when {
                            !hasPerm -> "The street map, Wi-Fi names and signal placement all need precise location. Nothing is uploaded; tiles and street data are fetched for the area around you."
                            !svcOn -> "Turn on Location in Android quick settings, then come back. The map will centre on you automatically."
                            else -> "Listening for a GPS fix. Near a window or outside is fastest; the street map loads as soon as you are placed."
                        },
                        color = Mx.Dim, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp)
                    )
                    if (!hasPerm) {
                        ProButton("Allow location", onClick = { onRequestPermissions(); LocationTracker.start(ctx) }, help = "map.allow")
                    } else {
                        ProButton("Retry", onClick = { LocationTracker.restart(ctx) }, help = "map.allow")
                    }
                }
            }
        }
    }
}
