package com.bzrkr.raspisanie.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bzrkr.raspisanie.data.AnnSource
import com.bzrkr.raspisanie.data.LessonItem
import com.bzrkr.raspisanie.data.Slot

/** Состояние замка кабинета в данной паре (🔐 открыть / 🔓 открыто / 🔑 закрыть). */
enum class LockState { NONE, CLOSED, OPEN, KEY, CLOSED_KEY }

fun lockState(perSlot: List<List<LessonItem>>, slot: Int): LockState {
    if (perSlot.getOrNull(slot).isNullOrEmpty()) return LockState.NONE
    val busy = perSlot.indices.filter { perSlot[it].isNotEmpty() }
    val first = busy.first()
    val last = busy.last()
    return when {
        slot == first && slot == last -> LockState.CLOSED_KEY
        slot == first -> LockState.CLOSED
        slot < last -> LockState.OPEN
        else -> LockState.KEY
    }
}

class TypeStyle(val bar: Color, val bg: Color, val fg: Color, val label: String)

private fun style(bar: Long, bg: Long, fg: Long, label: String) =
    TypeStyle(Color(bar), Color(bg), Color(fg), label)

/** Цвета типов занятий (по CSS веб-версии, оформление чипов — по SVG). */
fun typeStyle(item: LessonItem): TypeStyle {
    if (item.isAnnouncement) {
        return if (item.annSource == AnnSource.MANUAL) {
            style(0xFFFF9800, 0xFFFFF3E0, 0xFFB25E00, "ОБЪЯВ.")
        } else {
            style(0xFF2196F3, 0xFFE3F2FD, 0xFF1565C0, "ОБЪЯВ.")
        }
    }
    val label = item.type.orEmpty()
    return when (item.type) {
        "ЛК", "УЛк" -> style(0xFF2F8F5B, 0xFFE7F5EE, 0xFF1F7A4A, label)
        "ПЗ", "УПз" -> style(0xFF7A5AF0, 0xFFEFEAFD, 0xFF5A3FD0, label)
        "ЛР", "УЛР" -> style(0xFFE0A63C, 0xFFFBF1DE, 0xFF9A6A10, label)
        "Экзамен", "Канд. экзамен" -> style(0xFFE0533C, 0xFFFDECE8, 0xFFC8442C, label)
        "Консультация" -> style(0xFF2BB8D4, 0xFFE0F6FA, 0xFF117A93, label)
        "Организация" -> style(0xFFC213AB, 0xFFFBE8F8, 0xFF9A0E87, label)
        "Зачет" -> style(0xFFE8C100, 0xFFFFF8D6, 0xFF8A6D00, label)
        else -> style(0xFF8A97AD, 0xFFEEF2FA, 0xFF4A5A75, label)
    }
}

// ------------------------------------------------------------------ иконки (рисуются как в SVG: контурные)

