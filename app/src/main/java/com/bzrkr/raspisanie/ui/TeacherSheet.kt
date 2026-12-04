package com.bzrkr.raspisanie.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.bzrkr.raspisanie.data.Engine
import com.bzrkr.raspisanie.data.LessonItem
import com.bzrkr.raspisanie.data.TeacherInfo
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val sheetDateFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")

private fun labeled(label: String, value: String?): AnnotatedString = buildAnnotatedString {
    append("$label: ")
    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Pal.Ink)) { append(value ?: "—") }
}

@Composable
internal fun TeacherHeader(info: TeacherInfo) {
    val t = info.teacher
    Surface(shape = RoundedCornerShape(16.dp), color = Color.White, shadowElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    Modifier.size(72.dp).clip(CircleShape).background(Pal.ChipBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        (t.lastName ?: t.fio).take(1).uppercase(),
                        color = Pal.Navy, fontSize = 28.sp, fontWeight = FontWeight.Bold,
                    )
                    val safePhoto = t.photoLink?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) }
                    if (safePhoto != null) {
                        AsyncImage(
                            model = safePhoto,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                if (info.announcementsCount > 0) {
                    Box {
                        Text("📢", fontSize = 26.sp, modifier = Modifier.padding(top = 6.dp, end = 6.dp))
                        Text(
                            info.announcementsCount.toString(),
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .clip(CircleShape)
                                .background(Pal.Red)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                }
            }
            Text(t.fullName, color = Pal.Navy, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            val sub = listOfNotNull(t.rank, t.degree).filter { it.isNotBlank() }.joinToString(" · ")
            if (sub.isNotBlank()) Text(sub, color = Pal.Muted, fontSize = 14.sp)
            val m = info.meta
            if (m != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(labeled("Начало занятий", m.startDate), color = Pal.Ink2, fontSize = 14.sp)
                        Text(labeled("Конец занятий", m.endDate), color = Pal.Ink2, fontSize = 14.sp)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(labeled("Начало сессии", m.startExamsDate), color = Pal.Ink2, fontSize = 14.sp)
                        Text(labeled("Конец сессии", m.endExamsDate), color = Pal.Ink2, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TeacherLessonCard(item: LessonItem) {
    val style = typeStyle(item)
    Surface(shape = RoundedCornerShape(14.dp), color = Color.White, shadowElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(5.dp).fillMaxHeight().background(style.bar))
            Column(Modifier.weight(1f).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(item.subject.ifBlank { "Без названия" }) }
                            if (!item.type.isNullOrBlank() && !item.isAnnouncement) append(" (${item.type})")
                        },
                        color = Pal.Ink,
                        fontSize = 16.sp,
                        modifier = Modifier.weight(1f),
                    )
                    if (item.auditories.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Text(item.auditories.joinToString(", "), color = Pal.Ink, fontSize = 15.sp, textAlign = TextAlign.End)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("🕒", fontSize = 14.sp)
                    Text(
                        "${item.startTime.take(5)} – ${item.endTime.take(5)}",
                        color = Pal.Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    )
                }
                if (!item.dateLesson.isNullOrBlank()) {
                    Text("Дата: ${item.dateLesson}", color = Pal.Ink2, fontSize = 14.sp)
                } else if (item.weeks.isNotEmpty() || !item.startDate.isNullOrBlank()) {
                    Text(
                        buildAnnotatedString {
                            if (item.weeks.isNotEmpty()) {
                                append("Недели: ")
                                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Pal.Ink)) {
                                    append(item.weeks.joinToString(", "))
                                }
                            }
                            val s = item.startDate?.take(5)
                            val e = item.endDate?.take(5)
                            if (!s.isNullOrBlank() && !e.isNullOrBlank()) {
                                withStyle(SpanStyle(color = Pal.Muted)) {
                                    append(if (item.weeks.isNotEmpty()) " (с $s по $e)" else "(с $s по $e)")
                                }
                            }
                        },
                        color = Pal.Ink2,
                        fontSize = 14.sp,
                    )
                }
                if (item.groups.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        item.groups.forEach { g ->
                            Surface(shape = RoundedCornerShape(14.dp), color = Color.White, border = BorderStroke(1.dp, Pal.Navy)) {
                                Text(g, Modifier.padding(horizontal = 10.dp, vertical = 2.dp), color = Pal.Navy, fontSize = 14.sp)
                            }
                        }
                    }
                }
                if (!item.note.isNullOrBlank()) {
                    Text(item.note, color = Pal.NoteRed, fontSize = 13.sp)
                }
            }
        }
    }
}
