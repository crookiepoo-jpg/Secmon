package com.example.secmon.ui

import androidx.compose.animation.core.LinearEasing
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

private val C_WIFI = Color(0xFF22D3EE)
private val C_BLE = Color(0xFFA78BFA)
private val C_CELL = Color(0xFFFFB000)
private val C_CAM = Color(0xFFEF4444)
private val C_POI = Color(0xFF94A3B8)
private val C_WATER = Color(0xFF38BDF8)
private val C_PARK = Color(0xFF22C55E)

private val radiusOptions = listOf(30 to "100ft", 100 to "1", 200 to "2", 300 to "3", 400 to "4", 500 to "5", 600 to "6")

private class Pick(
    val title: String, val color: Color, val lines: List<String>, val id: String? = null,
    val track: String? = null, val roughLat: Double? = null, val roughLon: Double? = null
)
private class Hit(val at: Offset, val obj: Any)

private class MapLayers(
    val bld: Path, val roadMajor: Path, val roadMinor: Path, val trail: Path,
    val water: Path, val stream: Path, val park: Path, val power: Path, val rail: Path,
    val points: List<OsmFetcher.Feature>, val nBld: Int, val nRoad: Int, val nCam: Int, val nTower: Int
)

private val MAJOR = setOf("motorway", "trunk", "primary", "secondary", "motorway_link", "trunk_link", "primary_link", "secondary_link")
private val TRAIL = setOf("footway", "path", "cycleway", "steps", "pedestrian", "track", "bridleway", "corridor")

private fun buildLayers(d: OsmFetcher.MapData): MapLayers {
    val mLat = 110540.0
    val mLon = 111320.0 * cos(Math.toRadians(d.lat0))
    val bld = Path(); val major = Path(); val minor = Path(); val trail = Path()
    val water = Path(); val stream = Path(); val park = Path(); val power = Path(); val rail = Path()
    val pts = ArrayList<OsmFetcher.Feature>()
    var nb = 0; var nr = 0; var nc = 0; var nt = 0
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
        "BUILDING" -> { add(bld, f.pts, true); nb++ }
        "ROAD" -> {
            nr++
            when (f.sub) {
                in MAJOR -> add(major, f.pts, false)
                in TRAIL -> add(trail, f.pts, false)
                else -> add(minor, f.pts, false)
            }
        }
        "WATER" -> add(water, f.pts, true)
        "STREAM" -> add(stream, f.pts, false)
        "PARK" -> add(park, f.pts, true)
        "POWER" -> add(power, f.pts, false)
        "RAIL" -> add(rail, f.pts, false)
        "CAMERA" -> { pts.add(f); nc++ }
        "TOWER" -> { pts.add(f); nt++ }
        else -> pts.add(f)
    }
    return MapLayers(bld, major, minor, trail, water, stream, park, power, rail, pts, nb, nr, nc, nt)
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
    for (ty in y0..y1) for (tx in x0..x1) {
        val bmp = TileLayer.get(p, z, tx, ty) ?: continue
        val left = cx + ((TileLayer.lonOf(tx.toDouble(), z) - fx.lon) * mLonF * ppm).toFloat()
        val right = cx + ((TileLayer.lonOf(tx + 1.0, z) - fx.lon) * mLonF * ppm).toFloat()
        val top = cy - ((TileLayer.latOf(ty.toDouble(), z) - fx.lat) * 110540.0 * ppm).toFloat()
        val bottom = cy - ((TileLayer.latOf(ty + 1.0, z) - fx.lat) * 110540.0 * ppm).toFloat()
        drawImage(
            bmp,
            srcOffset = IntOffset.Zero, srcSize = IntSize(bmp.width, bmp.height),
            dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
            dstSize = IntSize((right - left).roundToInt() + 1, (bottom - top).roundToInt() + 1)
        )
    }
    if (p.dim > 0f) drawRect(Color.Black.copy(alpha = p.dim), Offset.Zero, Size(w, h))
}

