package com.example.secmon.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Shared building blocks of the pro look: cards, pills, buttons, icons, score ring, bottom bar, sheet. */

@Composable
fun ProCard(modifier: Modifier = Modifier, border: Color = Mx.Line, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.clip(shape).background(Mx.Panel).border(1.dp, border, shape).padding(14.dp), content = content)
}

@Composable
fun Pill(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

@Composable
fun SectionTitle(text: String) {
    Text(text.uppercase(), color = Mx.Dim, fontSize = 11.sp, letterSpacing = 1.2.sp, modifier = Modifier.padding(top = 18.dp, bottom = 6.dp))
}

/** Rounded button with a tinted fill and a small haptic tick. */
@Composable
fun ProButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Mx.Phosphor, help: String? = null) {
    val hap = LocalHapticFeedback.current
    val go = {
        hap.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onClick()
    }
    val base = modifier.clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.14f)).semantics { role = Role.Button }
    Text(
        text, color = color, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1,
        modifier = (if (help != null) base.helpClick(help, go) else base.clickable { go() }).padding(horizontal = 14.dp, vertical = 9.dp)
    )
}

@Composable
fun ScoreRing(score: Int, color: Color, modifier: Modifier = Modifier.size(150.dp)) {
    val a by animateFloatAsState(score / 100f, tween(900), label = "score")
    Box(modifier.semantics { contentDescription = "Security score $score of 100" }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.minDimension * 0.10f
            val d = size.minDimension - w
            val tl = Offset(w / 2f, w / 2f)
            drawArc(color = Mx.Surface2, startAngle = 135f, sweepAngle = 270f, useCenter = false, topLeft = tl, size = Size(d, d), style = Stroke(w, cap = StrokeCap.Round))
            drawArc(color = color, startAngle = 135f, sweepAngle = 270f * a, useCenter = false, topLeft = tl, size = Size(d, d), style = Stroke(w, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$score", color = Mx.Text, fontSize = 38.sp, fontWeight = FontWeight.Bold)
            Text("of 100", color = Mx.Dim, fontSize = 11.sp)
        }
    }
}

/** Small line icons drawn with paths, so no icon library is needed. */
@Composable
fun ProIcon(kind: String, tint: Color, size: Dp = 24.dp) {
    Canvas(Modifier.size(size).clearAndSetSemantics { }) {
        val s = this.size.minDimension
        val sw = s * 0.09f
        val st = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun o(x: Float, y: Float) = Offset(x * s, y * s)
        when (kind) {
            "dash" -> for (r in 0..1) for (c in 0..1) {
                drawRoundRect(tint, o(0.12f + c * 0.45f, 0.12f + r * 0.45f), Size(s * 0.31f, s * 0.31f), CornerRadius(s * 0.07f), style = st)
            }
            "radar" -> {
                drawCircle(tint, s * 0.4f, o(0.5f, 0.5f), style = st)
                drawCircle(tint, s * 0.18f, o(0.5f, 0.5f), style = st)
                drawLine(tint, o(0.5f, 0.5f), o(0.82f, 0.2f), sw, StrokeCap.Round)
            }
            "map" -> {
                drawCircle(tint, s * 0.2f, o(0.5f, 0.38f), style = st)
                val p = Path().apply {
                    moveTo(0.33f * s, 0.52f * s); lineTo(0.5f * s, 0.88f * s); lineTo(0.67f * s, 0.52f * s)
                }
                drawPath(p, tint, style = st)
            }
            "timeline" -> {
                drawLine(tint, o(0.3f, 0.12f), o(0.3f, 0.88f), sw, StrokeCap.Round)
                for (y in listOf(0.22f, 0.5f, 0.78f)) {
                    drawCircle(tint, s * 0.07f, o(0.3f, y))
                    drawLine(tint, o(0.5f, y), o(0.86f, y), sw, StrokeCap.Round)
                }
            }
            "home", "console", "term" -> {
                val p = Path().apply {
                    moveTo(0.16f * s, 0.3f * s); lineTo(0.42f * s, 0.5f * s); lineTo(0.16f * s, 0.7f * s)
                }
                drawPath(p, tint, style = st)
                drawLine(tint, o(0.5f, 0.74f), o(0.84f, 0.74f), sw, StrokeCap.Round)
            }
            "shield" -> {
                val p = Path().apply {
                    moveTo(0.5f * s, 0.1f * s); lineTo(0.84f * s, 0.24f * s); lineTo(0.84f * s, 0.5f * s)
                    lineTo(0.5f * s, 0.9f * s); lineTo(0.16f * s, 0.5f * s); lineTo(0.16f * s, 0.24f * s); close()
                }
                drawPath(p, tint, style = st)
            }
            "net" -> {
                for (r in listOf(0.18f, 0.34f, 0.5f)) {
                    drawArc(tint, 225f, 90f, false, o(0.5f - r, 0.78f - r), Size(2f * r * s, 2f * r * s), style = st)
                }
                drawCircle(tint, s * 0.05f, o(0.5f, 0.78f))
            }
            "check" -> {
                val p = Path().apply {
                    moveTo(0.2f * s, 0.55f * s); lineTo(0.42f * s, 0.76f * s); lineTo(0.82f * s, 0.28f * s)
                }
                drawPath(p, tint, style = st)
            }
            "packet" -> {
                drawRoundRect(tint, o(0.14f, 0.26f), Size(s * 0.72f, s * 0.48f), CornerRadius(s * 0.08f), style = st)
                drawLine(tint, o(0.14f, 0.5f), o(0.86f, 0.5f), sw, StrokeCap.Round)
            }
            "doc" -> {
                drawRoundRect(tint, o(0.22f, 0.12f), Size(s * 0.56f, s * 0.76f), CornerRadius(s * 0.08f), style = st)
                drawLine(tint, o(0.34f, 0.38f), o(0.66f, 0.38f), sw, StrokeCap.Round)
                drawLine(tint, o(0.34f, 0.58f), o(0.66f, 0.58f), sw, StrokeCap.Round)
            }
            "layers" -> {
                // stacked diamonds, the map-apps layers glyph
                for (dy in listOf(0f, 0.22f)) {
                    val p = Path().apply {
                        moveTo(0.5f * s, (0.14f + dy) * s); lineTo(0.88f * s, (0.34f + dy) * s)
                        lineTo(0.5f * s, (0.54f + dy) * s); lineTo(0.12f * s, (0.34f + dy) * s); close()
                    }
                    drawPath(p, tint, style = st)
                }
            }
            "compass" -> {
                drawCircle(tint, s * 0.42f, o(0.5f, 0.5f), style = st)
                val p = Path().apply {
                    moveTo(0.5f * s, 0.2f * s); lineTo(0.62f * s, 0.5f * s); lineTo(0.5f * s, 0.8f * s); lineTo(0.38f * s, 0.5f * s); close()
                }
                drawPath(p, tint)
            }
            "target" -> {
                drawCircle(tint, s * 0.34f, o(0.5f, 0.5f), style = st)
                drawCircle(tint, s * 0.09f, o(0.5f, 0.5f))
                for ((x1, y1, x2, y2) in listOf(
                    listOf(0.5f, 0.04f, 0.5f, 0.2f), listOf(0.5f, 0.8f, 0.5f, 0.96f),
                    listOf(0.04f, 0.5f, 0.2f, 0.5f), listOf(0.8f, 0.5f, 0.96f, 0.5f)
                )) drawLine(tint, o(x1, y1), o(x2, y2), sw, StrokeCap.Round)
            }
            "list" -> for (y in listOf(0.26f, 0.5f, 0.74f)) {
                drawCircle(tint, s * 0.05f, o(0.2f, y))
                drawLine(tint, o(0.36f, y), o(0.86f, y), sw, StrokeCap.Round)
            }
            "plus" -> {
                drawLine(tint, o(0.5f, 0.22f), o(0.5f, 0.78f), sw, StrokeCap.Round)
                drawLine(tint, o(0.22f, 0.5f), o(0.78f, 0.5f), sw, StrokeCap.Round)
            }
            "minus" -> drawLine(tint, o(0.22f, 0.5f), o(0.78f, 0.5f), sw, StrokeCap.Round)
            else -> drawCircle(tint, s * 0.35f, o(0.5f, 0.5f), style = st)
        }
    }
}

/** Bottom navigation. Hidden by the caller only on full-screen pages (map/sniffer/log). */
@Composable
fun BottomBar(current: String, onSelect: (String) -> Unit) {
    val tabs = listOf("dash" to "Home", "radar" to "Radar", "map" to "Map", "timeline" to "Timeline", "home" to "Console")
    val hap = LocalHapticFeedback.current
    Column(Modifier.fillMaxWidth().background(Mx.Panel).navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Mx.Phosphor.copy(alpha = 0.35f)))
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
            for ((id, label) in tabs) {
                val sel = current == id
                val tint = if (sel) Mx.Phosphor else Mx.Dim
                Column(
                    Modifier.weight(1f).semantics { role = Role.Tab; selected = sel; contentDescription = "$label tab" }.helpClick("nav.$id") {
                        hap.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect(id)
                    }.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(if (sel) Mx.Phosphor.copy(alpha = 0.16f) else Color.Transparent)
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    ) { ProIcon(if (id == "dash") "dash" else id, tint) }
                    Text(label, color = tint, fontSize = 11.sp, fontWeight = if (sel) FontWeight.Medium else FontWeight.Normal)
                }
            }
        }
    }
}

