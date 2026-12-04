package com.bzrkr.raspisanie.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.graphics.Color

/** Палитра из SVG-макета. */
object Pal {
    val Navy = Color(0xFF2D4A7C)
    val NavyDark = Color(0xFF1F3A66)
    val HeaderPill = Color(0xFF3A5A8F)
    val Bg = Color(0xFFEEF1F6)
    val Ink = Color(0xFF1B2A4A)
    val Ink2 = Color(0xFF4A5A75)
    val Muted = Color(0xFF8A97AD)
    val Muted2 = Color(0xFF9AA7BD)
    val ChipBg = Color(0xFFEEF2FA)
    val SlotPillBg = Color(0xFFDBE4F2)
    val SlotPillFg = Color(0xFF3A4D6B)
    val FieldBg = Color(0xFFF6F8FC)
    val Green = Color(0xFF2F8F5B)
    val Red = Color(0xFFE0533C)
    val NoteRed = Color(0xFFC8442C)
    val Now = Color(0xFF00C2D6)
    val Blue = Color(0xFF3B7CE8)
}

@Composable
fun RaspisanieTheme(content: @Composable () -> Unit) {
    // Крупный системный шрифт (Honor, Xiaomi и т.п.) ломает компактные элементы — ограничиваем масштаб.
    val d = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(d.density, fontScale = d.fontScale.coerceAtMost(1.1f))
    ) {
        ThemedContent(content)
    }
}

@Composable
private fun ThemedContent(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Pal.Navy,
            onPrimary = Color.White,
            background = Pal.Bg,
            surface = Color.White,
            onSurface = Pal.Ink,
            secondaryContainer = Pal.ChipBg,
        ),
        content = content,
    )
}
