package com.davnozdu.openvision.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** OpenVision's look: near-black with a green tint and one emerald light. Dark always, like the original. */
object Palette {
    val Bright = Color(0xFF73F594)
    val Accent = Color(0xFF29D978)
    val Deep = Color(0xFF0A8C4D)
    val Heading = Color(0xFF9EFAA8)
    val Back = Color(0xFF050806)
    val Card = Color(0xFF101612)
    val Line = Color(0xFF1F2822)
    val Muted = Color(0xFF93A099)
    val Warn = Color(0xFFFFB454)
    val Record = Color(0xFFFF5A52)
}

private val scheme = darkColorScheme(
    primary = Palette.Accent, onPrimary = Color(0xFF00210F), primaryContainer = Color(0xFF0C3A22), onPrimaryContainer = Palette.Heading,
    secondaryContainer = Color(0xFF0F2C1C), onSecondaryContainer = Palette.Bright, background = Palette.Back, onBackground = Color.White,
    surface = Palette.Back, onSurface = Color.White, surfaceVariant = Palette.Card, onSurfaceVariant = Palette.Muted,
    surfaceContainer = Palette.Card, surfaceContainerHigh = Color(0xFF151D18), surfaceContainerHighest = Color(0xFF1B241E),
    outline = Color(0xFF3A463F), outlineVariant = Palette.Line, error = Palette.Record,
)

@Composable fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(scheme, content = content)
