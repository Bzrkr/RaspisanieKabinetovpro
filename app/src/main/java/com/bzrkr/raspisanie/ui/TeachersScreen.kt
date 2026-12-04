package com.bzrkr.raspisanie.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bzrkr.raspisanie.MainViewModel
import com.bzrkr.raspisanie.UiState
import com.bzrkr.raspisanie.data.Engine
import java.time.format.DateTimeFormatter

private val teacherDateFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")

/**
 * Вкладка «Преподаватели»: сверху поиск; ниже — расписание последнего открытого преподавателя
 * (запоминается между запусками). При вводе в поиск показывается список совпадений.
 */
@Composable
fun TeachersScreen(vm: MainViewModel, st: UiState, onPickDate: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val all = remember(st.hasData, st.generatedAt) { vm.allTeachers() }
    val filtered = remember(all, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) all else all.filter { it.fullNameLower.contains(q) }
    }
    val selId = st.selectedTeacherId
    val info = remember(selId, st.teacherDataVersion, st.hasData) { selId?.let { vm.teacherInfo(it) } }
    val lessons = remember(selId, st.date, st.teacherDataVersion, st.showScheduleAnnouncements, st.hasData) {
        selId?.let { vm.teacherDay(it, st.date) } ?: emptyList()
    }
    val showList = query.isNotBlank() || info == null

    Column(Modifier.fillMaxSize().background(Pal.Bg)) {
        ScreenHeader("Преподаватели", "Всего: ${all.size}") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("Поиск по фамилии", color = Pal.Muted) },
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color.White,
                    unfocusedContainerColor = Color.White,
                    focusedBorderColor = Pal.Blue,
                    unfocusedBorderColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            )
        }

        if (showList) {
            if (filtered.isEmpty()) {
                Text(
                    if (all.isEmpty()) "Расписание не загружено" else "Ничего не найдено",
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    textAlign = TextAlign.Center,
                    color = Pal.Muted2,
                    fontSize = 16.sp,
                )
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(filtered, key = { it.urlId }) { t ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White,
                            shadowElevation = 1.dp,
                            modifier = Modifier.fillMaxWidth().clickable {
                                vm.selectTeacher(t.urlId)
                                query = ""
                                focus.clearFocus()
                            },
                        ) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier.size(40.dp).clip(CircleShape).background(Pal.ChipBg),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        (t.lastName ?: t.fio).take(1).uppercase(),
                                        color = Pal.Navy, fontWeight = FontWeight.Bold, fontSize = 18.sp,
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        t.fullName, color = Pal.Ink, fontWeight = FontWeight.SemiBold,
                                        fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                    val sub = listOfNotNull(t.rank, t.degree).filter { it.isNotBlank() }.joinToString(" · ")
                                    if (sub.isNotBlank()) {
                                        Text(sub, color = Pal.Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else if (info != null) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { TeacherHeader(info) }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NavButton(left = true) { vm.shiftDay(-1) }
                        Row(
                            Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White)
                                .clickable(onClick = onPickDate)
                                .padding(start = 14.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    teacherDateFmt.format(st.date),
                                    color = Pal.Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                                    maxLines = 1, softWrap = false,
                                )
                                Text(
                                    Engine.dayName(st.date).lowercase() + " · " + Engine.weekNumber(st.date) + "-я неделя",
                                    color = Pal.Muted, fontSize = 12.sp,
                                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            CalendarIcon(Pal.Navy)
                        }
                        NavButton(left = false) { vm.shiftDay(1) }
                    }
                }
                if (lessons.isEmpty()) {
                    item {
                        Text(
                            when {
                                info.isLoading -> "Загрузка расписания…"
                                info.hasSchedule -> "В этот день занятий нет"
                                else -> "Расписание преподавателя не найдено"
                            },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                            textAlign = TextAlign.Center,
                            color = Pal.Muted2,
                            fontStyle = FontStyle.Italic,
                            fontSize = 16.sp,
                        )
                    }
                } else {
                    items(lessons) { TeacherLessonCard(it) }
                }
            }
        }
    }
}