@Composable
fun LockIcon(open: Boolean, modifier: Modifier = Modifier, color: Color = Pal.Muted) {
    Canvas(modifier.size(width = 18.dp, height = 23.dp)) {
        val s = size.width / 22f
        val stroke = Stroke(width = 2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(
            color = color,
            topLeft = Offset(2f * s, 12f * s),
            size = Size(18f * s, 14f * s),
            cornerRadius = CornerRadius(3.5f * s),
            style = stroke,
        )
        val shackle = Path().apply {
            if (!open) {
                moveTo(6f * s, 12f * s)
                lineTo(6f * s, 8f * s)
                arcTo(Rect(Offset(6f * s, 3f * s), Size(10f * s, 10f * s)), 180f, 180f, false)
                lineTo(16f * s, 12f * s)
            } else {
                moveTo(6f * s, 12f * s)
                lineTo(6f * s, 6f * s)
                arcTo(Rect(Offset(6f * s, 1f * s), Size(10f * s, 10f * s)), 180f, 180f, false)
                lineTo(16f * s, 8f * s)
            }
        }
        drawPath(shackle, color, style = stroke)
    }
}

@Composable
fun KeyGlyph() {
    Text("🔑", fontSize = 15.sp)
}

/** Эмодзи, как в веб-версии: 🔐🔑 одна пара за день, 🔐 первая, 🔓 середина, 🔑 последняя. */
@Composable
fun LockMark(state: LockState) {
    val emoji = when (state) {
        LockState.NONE -> return
        LockState.CLOSED_KEY -> "🔐🔑"
        LockState.CLOSED -> "🔐"
        LockState.OPEN -> "🔓"
        LockState.KEY -> "🔑"
    }
    Text(emoji, fontSize = 18.sp)
}

@Composable
fun ChevronIcon(left: Boolean, color: Color = Pal.Navy) {
    Canvas(Modifier.size(width = 10.dp, height = 18.dp)) {
        val w = size.width
        val h = size.height
        val p = Path().apply {
            if (left) {
                moveTo(w, 0f); lineTo(0f, h / 2); lineTo(w, h)
            } else {
                moveTo(0f, 0f); lineTo(w, h / 2); lineTo(0f, h)
            }
        }
        drawPath(p, color, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun Dot(color: Color) {
    Box(Modifier.size(10.dp).clip(CircleShape).background(color))
}

// ------------------------------------------------------------------ карточки

@Composable
fun RoomChip(text: String) {
    Text(
        text,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Pal.ChipBg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        color = Pal.Ink2,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
    )
}

@Composable
fun TypeChip(style: TypeStyle) {
    if (style.label.isBlank()) return
    Text(
        style.label,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(style.bg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        color = style.fg,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
    )
}

@Composable
private fun ItemBody(item: LessonItem, slot: Slot, onTeacher: (String) -> Unit) {
    if (item.subject.isNotBlank()) {
        Text(
            item.subject,
            color = Pal.Ink,
            fontSize = if (item.isAnnouncement) 15.sp else 19.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
    // Время показываем, только если занятие не совпадает с границами пары (например, объявление)
    if (item.startTime != slot.start || item.endTime != slot.end) {
        Text(
            "${item.startTime.take(5)}–${item.endTime.take(5)}",
            color = Pal.Navy,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
    if (item.teacher.isNotBlank()) {
        val tid = item.teacherUrlId
        Text(
            item.teacher,
            color = if (tid != null) Pal.Navy else Pal.Ink2,
            fontSize = 15.sp,
            fontWeight = if (tid != null) FontWeight.Medium else FontWeight.Normal,
            modifier = Modifier
                .padding(top = 2.dp)
                .then(if (tid != null) Modifier.clickable { onTeacher(tid) } else Modifier),
        )
    }
    if (item.groups.isNotEmpty()) {
        Text(item.groups.joinToString(" · "), color = Pal.Muted, fontSize = 14.sp)
    }
    // В ФИО из API уже может быть должность в скобках — тогда отдельной строкой её не дублируем.
    if (!item.rank.isNullOrBlank() && item.teacher.isNotBlank() && !item.teacher.contains("(")) {
        Text(item.rank, color = Pal.Muted2, fontSize = 14.sp)
    }
    if (!item.note.isNullOrBlank()) {
        Text(
            item.note,
            color = Pal.NoteRed,
            fontSize = 13.sp,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** Карточка кабинета в паре: «Свободно» либо список занятий. */
@Composable
fun RoomCard(
    room: String,
    items: List<LessonItem>,
    slot: Slot,
    lock: LockState,
    modifier: Modifier = Modifier,
    onClick: (LessonItem) -> Unit,
    onTeacher: (String) -> Unit = {},
) {
    Surface(
        modifier = modifier.heightIn(min = 118.dp),
        shape = RoundedCornerShape(16.dp),
        color = Color.White,
        shadowElevation = 3.dp,
    ) {
        if (items.isEmpty()) {
            Column(Modifier.padding(12.dp).fillMaxHeight()) {
                RoomChip(room)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        "Свободно",
                        color = Pal.Muted2,
                        fontSize = 18.sp,
                        fontStyle = FontStyle.Italic,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            Row(Modifier.fillMaxHeight().clickable { onClick(items.first()) }) {
                Box(Modifier.width(4.dp).fillMaxHeight().background(typeStyle(items.first()).bar))
                Column(Modifier.weight(1f).padding(12.dp)) {
                    items.forEachIndexed { idx, item ->
                        if (idx > 0) {
                            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Pal.ChipBg)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (idx == 0) {
                                RoomChip(room)
                                Spacer(Modifier.width(6.dp))
                            }
                            TypeChip(typeStyle(item))
                            if (idx == 0) {
                                Spacer(Modifier.weight(1f))
                                LockMark(lock)
                            }
                        }
                        ItemBody(item, slot, onTeacher)
                    }
                }
            }
        }
    }
}

@Composable
fun SlotPill(slot: Slot, current: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Pal.SlotPillBg)
            .then(if (current) Modifier.border(2.dp, Pal.Now, RoundedCornerShape(12.dp)) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (current) Dot(Pal.Now)
            Text(slot.label, color = Pal.SlotPillFg, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
