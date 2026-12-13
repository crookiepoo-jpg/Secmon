package com.example.secmon.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.secmon.AppGraph
import com.example.secmon.core.DeviceBook
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Radar tab: a radar view and a network map view, switched by two chips. */
@Composable
fun ScanPage(onNavigate: (String) -> Unit) {
    var mode by remember { mutableStateOf("map") }
    Column(Modifier.fillMaxSize().background(Mx.Bg)) {
        Row(Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((id, label) in listOf("map" to "Network map", "radar" to "Radar")) {
                val sel = mode == id
                Text(
                    label, color = if (sel) Color.Black else Mx.Dim, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (sel) Mx.Phosphor else Mx.Panel)
                        .helpClick("nav.radar") { mode = id }.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
            // Street map must be reachable even if the bottom bar ever fails again.
            Text(
                "Street map", color = Mx.Phosphor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(Mx.Phosphor.copy(alpha = 0.16f))
                    .helpClick("nav.map") { onNavigate("map") }.padding(horizontal = 14.dp, vertical = 7.dp)
            )
        }
        Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.statusBars)) {
            if (mode == "radar") RadarScreen(onNavigate) else NetMapScreen(onNavigate)
        }
    }
}

private class Node(val e: DeviceBook.Entry, val online: Boolean, val connId: String?, val x: Float, val y: Float)

private fun statusColor(e: DeviceBook.Entry, online: Boolean): Color = when {
    e.flagged && !e.approved -> Mx.Bad
    e.approved -> if (online) Mx.Phosphor else Mx.Phosphor.copy(alpha = 0.4f)
    else -> Mx.Amber
}

/**
 * Network map, GEOINT style: abstract relational layout (rings = trust/grouping,
 * never physical location) with a toggleable layer stack composited on one canvas —
 * topology, threat pulse, approval rings, activity heat, historical trails,
 * segment clusters and an optional radar sweep. Grid coordinates are relative
 * units from the ring math, not lat/long. The real street map is MapScreen.
 */