/** Bottom sheet with a dimmed backdrop. Back and a tap outside close it. */
@Composable
fun Sheet(open: Boolean, onClose: () -> Unit, content: @Composable () -> Unit) {
    if (!open) return
    BackHandler(onBack = onClose)
    val none = remember { MutableInteractionSource() }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable(interactionSource = none, indication = null) { onClose() }) {
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)).background(Mx.Bg)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                .navigationBarsPadding()
        ) { content() }
    }
}

/**
 * Circular floating action button in the modern map-app style: soft shadow, 52 dp target,
 * mint icon on a graphite disc. Long-press opens help when a topic is given.
 */
@Composable
fun MapFab(icon: String, desc: String, active: Boolean = false, help: String? = null, onClick: () -> Unit) {
    val hap = LocalHapticFeedback.current
    val go = {
        hap.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onClick()
    }
    val shape = androidx.compose.foundation.shape.CircleShape
    Box(
        Modifier.size(52.dp).shadow(8.dp, shape)
            .clip(shape).background(if (active) Mx.Phosphor.copy(alpha = 0.22f) else Mx.Panel.copy(alpha = 0.94f))
            .border(1.dp, if (active) Mx.Phosphor else Mx.Line, shape)
            .semantics { role = Role.Button; contentDescription = desc; selected = active }
            .then(if (help != null) Modifier.helpClick(help, go) else Modifier.clickable { go() }),
        contentAlignment = Alignment.Center
    ) { ProIcon(icon, if (active) Mx.Phosphor else Mx.Text, 24.dp) }
}
