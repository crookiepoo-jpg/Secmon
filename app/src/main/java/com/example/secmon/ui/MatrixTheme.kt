package com.example.secmon.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Pro dark look: graphite surfaces, one mint accent, status colours for good / warning / bad, sans-serif text.
 * The old names are kept (Phosphor is now the accent, Dim the secondary grey) so every screen picks up the new look.
 */
object Mx {
    val Bg = Color(0xFF0A0E13)
    val Panel = Color(0xFF111821)
    val Surface2 = Color(0xFF18212C)
    val Line = Color(0xFF243140)
    val Phosphor = Color(0xFF35E0A1)
    val Dim = Color(0xFF8A97A6)
    val Amber = Color(0xFFFFB454)
    val Text = Color(0xFFE8EEF4)
    val Bad = Color(0xFFFF5C5C)
    val Info = Color(0xFF4DA3FF)
    val Violet = Color(0xFFA78BFA)

    /** Falling-digit background of the old terminal look. Off by default. */
    var rain = false
}

private val ProColors = darkColorScheme(
    primary = Mx.Phosphor,
    onPrimary = Color.Black,
    secondary = Mx.Info,
    background = Mx.Bg,
    onBackground = Mx.Text,
    surface = Mx.Panel,
    onSurface = Mx.Text,
    surfaceVariant = Mx.Surface2,
    onSurfaceVariant = Mx.Dim,
    outline = Mx.Line,
    outlineVariant = Mx.Line,
    error = Mx.Bad
)

@Composable
fun MatrixTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ProColors, typography = Typography(), content = content)
}
