package com.example.secmon.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.detectTapGestures
import com.example.secmon.AppGraph
import com.example.secmon.detect.LanScanner
import com.example.secmon.geo.BleTracker
import com.example.secmon.geo.Sightings
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

private class Blip(
    val key: String,
    val kind: String,
    val title: String,
    val sub: String,
    val r: Float,
    val ang: Float,
    val color: Color,
    val risk: Boolean,
    val id: String,
    val ports: String
)

private fun buildBlips(): List<Blip> {
    val out = ArrayList<Blip>()
    for (d in LanScanner.last) {
        if (d.self) continue
        val r = if (d.rtt != Int.MAX_VALUE) (0.25f + (ln(1f + d.rtt.coerceAtMost(200)) / ln(201f)) * 0.6f) else 0.88f
        val ang = (abs(d.ip.hashCode()) % 3600) / 3600f * (2f * PI.toFloat())
        val col = when {
            d.risk.isNotEmpty() -> Mx.Bad
            d.isNew -> Mx.Amber
            d.gateway -> Mx.Info
            else -> Mx.Phosphor
        }
        out.add(
            Blip("lan:${d.ip}", "LAN", d.name.ifEmpty { d.ip }, "${d.ip}  ${d.role}" + if (d.risk.isNotEmpty()) "\n${d.risk}" else "",
                r.coerceIn(0.2f, 0.92f), ang, col, d.risk.isNotEmpty(), d.ip, d.ports.joinToString(" "))
        )
    }
    for (l in Sightings.live().take(60)) {
        val r = ((-l.rssi - 35) / 60f).coerceIn(0.12f, 0.95f)
        val ang = (abs(l.id.hashCode()) % 3600) / 3600f * (2f * PI.toFloat())
        val col = when (l.kind.uppercase()) {
            "BLE" -> Mx.Violet
            "WIFI" -> Mx.Info
            else -> Mx.Dim
        }
        out.add(Blip("${l.kind}:${l.id}", l.kind.uppercase(), l.label.ifEmpty { l.id }, "${l.kind}  ${l.rssi} dBm  ${l.id}", r, ang, col, false, l.id, ""))
    }
    return out
}

/** Animated radar of everything heard: LAN devices by response time, Wi-Fi and Bluetooth by signal strength. */
@Composable
fun RadarScreen(onNavigate: (String) -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as Activity
    val lanRunning by LanScanner.running.collectAsState()
    var tick by remember { mutableStateOf(0) }
    var selected by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            tick++
        }
    }
    val blips = remember(tick) { buildBlips() }
    val sel = blips.firstOrNull { it.key == selected }
    val sweep by rememberInfiniteTransition(label = "sweep").animateFloat(
        0f, 360f, infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart), label = "a"
    )

    Column(Modifier.fillMaxSize().background(Mx.Bg).statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Radar", color = Mx.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            ProButton(if (lanRunning) "Scanning..." else "Scan LAN", {
                if (!LanScanner.running.value) Thread {
                    try { LanScanner.scan(activity, AppGraph.sessions) } catch (_: Throwable) { }
                }.also { it.isDaemon = true }.start()
            }, help = "home.lan")
        }
        Text("${blips.size} signals. Closer to the centre means a faster reply or a stronger signal.", color = Mx.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))

        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(24.dp)).background(Mx.Panel)) {
            Canvas(
                Modifier.fillMaxSize().pointerInput(blips) {
                    detectTapGestures { p ->
                        val c = Offset(size.width / 2f, size.height / 2f)
                        val rad = min(size.width, size.height) / 2f * 0.92f
                        var best: Blip? = null
                        var bd = 34.dp.toPx()
                        for (b in blips) {
                            val q = Offset(c.x + cos(b.ang) * b.r * rad, c.y + sin(b.ang) * b.r * rad)
                            val dd = sqrt((q.x - p.x) * (q.x - p.x) + (q.y - p.y) * (q.y - p.y))
                            if (dd < bd) { bd = dd; best = b }
                        }
                        selected = best?.key
                    }
                }
            ) {
                val c = Offset(size.width / 2f, size.height / 2f)
                val rad = min(size.width, size.height) / 2f * 0.92f
                for (i in 1..4) drawCircle(Mx.Line, rad * i / 4f, c, style = Stroke(1.dp.toPx()))
                drawLine(Mx.Line, Offset(c.x - rad, c.y), Offset(c.x + rad, c.y), 1.dp.toPx())
                drawLine(Mx.Line, Offset(c.x, c.y - rad), Offset(c.x, c.y + rad), 1.dp.toPx())
                // sweep wedge and edge
                drawArc(
                    color = Mx.Phosphor.copy(alpha = 0.16f), startAngle = sweep - 42f, sweepAngle = 42f, useCenter = true,
                    topLeft = Offset(c.x - rad, c.y - rad), size = Size(rad * 2f, rad * 2f)
                )
                val rr = sweep * PI.toFloat() / 180f
                drawLine(Mx.Phosphor.copy(alpha = 0.7f), c, Offset(c.x + cos(rr) * rad, c.y + sin(rr) * rad), 2.dp.toPx())
                // blips
                for (b in blips) {
                    val q = Offset(c.x + cos(b.ang) * b.r * rad, c.y + sin(b.ang) * b.r * rad)
                    if (b.risk) drawCircle(b.color.copy(alpha = 0.22f), 13.dp.toPx(), q)
                    if (b.key == selected) drawCircle(Mx.Text, 11.dp.toPx(), q, style = Stroke(1.5.dp.toPx()))
                    drawCircle(b.color, 5.dp.toPx(), q)
                }
                drawCircle(Mx.Text, 4.dp.toPx(), c)
            }
        }

        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("LAN", Mx.Phosphor); Pill("router", Mx.Info); Pill("new", Mx.Amber); Pill("risky", Mx.Bad); Pill("BLE", Mx.Violet); Pill("Wi-Fi", Mx.Info)
        }

        if (sel != null) {
            Spacer(Modifier.height(12.dp))
            ProCard(border = sel.color.copy(alpha = 0.6f)) {
                Text(sel.title, color = Mx.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(sel.sub, color = Mx.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
                if (sel.ports.isNotEmpty()) Text("open ports: ${sel.ports}", color = Mx.Dim, fontSize = 12.sp)
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (sel.kind == "BLE") ProButton("Track", {
                        BleTracker.start(ctx, sel.id, sel.title, null, null)
                        onNavigate("map")
                    }, help = "adb.trackbt")
                    if (sel.kind == "LAN") ProButton("Copy IP", {
                        ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("ip", sel.id))
                    })
                }
            }
        }

        Text("DEVICES", color = Mx.Dim, fontSize = 11.sp, letterSpacing = 1.2.sp, modifier = Modifier.padding(top = 18.dp, bottom = 4.dp))
        if (blips.isEmpty()) Text("Nothing heard yet. Tap Scan LAN, and turn on Wireless on the Home tab.", color = Mx.Dim, fontSize = 13.sp)
        for (b in blips.sortedWith(compareByDescending<Blip> { it.risk }.thenBy { it.r }).take(40)) {
            Row(
                Modifier.fillMaxWidth().helpClick("radar.blip") { selected = b.key }.padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(9.dp).clip(RoundedCornerShape(50)).background(b.color))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(b.title, color = Mx.Text, fontSize = 13.sp, maxLines = 1)
                    Text(b.sub.lines().first(), color = Mx.Dim, fontSize = 11.sp, maxLines = 1)
                }
                Pill(b.kind, b.color)
            }
        }
    }
}