@Composable
fun NetMapScreen(onNavigate: (String) -> Unit) {
    val ctx = LocalContext.current
    val book by DeviceBook.entries.collectAsState()
    val conns by AppGraph.sessions.connections.collectAsState()
    val net by AppGraph.netWatch.state.collectAsState()
    var kind by remember { mutableStateOf("LAN") }
    var onlyApproved by remember { mutableStateOf(false) }
    var selectedKey by remember { mutableStateOf<String?>(null) }
    val measurer = rememberTextMeasurer()
    val hm = SimpleDateFormat("d MMM HH:mm", Locale.US)
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }

    // Layer stack, persisted. Topology is always on.
    val layerPrefs = remember { ctx.getSharedPreferences("netmap", Context.MODE_PRIVATE) }
    var layers by remember { mutableStateOf(NetMapLayerPrefs.decode(layerPrefs.getString("layers", null))) }
    fun toggleLayer(l: MapLayer) {
        layers = NetMapLayerPrefs.toggle(layers, l)
        layerPrefs.edit().putString("layers", NetMapLayerPrefs.encode(layers)).apply()
    }

    val here = DeviceBook.currentNet()
    val live = conns.filter { it.endedAt == null }.associateBy { AppGraph.sessions.keyFor(it) }
    val pool = book.filter { it.source == kind || (kind == "WIFI" && it.source == "WIFI") }
        .filter { kind != "LAN" || it.net == here || it.approved && it.net == here }
        .filter { !onlyApproved || it.approved }
    val ordered = pool.sortedWith(
        compareBy<DeviceBook.Entry> { if (it.flagged && !it.approved) 0 else if (it.approved) 1 else 2 }.thenBy { it.label.lowercase() }
    )
    val shown = ordered.take(NetMapMath.MAX_NODES)
    val hidden = ordered.size - shown.size

    // ring layout: inner ring first, so approved devices are closest to the centre
    val nodes = ArrayList<Node>()
    run {
        var idx = 0
        var ring = 0
        while (idx < shown.size) {
            val cap = NetMapMath.ringCapacity(ring)
            val n = min(cap, shown.size - idx)
            val r = NetMapMath.ringRadius(ring)
            val off = (ring * 0.6f)
            for (i in 0 until n) {
                val e = shown[idx + i]
                val a = off + 2f * PI.toFloat() * i / n
                val lc = live[e.key]
                nodes.add(Node(e, lc != null, lc?.id, 0.5f + cos(a) * r, 0.5f + sin(a) * r))
            }
            idx += n; ring++
        }
    }
    val approvedN = pool.count { it.approved }
    val flaggedN = pool.count { it.flagged && !it.approved }
    val reviewN = pool.count { !it.approved && !it.flagged }
    val onlineN = pool.count { live[it.key] != null }
    val offlineN = pool.count { it.approved && live[it.key] == null }
    val sel = nodes.firstOrNull { it.e.key == selectedKey }

    // Historical trail events per device, from the Timeline's connection log (no new store).
    val trailEvents: Map<String, List<Long>> = remember(conns, kind) {
        val m = HashMap<String, MutableList<Long>>()
        for (c in conns) {
            val k = AppGraph.sessions.keyFor(c)
            val l = m.getOrPut(k) { ArrayList() }
            l.add(c.startedAt); l.add(c.lastSeen); c.endedAt?.let { l.add(it) }
        }
        m.mapValues { (_, v) -> v.distinct().sortedDescending().take(6) }
    }
    val trailN = nodes.count { (trailEvents[it.e.key]?.size ?: 0) > 1 }
    // Segment clusters: bounded groups by subnet / remembered network.
    val segments: Map<String, List<Node>> = nodes.groupBy { NetMapMath.segmentKey(it.e.source, it.e.ip, it.e.net) }
        .filterValues { it.size >= 2 }

    val pulse by rememberInfiniteTransition(label = "threat").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart), label = "p"
    )
    val sweep by rememberInfiniteTransition(label = "sweep").animateFloat(
        0f, 360f, infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart), label = "s"
    )

    Column(Modifier.fillMaxSize().background(Mx.Bg).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        Text("Network map", color = Mx.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(
            if (kind == "LAN") (if (net.kind == "NONE") "Offline. Showing only what is remembered." else "${net.name}  gateway ${net.gateway}") else "Approved devices stay on the map and stay approved.",
            color = Mx.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((id, label) in listOf("LAN" to "LAN", "BLE" to "Bluetooth", "WIFI" to "Wi-Fi")) {
                val s = kind == id
                Text(
                    label, color = if (s) Color.Black else Mx.Dim, fontSize = 12.sp,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (s) Mx.Text else Mx.Panel)
                        .semantics { role = Role.Tab; selected = s; contentDescription = "$label filter" }
                        .helpClick("nav.radar") { kind = id; selectedKey = null }.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            Text(
                if (onlyApproved) "approved only" else "all", color = if (onlyApproved) Color.Black else Mx.Dim, fontSize = 12.sp,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (onlyApproved) Mx.Phosphor else Mx.Panel)
                    .semantics { role = Role.Checkbox; selected = onlyApproved; contentDescription = "Approved only filter" }
                    .helpClick("nav.radar") { onlyApproved = !onlyApproved }.padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }

        // HUD readout bar: tabular counts, every number is data.
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(10.dp)).background(Mx.Panel)
                .border(1.dp, Mx.Line, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            HudStat("NODES", "${pool.size}", Mx.Text)
            HudStat("ONLINE", "$onlineN", Mx.Info)
            HudStat("APPR", "$approvedN", Mx.Phosphor)
            HudStat("REVIEW", "$reviewN", Mx.Amber)
            HudStat("FLAG", "$flaggedN", if (flaggedN > 0) Mx.Bad else Mx.Dim)
            HudStat("GRID", sel?.let { NetMapMath.gridRef(it.x, it.y) } ?: "E+00 N+00", Mx.Dim)
        }

        // Layer stack toggles with live counts.
        SectionTitle("Layers")
        val layerCounts = mapOf(
            MapLayer.TOPOLOGY to nodes.size, MapLayer.THREAT to flaggedN, MapLayer.APPROVAL to approvedN,
            MapLayer.ACTIVITY to onlineN, MapLayer.TRAILS to trailN, MapLayer.SEGMENTS to segments.size,
            MapLayer.SWEEP to -1
        )
        for (chunk in MapLayer.entries.chunked(4)) {
            Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (l in chunk) {
                    val on = l in layers
                    val count = layerCounts[l] ?: 0
                    Text(
                        l.label + if (count >= 0) " $count" else "",
                        color = if (on) Mx.Phosphor else Mx.Dim, fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp))
                            .background(if (on) Mx.Phosphor.copy(alpha = 0.14f) else Mx.Panel)
                            .border(1.dp, if (on) Mx.Phosphor.copy(alpha = 0.5f) else Mx.Line, RoundedCornerShape(8.dp))
                            .semantics {
                                role = Role.Checkbox; selected = on
                                contentDescription = "${l.label} layer" + if (l.alwaysOn) ", always on" else ""
                            }
                            .helpClick("netmap.layers") { toggleLayer(l) }
                            .padding(horizontal = 9.dp, vertical = 6.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(24.dp)).background(Mx.Panel)) {
            Canvas(
                Modifier.fillMaxSize()
                    .semantics { contentDescription = "Network map canvas, ${nodes.size} devices, $flaggedN flagged, $onlineN online" }
                    .pointerInput(nodes.size, kind) {
                        detectTapGestures { p ->
                            var best: Node? = null
                            var bd = 30.dp.toPx()
                            for (n in nodes) {
                                val dx = n.x * size.width - p.x
                                val dy = n.y * size.height - p.y
                                val d = sqrt(dx * dx + dy * dy)
                                if (d < bd) { bd = d; best = n }
                            }
                            selectedKey = best?.e?.key
                        }
                    }
            ) {
                val c = Offset(size.width / 2f, size.height / 2f)
                val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 10f))
                val fineDash = PathEffect.dashPathEffect(floatArrayOf(4f, 6f))

                // Fine relative grid + coordinate ticks (abstract units, centre 0, edge ±50).
                val gridCol = Mx.Line.copy(alpha = 0.35f)
                for (i in 1..9) {
                    val f = i / 10f
                    drawLine(gridCol, Offset(size.width * f, 0f), Offset(size.width * f, size.height), 0.5.dp.toPx())
                    drawLine(gridCol, Offset(0f, size.height * f), Offset(size.width, size.height * f), 0.5.dp.toPx())
                }
                for ((label, fx, fy) in listOf(
                    Triple("E-50", 0.01f, 0.505f), Triple("E+50", 0.93f, 0.505f),
                    Triple("N+50", 0.505f, 0.015f), Triple("N-50", 0.505f, 0.965f)
                )) {
                    val t = measurer.measure(label, TextStyle(color = Mx.Dim.copy(alpha = 0.7f), fontSize = 8.sp, fontFamily = FontFamily.Monospace))
                    drawText(t, topLeft = Offset(size.width * fx, size.height * fy))
                }

                // Segment clusters under everything else.
                if (MapLayer.SEGMENTS in layers) {
                    for ((name, members) in segments) {
                        val cx = members.map { it.x }.average().toFloat() * size.width
                        val cy = members.map { it.y }.average().toFloat() * size.height
                        var r = 26.dp.toPx()
                        for (m in members) {
                            val dx = m.x * size.width - cx; val dy = m.y * size.height - cy
                            r = max(r, sqrt(dx * dx + dy * dy) + 18.dp.toPx())
                        }
                        drawCircle(Mx.Info.copy(alpha = 0.05f), r, Offset(cx, cy))
                        drawCircle(Mx.Info.copy(alpha = 0.35f), r, Offset(cx, cy), style = Stroke(1.dp.toPx(), pathEffect = fineDash))
                        val t = measurer.measure(name.take(18), TextStyle(color = Mx.Info.copy(alpha = 0.8f), fontSize = 8.sp, fontFamily = FontFamily.Monospace))
                        drawText(t, topLeft = Offset((cx - t.size.width / 2f).coerceIn(2f, size.width - t.size.width - 2f), (cy - r - 12.dp.toPx()).coerceAtLeast(2f)))
                    }
                }

                // Topology: ring guides + spokes.
                for (i in 0..3) drawCircle(Mx.Line.copy(alpha = 0.5f), size.minDimension * NetMapMath.ringRadius(i), c, style = Stroke(1.dp.toPx()))
                for (n in nodes) {
                    val col = statusColor(n.e, n.online)
                    drawLine(col.copy(alpha = if (n.online) 0.55f else 0.3f), c, Offset(n.x * size.width, n.y * size.height), 1.5.dp.toPx(), pathEffect = if (n.online) null else dash)
                }

                // Historical trails: fading event ticks along each spoke.
                if (MapLayer.TRAILS in layers) {
                    for (n in nodes) {
                        val events = trailEvents[n.e.key] ?: continue
                        if (events.size < 2) continue
                        val q = Offset(n.x * size.width, n.y * size.height)
                        for (ev in events) {
                            val f = NetMapMath.trailFraction(ev, now)
                            val p = Offset(c.x + (q.x - c.x) * f, c.y + (q.y - c.y) * f)
                            drawCircle(Mx.Dim.copy(alpha = NetMapMath.trailAlpha(ev, now) * 0.8f), 2.5.dp.toPx(), p)
                        }
                    }
                }

                // Radar sweep scan mode over the same layout.
                if (MapLayer.SWEEP in layers) {
                    val rad = size.minDimension / 2f * 0.96f
                    drawArc(
                        color = Mx.Phosphor.copy(alpha = 0.10f), startAngle = sweep - 42f, sweepAngle = 42f, useCenter = true,
                        topLeft = Offset(c.x - rad, c.y - rad), size = Size(rad * 2f, rad * 2f)
                    )
                    val rr = sweep * PI.toFloat() / 180f
                    drawLine(Mx.Phosphor.copy(alpha = 0.6f), c, Offset(c.x + cos(rr) * rad, c.y + sin(rr) * rad), 1.5.dp.toPx())
                }

                // hub
                drawCircle(Mx.Info.copy(alpha = 0.2f), 26.dp.toPx(), c)
                drawCircle(Mx.Info, 14.dp.toPx(), c)
                val hubLabel = if (kind == "LAN") "router" else "this phone"
                val hl = measurer.measure(hubLabel, TextStyle(color = Mx.Text, fontSize = 10.sp))
                drawText(hl, topLeft = Offset(c.x - hl.size.width / 2f, c.y + 30.dp.toPx()))

                for (n in nodes) {
                    val col = statusColor(n.e, n.online)
                    val q = Offset(n.x * size.width, n.y * size.height)
                    // Activity heat halo, decaying with last-seen age.
                    if (MapLayer.ACTIVITY in layers) {
                        val heat = NetMapMath.heat(n.e.last, now, n.online)
                        if (heat > 0.03f) drawCircle(col.copy(alpha = 0.05f + 0.16f * heat), (10f + 14f * heat).dp.toPx(), q)
                    }
                    // Threat pulse: flagged devices breathe red, review devices amber.
                    if (MapLayer.THREAT in layers && !n.e.approved) {
                        val threat = n.e.flagged
                        val base = if (threat) Mx.Bad else Mx.Amber
                        val pr = (12f + 10f * pulse).dp.toPx()
                        drawCircle(base.copy(alpha = (if (threat) 0.35f else 0.16f) * (1f - pulse)), pr, q, style = Stroke(1.5.dp.toPx()))
                        if (threat) drawCircle(base.copy(alpha = 0.22f), 17.dp.toPx(), q)
                    }
                    if (n.e.key == selectedKey) drawCircle(Mx.Text, 15.dp.toPx(), q, style = Stroke(1.5.dp.toPx()))
                    // Approval symbology: approved solid, unapproved dashed outer ring.
                    if (MapLayer.APPROVAL in layers) {
                        if (n.e.approved) drawCircle(Mx.Phosphor.copy(alpha = 0.7f), 11.dp.toPx(), q, style = Stroke(1.dp.toPx()))
                        else drawCircle(col.copy(alpha = 0.8f), 11.dp.toPx(), q, style = Stroke(1.dp.toPx(), pathEffect = fineDash))
                    }
                    if (n.e.approved || n.e.flagged) drawCircle(col, 8.dp.toPx(), q) else drawCircle(col, 8.dp.toPx(), q, style = Stroke(2.dp.toPx()))
                    if (n.e.gateway) drawCircle(Mx.Info, 3.dp.toPx(), q)
                    if (n.e.approved || n.e.key == selectedKey || nodes.size <= 14) {
                        val t = measurer.measure(n.e.label.take(14), TextStyle(color = if (n.online) Mx.Text else Mx.Dim, fontSize = 9.sp))
                        drawText(t, topLeft = Offset((q.x - t.size.width / 2f).coerceIn(2f, size.width - t.size.width - 2f), q.y + 13.dp.toPx()))
                    }
                }
            }
            if (nodes.isEmpty()) Text(
                if (kind == "LAN") "No devices yet. Tap Scan LAN on the Home tab." else "Nothing remembered yet. Turn on Wireless on the Home tab.",
                color = Mx.Dim, fontSize = 13.sp, modifier = Modifier.align(Alignment.Center).padding(24.dp)
            )
        }
        if (hidden > 0) Text("+$hidden more not drawn. Use approved only to narrow the map.", color = Mx.Dim, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("filled = approved", color = Mx.Phosphor, fontSize = 11.sp)
            Text("dashed ring = unapproved", color = Mx.Amber, fontSize = 11.sp)
            Text("pulse = flagged", color = Mx.Bad, fontSize = 11.sp)
        }
        Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("halo = recent activity", color = Mx.Dim, fontSize = 11.sp)
            Text("ticks = history", color = Mx.Dim, fontSize = 11.sp)
            Text("dashed link = offline", color = Mx.Dim, fontSize = 11.sp)
        }

        if (sel != null) {
            val e = sel.e
            Spacer(Modifier.height(12.dp))
            ProCard(border = statusColor(e, sel.online).copy(alpha = 0.6f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(e.label, color = Mx.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Pill(if (e.approved) "approved" else if (e.flagged) "flagged" else "review", statusColor(e, true))
                }
                Text(
                    "${NetMapMath.gridRef(sel.x, sel.y)}  seg ${NetMapMath.segmentKey(e.source, e.ip, e.net)}  heat ${(NetMapMath.heat(e.last, now, sel.online) * 100).toInt()}%  seen ${NetMapMath.ageLabel(e.last, now)} ago  events ${trailEvents[e.key]?.size ?: 0}",
                    color = Mx.Dim, fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 3.dp)
                )
                if (e.ip.isNotEmpty()) Text("ip ${e.ip}", color = Mx.Dim, fontSize = 12.sp)
                if (e.role.isNotEmpty()) Text(e.role, color = Mx.Dim, fontSize = 12.sp)
                if (e.ports.isNotEmpty()) Text("open ports: ${e.ports}", color = Mx.Dim, fontSize = 12.sp)
                if (e.flag.isNotEmpty()) Text(e.flag, color = Mx.Bad, fontSize = 12.sp)
                Text("first seen ${hm.format(Date(e.first))}   last seen ${hm.format(Date(e.last))}   ${if (sel.online) "online now" else "offline"}", color = Mx.Dim, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!e.approved && sel.connId != null) ProButton("Approve", { AppGraph.sessions.approve(sel.connId) })
                    if (e.approved) ProButton("Un-approve", {
                        if (sel.connId != null) AppGraph.sessions.forget(sel.connId) else AppGraph.sessions.forgetKey(e.key)
                        DeviceBook.setApproved(e.key, false)
                    }, color = Mx.Amber)
                    if (e.ip.isNotEmpty()) ProButton("Copy IP", {
                        ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("ip", e.ip))
                    })
                }
            }
        }

        Text("DEVICES", color = Mx.Dim, fontSize = 11.sp, letterSpacing = 1.2.sp, modifier = Modifier.padding(top = 18.dp, bottom = 4.dp))
        for (e in ordered.take(60)) {
            val on = live[e.key] != null
            Row(
                Modifier.fillMaxWidth().helpClick("nav.radar") { selectedKey = e.key }.padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(9.dp).clip(RoundedCornerShape(50)).background(statusColor(e, on)))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(e.label, color = if (on) Mx.Text else Mx.Dim, fontSize = 13.sp, maxLines = 1)
                    Text(listOf(e.ip, e.role).filter { it.isNotEmpty() }.joinToString("  "), color = Mx.Dim, fontSize = 11.sp, maxLines = 1)
                }
                Pill(if (e.approved) (if (on) "approved" else "approved, offline") else if (e.flagged) "flagged" else "review", statusColor(e, true))
            }
        }
    }
}

@Composable
private fun HudStat(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, maxLines = 1)
        Text(label, color = Mx.Dim, fontSize = 8.sp, letterSpacing = 1.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
    }
}
