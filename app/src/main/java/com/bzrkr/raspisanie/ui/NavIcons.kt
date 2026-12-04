package com.bzrkr.raspisanie.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Контурные иконки нижней панели и шапки (рисуются кодом, без внешних библиотек иконок). */

@Composable
fun ClockIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(26.dp)) {
        val s = size.width / 24f
        val st = Stroke(width = 2f * s, cap = StrokeCap.Round)
        drawCircle(color, radius = 10f * s, center = Offset(12f * s, 12f * s), style = st)
        drawLine(color, Offset(12f * s, 6f * s), Offset(12f * s, 12f * s), strokeWidth = 2f * s, cap = StrokeCap.Round)
        drawLine(color, Offset(12f * s, 12f * s), Offset(16f * s, 14.5f * s), strokeWidth = 2f * s, cap = StrokeCap.Round)
    }
}

@Composable
fun BarsIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(26.dp)) {
        val s = size.width / 24f
        val w = 4.5f * s
        listOf(3f to 12f, 9.75f to 5f, 16.5f to 9f).forEach { (x, top) ->
            drawRoundRect(
                color,
                topLeft = Offset(x * s, top * s),
                size = Size(w, (21f - top) * s),
                cornerRadius = CornerRadius(1.5f * s),
            )
        }
    }
}

@Composable
fun CalendarIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(24.dp)) {
        val s = size.width / 24f
        val st = Stroke(width = 2f * s, cap = StrokeCap.Round)
        drawRoundRect(
            color,
            topLeft = Offset(3f * s, 5f * s),
            size = Size(18f * s, 16f * s),
            cornerRadius = CornerRadius(3f * s),
            style = st,
        )
        drawLine(color, Offset(3f * s, 10f * s), Offset(21f * s, 10f * s), strokeWidth = 2f * s)
        drawLine(color, Offset(8f * s, 3f * s), Offset(8f * s, 7f * s), strokeWidth = 2f * s, cap = StrokeCap.Round)
        drawLine(color, Offset(16f * s, 3f * s), Offset(16f * s, 7f * s), strokeWidth = 2f * s, cap = StrokeCap.Round)
    }
}
