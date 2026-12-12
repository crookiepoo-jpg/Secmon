package com.example.secmon.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.secmon.AppGraph
import com.example.secmon.core.DeviceBook
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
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
 * Network map: the router (or this phone) in the middle, devices around it. Approved devices sit on the inner ring and stay
 * there, even when offline (dimmed, dashed link). Unreviewed and flagged devices sit further out.
 */
@Composable
fun NetMapScreen(onNavigate: (String) -> Unit) {
    val ctx = LocalContext.current
    val book by DeviceBook.entries.collectAsState()
    val conns by AppGraph.sessions.connections.collectAsState()
    val net by AppGraph.netWatch.state.collectAsState()
    var kind by remember { mutableStateOf("LAN") }
    var onlyApproved by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    val measurer = rememberTextMeasurer()
    val hm = SimpleDateFormat("d MMM HH:mm", Locale.US)

    val here = DeviceBook.currentNet()
    val live = conns.filter { it.endedAt == null }.associateBy { AppGraph.sessions.keyFor(it) }
    val pool = book.filter { it.source == kind || (kind == "WIFI" && it.source == "WIFI") }
        .filter { kind != "LAN" || it.net == here || it.approved && it.net == here }
        .filter { !onlyApproved || it.approved }
    val ordered = pool.sortedWith(
        compareBy<DeviceBook.Entry> { if (it.flagged && !it.approved) 0 else if (it.approved) 1 else 2 }.thenBy { it.label.lowercase() }
    )
    val shown = ordered.take(48)
    val hidden = ordered.size - shown.size

    // ring layout: inner ring first, so approved devices are closest to the centre
    val nodes = ArrayList<Node>()
    run {
        var idx = 0
        var ring = 0
        while (idx < shown.size) {
            val cap = 6 + 5 * ring
            val n = min(cap, shown.size - idx)
            val r = 0.16f + 0.105f * ring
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
    val offlineN = pool.count { it.approved && live[it.key] == null }
    val sel = nodes.firstOrNull { it.e.key == selected }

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
                        .helpClick("nav.radar") { kind = id; selected = null }.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            Text(
                if (onlyApproved) "approved only" else "all", color = if (onlyApproved) Color.Black else Mx.Dim, fontSize = 12.sp,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (onlyApproved) Mx.Phosphor else Mx.Panel)
                    .helpClick("nav.radar") { onlyApproved = !onlyApproved }.padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("$approvedN approved", Mx.Phosphor); Pill("$reviewN to review", Mx.Amber)
            if (flaggedN > 0) Pill("$flaggedN flagged", Mx.Bad)
            if (offlineN > 0) Pill("$offlineN offline", Mx.Dim)
        }

        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(24.dp)).background(Mx.Panel)) {
            Canvas(
                Modifier.fillMaxSize().pointerInput(nodes.size, kind) {
                    detectTapGestures { p ->
                        var best: Node? = null
                        var bd = 30.dp.toPx()
                        for (n in nodes) {
                            val dx = n.x * size.width - p.x
                            val dy = n.y * size.height - p.y
                            val d = sqrt(dx * dx + dy * dy)
                            if (d < bd) { bd = d; best = n }
                        }
                        selected = best?.e?.key
                    }
                }
            ) {
                val c = Offset(size.width / 2f, size.height / 2f)
                for (i in 0..3) drawCircle(Mx.Line.copy(alpha = 0.5f), size.minDimension * (0.16f + 0.105f * i), c, style = Stroke(1.dp.toPx()))
                val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 10f))
                for (n in nodes) {
                    val col = statusColor(n.e, n.online)
                    drawLine(col.copy(alpha = if (n.online) 0.55f else 0.3f), c, Offset(n.x * size.width, n.y * size.height), 1.5.dp.toPx(), pathEffect = if (n.online) null else dash)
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
                    if (n.e.flagged && !n.e.approved) drawCircle(col.copy(alpha = 0.25f), 17.dp.toPx(), q)
                    if (n.e.key == selected) drawCircle(Mx.Text, 14.dp.toPx(), q, style = Stroke(1.5.dp.toPx()))
                    if (n.e.approved || n.e.flagged) drawCircle(col, 8.dp.toPx(), q) else drawCircle(col, 8.dp.toPx(), q, style = Stroke(2.dp.toPx()))
                    if (n.e.gateway) drawCircle(Mx.Info, 3.dp.toPx(), q)
                    if (n.e.approved || n.e.key == selected || nodes.size <= 14) {
                        val t = measurer.measure(n.e.label.take(14), TextStyle(color = if (n.online) Mx.Text else Mx.Dim, fontSize = 9.sp))
                        drawText(t, topLeft = Offset((q.x - t.size.width / 2f).coerceIn(2f, size.width - t.size.width - 2f), q.y + 11.dp.toPx()))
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
            Text("ring = review", color = Mx.Amber, fontSize = 11.sp)
            Text("red = flagged", color = Mx.Bad, fontSize = 11.sp)
            Text("dashed = offline", color = Mx.Dim, fontSize = 11.sp)
        }

        if (sel != null) {
            val e = sel.e
            Spacer(Modifier.height(12.dp))
            ProCard(border = statusColor(e, sel.online).copy(alpha = 0.6f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(e.label, color = Mx.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Pill(if (e.approved) "approved" else if (e.flagged) "flagged" else "review", statusColor(e, true))
                }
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
                Modifier.fillMaxWidth().helpClick("nav.radar") { selected = e.key }.padding(vertical = 7.dp),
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
