package com.example.secmon.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas

/** Faint falling hex digits behind the UI. Kept dim so text on top stays readable. */
@Composable
fun MatrixRain(modifier: Modifier = Modifier) {
    if (!Mx.rain) return
    val glyphs = remember { "0123456789ABCDEF" }
    val paint = remember {
        android.graphics.Paint().apply {
            isAntiAlias = true
            typeface = android.graphics.Typeface.MONOSPACE
            color = android.graphics.Color.rgb(0, 255, 102)
        }
    }
    val transition = rememberInfiniteTransition(label = "rain")
    val time by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(12000, easing = LinearEasing), RepeatMode.Restart),
        label = "t"
    )
    // Redraw at ~12 fps instead of every frame: invalidates only when the step changes.
    val step by remember { androidx.compose.runtime.derivedStateOf { (time * 144f).toInt() } }
    val cols = 16
    val trail = 10

    Canvas(modifier) {
        val time = step / 144f
        val cellW = size.width / cols
        val cellH = cellW * 1.4f
        paint.textSize = cellW * 0.9f
        val rows = (size.height / cellH).toInt() + 1
        val canvas = drawContext.canvas.nativeCanvas
        for (col in 0 until cols) {
            val speed = 1 + col % 3
            val phase = (col * 0.37f) % 1f
            val head = (((time * speed + phase) % 1f) * (rows + trail)).toInt()
            for (j in 0 until trail) {
                val row = head - j
                if (row < 0 || row >= rows) continue
                paint.alpha = ((1f - j / trail.toFloat()) * 60f).toInt()
                val ch = glyphs[(col * 31 + row * 17 + (time * 60f).toInt()) % glyphs.length]
                canvas.drawText(ch.toString(), col * cellW, (row + 1) * cellH, paint)
            }
        }
    }
}
