package com.example.secmon.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

/** Terminal look: near-black background, phosphor-green text, monospace everywhere. */
object Mx {
    val Bg = Color(0xFF020B05)
    val Panel = Color(0xFF07140C)
    val Line = Color(0xFF14532D)
    val Phosphor = Color(0xFF00FF66)
    val Dim = Color(0xFF3FA66B)
    val Amber = Color(0xFFFFB000)
}

private val Mono = FontFamily.Monospace

private val MatrixColors = darkColorScheme(
    primary = Mx.Phosphor,
    onPrimary = Color.Black,
    secondary = Mx.Dim,
    background = Mx.Bg,
    onBackground = Mx.Phosphor,
    surface = Mx.Panel,
    onSurface = Mx.Phosphor,
    surfaceVariant = Mx.Panel,
    onSurfaceVariant = Mx.Dim,
    outline = Mx.Line,
    outlineVariant = Mx.Line,
    error = Mx.Amber
)

private fun monoTypography(): Typography {
    val t = Typography()
    return t.copy(
        titleLarge = t.titleLarge.copy(fontFamily = Mono),
        titleMedium = t.titleMedium.copy(fontFamily = Mono),
        bodyLarge = t.bodyLarge.copy(fontFamily = Mono),
        bodyMedium = t.bodyMedium.copy(fontFamily = Mono),
        bodySmall = t.bodySmall.copy(fontFamily = Mono),
        labelLarge = t.labelLarge.copy(fontFamily = Mono),
        labelMedium = t.labelMedium.copy(fontFamily = Mono),
        labelSmall = t.labelSmall.copy(fontFamily = Mono)
    )
}

@Composable
fun MatrixTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = MatrixColors, typography = monoTypography(), content = content)
}