@Composable
private fun Glass(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(12.dp)).background(Mx.Panel.copy(alpha = 0.86f))
            .border(1.dp, Mx.Line, RoundedCornerShape(12.dp))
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
            .heightIn(min = 40.dp).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (on) color else Mx.Dim.copy(alpha = 0.5f)))
        Spacer(Modifier.width(6.dp))
        Text(text, fontSize = 11.sp, color = if (on) color else Mx.Dim)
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
    val f = o as OsmFetcher.Feature
    lines.add("${f.kind.lowercase()}: ${f.sub}")
    if (f.info.isNotEmpty()) lines.add(f.info)
    if (fx != null && f.pts.size >= 2) lines.add("${Geo.dist(fx.lat, fx.lon, f.pts[0], f.pts[1]).roundToInt()} m ${Geo.dir(fx.lat, fx.lon, f.pts[0], f.pts[1])} of you")
    lines.add("source: OpenStreetMap")
    return Pick(f.name.ifEmpty { f.sub }, if (f.kind == "CAMERA") C_CAM else if (f.kind == "TOWER") C_CELL else C_POI, lines)
}

@Composable
fun MapScreen(onBack: () -> Unit, onRequestPermissions: () -> Unit) {
    val ctx = LocalContext.current
    val fix by LocationTracker.fix.collectAsState()
    val ver by Sightings.version.collectAsState()
    val conns by AppGraph.sessions.connections.collectAsState()

    var radiusM by remember { mutableStateOf(300) }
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
    var layers by remember { mutableStateOf(setOf("WIFI", "BLE", "CELL", "CAM", "BLD", "ROAD", "HEAT", "POI")) }
    var sel by remember { mutableStateOf<Pick?>(null) }
    val trk by BleTracker.state.collectAsState()
    var note by remember { mutableStateOf("") }
    var listOn by remember { mutableStateOf(false) }
    var layersOn by remember { mutableStateOf(false) }
    var live by remember { mutableStateOf<List<Sightings.Live>>(emptyList()) }
    val lastPpm = remember { FloatArray(1) { 1f } }
    val baseMap by TileLayer.base.collectAsState()
    val tileVer by TileLayer.version.collectAsState()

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
        val r = withContext(Dispatchers.IO) { runCatching { OsmFetcher.fetch(ctx, f.lat, f.lon, max(radiusM, 150), force) } }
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
        onDispose { LocationTracker.hold(ctx.applicationContext, "map", false) }
    }

    fun toggle(k: String) { layers = if (k in layers) layers - k else layers + k }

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

            // photo or street tiles underneath everything
            if (tileVer >= 0 && baseMap.id != "none") {
                drawTiles(baseMap, fx, cx, cy, ppm, w, h, mLonF)
                txt(textPaint, baseMap.attr, 12.dp.toPx(), topPx + freeH - 6.dp.toPx(), Color.White.copy(alpha = 0.85f).toArgb(), 9f)
            }

            // block grid
            for (k in -20..20) {
                val gx = cx + k * step * ppm
                val gy = cy + k * step * ppm
                if (gx in 0f..w) drawLine(Mx.Line.copy(alpha = 0.3f), Offset(gx, 0f), Offset(gx, h), 1f)
                if (gy in 0f..h) drawLine(Mx.Line.copy(alpha = 0.3f), Offset(0f, gy), Offset(w, gy), 1f)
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
                        drawPath(ld.bld, Mx.Phosphor.copy(alpha = 0.08f))
                        drawPath(ld.bld, Mx.Dim.copy(alpha = 0.6f), style = Stroke(width = 1.dp.toPx() * u))
                    }
                    if ("ROAD" in layers) {
                        val cap = StrokeCap.Round
                        val jn = StrokeJoin.Round
                        drawPath(ld.trail, Mx.Dim.copy(alpha = 0.4f), style = Stroke(width = 1.dp.toPx() * u, cap = cap, join = jn))
                        drawPath(ld.roadMinor, Mx.Dim.copy(alpha = 0.7f), style = Stroke(width = 2.2.dp.toPx() * u, cap = cap, join = jn))
                        drawPath(ld.roadMajor, Mx.Phosphor.copy(alpha = 0.6f), style = Stroke(width = 4.dp.toPx() * u, cap = cap, join = jn))
                        drawPath(ld.rail, C_POI.copy(alpha = 0.7f), style = Stroke(width = 2.dp.toPx() * u))
                    }
                    drawPath(
                        ld.power, Mx.Amber.copy(alpha = 0.5f),
                        style = Stroke(width = 1.dp.toPx() * u, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f * u, 6f * u)))
                    )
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
                val col = if (isCam) C_CAM else if (isTower) C_CELL else C_POI
                val r = if (isCam || isTower) 6.dp.toPx() else 3.dp.toPx()
                marker(if (isCam) "CAMERA" else if (isTower) "TOWER" else "POI", p, r, col, null)
                if (isCam || isTower || zoom >= 2f) {
                    val t = f.name.ifEmpty { f.sub }
                    if (t.isNotEmpty() && (isCam || isTower || zoom >= 2.5f)) {
                        txt(textPaint, t.take(18), p.x + r + 4f, p.y + 4f, col.copy(alpha = 0.9f).toArgb(), 10f)
                    }
                }
                if (isCam || isTower || "POI" in layers) hits.add(Hit(p, f))
            }

            // heard signals
            for (e in shownEsts) {
                val col = kindColor(e.kind)
                if (!e.located) {
                    // not enough readings to place it: a faint ring around you showing distance only
                    if (System.currentTimeMillis() - e.last > 90_000) continue
                    drawCircle(col.copy(alpha = 0.3f), e.spreadM.toFloat() * ppm, you, style = Stroke(width = 1.dp.toPx(), pathEffect = dash))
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
                if (zoom >= 1.6f) txt(textPaint, "${if (e.kind == "WIFI") "Wi-Fi" else if (e.kind == "BLE") "BLE" else "Cell"} ${e.label.take(12)} +/-${e.spreadM.roundToInt()}m", p.x + r * 1.6f, p.y + 4f, col.copy(alpha = 0.95f).toArgb(), 10f)
                if (sel?.id == e.kind + "|" + e.id) drawCircle(Color.White, 14.dp.toPx(), p, style = Stroke(width = 2.dp.toPx()))
                hits.add(Hit(p, e))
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

            // you: accuracy, ripple, dot
            val acc = (fx.acc * ppm).coerceAtLeast(8f)
            drawCircle(Mx.Phosphor.copy(alpha = 0.08f), acc, you)
            drawCircle(Mx.Phosphor.copy(alpha = 0.25f), acc, you, style = Stroke(width = 1.dp.toPx()))
            drawCircle(Mx.Phosphor.copy(alpha = (1f - pulse) * 0.5f), (8f + 36f * pulse).dp.toPx(), you, style = Stroke(width = 2.dp.toPx()))
            drawCircle(Color.Black, 8.dp.toPx(), you)
            drawCircle(Mx.Phosphor, 6.dp.toPx(), you)

            // scale bar
            val opts = listOf(5f, 10f, 25f, 50f, 100f, 200f, 500f)
            val m = opts.lastOrNull { it * ppm <= 110.dp.toPx() } ?: opts.first()
            val bx = 16.dp.toPx()
            val by = topPx + freeH - 26.dp.toPx()
            drawLine(Mx.Phosphor, Offset(bx, by), Offset(bx + m * ppm, by), 2.dp.toPx())
            drawLine(Mx.Phosphor, Offset(bx, by - 5.dp.toPx()), Offset(bx, by + 5.dp.toPx()), 2.dp.toPx())
            drawLine(Mx.Phosphor, Offset(bx + m * ppm, by - 5.dp.toPx()), Offset(bx + m * ppm, by + 5.dp.toPx()), 2.dp.toPx())
            txt(textPaint, if (radiusM < 100) "${m.toInt()} m / ${(m * 3.28f).roundToInt()} ft" else "${m.toInt()} m", bx, by - 10.dp.toPx(), Mx.Phosphor.toArgb(), 10f)
            txt(textPaint, "N ^", w - 40.dp.toPx(), topPx + 28.dp.toPx(), Mx.Phosphor.toArgb(), 11f)
        }

        // top panel
        Column(
            Modifier.onSizeChanged { topPx = it.height.toFloat() }.fillMaxWidth().statusBarsPadding().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Glass(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(help = "back", onClick = onBack, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("<", color = Mx.Dim, fontSize = 12.sp)
                        }
                        Text("> MAP_", color = Mx.Phosphor, fontSize = 16.sp, maxLines = 1, softWrap = false, modifier = Modifier.weight(1f))
                        TextButton(help = "map.key", onClick = { legendOn = !legendOn }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("[key]", color = Mx.Dim, fontSize = 12.sp)
                        }
                        TextButton(help = "map.sync", onClick = {
                            forceNext = true; attempts = 0; reload++; com.example.secmon.AppGraph.refreshAll(); note = "Refreshing all layers..."
                        }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text(if (loading) "[...]" else "[sync]", color = Mx.Phosphor, fontSize = 12.sp)
                        }
                        TextButton(help = "map.list", onClick = { listOn = !listOn; if (listOn) live = Sightings.live() }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("[list ${shownEsts.size}]", color = if (listOn) Mx.Phosphor else Mx.Dim, fontSize = 12.sp)
                        }
                        TextButton(help = "map.layers", onClick = { layersOn = !layersOn }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("[layers]", color = if (layersOn) Mx.Phosphor else Mx.Dim, fontSize = 12.sp)
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(start = 8.dp, end = 8.dp, bottom = 6.dp)
                    ) {
                        Text("range", color = Mx.Dim, fontSize = 11.sp)
                        Spacer(Modifier.width(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for ((mt, lab) in radiusOptions) Chip(lab, Mx.Phosphor, radiusM == mt) {
                                radiusM = mt; zoom = 1f; pan = Offset.Zero
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Text("blocks", color = Mx.Dim, fontSize = 11.sp)
                        if (zoom != 1f || pan != Offset.Zero) {
                            Spacer(Modifier.width(8.dp))
                            Chip("Center", Mx.Amber, true) { pan = Offset.Zero; zoom = 1f; sel = null }
                        }
                    }
                }
            }
            if (layersOn) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("Base: ${baseMap.label}", Mx.Phosphor, baseMap.id != "none") {
                    val opts = TileLayer.available()
                    val i = opts.indexOfFirst { it.id == baseMap.id }
                    TileLayer.setBase(opts[(i + 1) % opts.size].id)
                }
                Chip("Wi-Fi $nWifi", C_WIFI, "WIFI" in layers) { toggle("WIFI") }
                Chip("BLE $nBle", C_BLE, "BLE" in layers) { toggle("BLE") }
                Chip("Cell $nCell", C_CELL, "CELL" in layers) { toggle("CELL") }
                Chip("Cameras ${ld?.nCam ?: 0}", C_CAM, "CAM" in layers) { toggle("CAM") }
                Chip("Buildings ${ld?.nBld ?: 0}", Mx.Dim, "BLD" in layers) { toggle("BLD") }
                Chip("Roads ${ld?.nRoad ?: 0}", Mx.Phosphor, "ROAD" in layers) { toggle("ROAD") }
                Chip("Heat", Mx.Amber, "HEAT" in layers) { toggle("HEAT") }
                Chip(if (dots) "Dots" else "Icons", Mx.Phosphor, true) { dots = !dots }
                Chip("Places", C_POI, "POI" in layers) { toggle("POI") }
            }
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
            sel?.let { p ->
                Glass(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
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
            if (trk == null) Glass(Modifier.fillMaxWidth()) {
                val src = data?.source ?: "no map yet"
                val gps = fix?.let { "GPS +/- ${it.acc.roundToInt()} m" } ?: "waiting for location"
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text("$gps | $src | ${ld?.nBld ?: 0} bldg ${ld?.nRoad ?: 0} rd", color = Mx.Dim, fontSize = 11.sp, maxLines = 1)
                    fix?.let {
                        if (it.acc > 25f) Text("GPS +/- ${it.acc.roundToInt()} m is too weak to place sources (needs 25 m or better). Move near a window or outside. Sources still show in [list].", color = Mx.Amber, fontSize = 11.sp)
                    }
                    if (data != null && (ld?.nBld ?: 0) == 0) {
                        Text("No buildings in the map data. Tap [sync] to download again.", color = Mx.Dim, fontSize = 11.sp)
                    }
                    err?.let { Text("map download failed: $it (showing signals only)", color = Mx.Amber, fontSize = 11.sp) }
                    if (ests.any { !it.located && it.kind == "WIFI" }) {
                        Text("Unplaced sources: walk 10 m+ around them. See [list].", color = Mx.Dim, fontSize = 11.sp)
                    }
                    if (note.isNotEmpty()) Text(note, color = Mx.Phosphor, fontSize = 11.sp)
                }
            }
        }

        if (fix == null) {
            Glass(Modifier.align(Alignment.Center).padding(24.dp)) {
                Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Waiting for your location", color = Mx.Phosphor, fontSize = 14.sp)
                    Text("Turn on location and allow it for SecMon.", color = Mx.Dim, fontSize = 11.sp)
                    TextButton(help = "map.allow", onClick = { onRequestPermissions(); LocationTracker.start(ctx) }) {
                        Text("[allow location]", color = Mx.Phosphor, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}
