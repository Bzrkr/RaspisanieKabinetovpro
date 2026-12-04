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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bzrkr.raspisanie.data.Engine
import com.bzrkr.raspisanie.data.ShiftState
import com.bzrkr.raspisanie.data.Staff
import com.bzrkr.raspisanie.data.StaffMember
import com.bzrkr.raspisanie.data.StaffSlot
import com.bzrkr.raspisanie.data.StaffViewModel
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val fmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")

private sealed interface Row2 {
    data class Header(val text: String, val color: Color, val bg: Color) : Row2
    data class Person(val m: StaffMember, val slots: List<StaffSlot>, val ended: Boolean) : Row2
}

/** Вкладка «Графики»: графики работы сотрудников (данные из репозитория Bzrkr/wraspisanie). */
@Composable
fun ChartsScreen(
    date: LocalDate,
    now: LocalDateTime,
    onShiftDay: (Long) -> Unit,
    onPickDate: () -> Unit,
    staffVm: StaffViewModel = viewModel(),
) {
    val st by staffVm.state.collectAsStateWithLifecycle()
    var week by remember { mutableStateOf(false) }

    val weekNo = Engine.weekNumber(date)
    val nowMin = now.hour * 60 + now.minute
    val todayDate = now.toLocalDate()
    val rows = remember(st.members, date, todayDate, if (date == todayDate) nowMin else -1) {
        val today = date == todayDate
        if (!today) {
            buildList {
                add(Row2.Header("Смена", Pal.Ink2, Pal.ChipBg))
                st.members.forEach { add(Row2.Person(it, Staff.slotsOf(it, date), false)) }
            }
        } else {
            val on = ArrayList<Row2.Person>()
            val soon = ArrayList<Row2.Person>()
            val done = ArrayList<Row2.Person>()
            st.members.forEach { m ->
                val s = Staff.slotsOf(m, date)
                when (Staff.state(s, nowMin)) {
                    ShiftState.ON_SHIFT -> on.add(Row2.Person(m, s, false))
                    ShiftState.UPCOMING -> soon.add(Row2.Person(m, s, false))
                    ShiftState.OTHER -> done.add(Row2.Person(m, s, true))
                }
            }
            buildList {
                if (on.isNotEmpty()) { add(Row2.Header("На смене", Color(0xFF2E7D32), Color(0xFFE8F5E9))); addAll(on) }
                if (soon.isNotEmpty()) { add(Row2.Header("Скоро смена", Pal.Ink2, Pal.ChipBg)); addAll(soon) }
                if (done.isNotEmpty()) { add(Row2.Header("Смена закончена / выходной", Pal.Muted, Pal.ChipBg)); addAll(done) }
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Pal.Bg)) {
        ScreenHeader(
            title = "Графики работы",
            trailing = {
                Box(
                    Modifier
                        .heightIn(min = 38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Pal.Blue)
                        .clickable { week = true }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "Неделя",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            },
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            NavButton(left = true) { onShiftDay(-1) }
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
                        fmt.format(date),
                        color = Pal.Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, softWrap = false,
                    )
                    Text(
                        "${Engine.dayName(date)} · $weekNo-я неделя",
                        color = Pal.Muted, fontSize = 12.sp,
                        maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                    )
                }
                CalendarIcon(Pal.Navy)
            }
            NavButton(left = false) { onShiftDay(1) }
        }
        if (st.members.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                if (st.loading) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(color = Pal.Navy)
                        Text("Загрузка графиков…", color = Pal.Muted, fontSize = 16.sp)
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "Графики работы ещё не загружены",
                            color = Pal.Muted, fontSize = 16.sp, textAlign = TextAlign.Center,
                        )
                        Button(
                            onClick = { staffVm.refresh() },
                            colors = ButtonDefaults.buttonColors(containerColor = Pal.Navy),
                        ) { Text("Загрузить графики") }
                    }
                }
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(rows.size, key = { i ->
                    when (val r = rows[i]) { is Row2.Header -> "h:$i:${r.text}"; is Row2.Person -> "p:$i:${r.m.title}" }
                }) { i ->
                    when (val r = rows[i]) {
                        is Row2.Header -> Text(
                            r.text.uppercase(), color = r.color, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(r.bg)
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                        is Row2.Person -> PersonCard(r)
                    }
                }
            }
        }
    }

    if (week) WeekDialog(st.members, weekNo, onClose = { week = false })
}

@Composable
private fun PersonCard(r: Row2.Person) {
    val m = r.m
    Surface(
        shape = RoundedCornerShape(14.dp), color = Color.White, shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(m.title, color = if (r.ended) Pal.Muted else Pal.Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            m.location?.let { Text("Рабочее место: $it", color = Pal.Ink2, fontSize = 13.sp) }
            if (m.responsibility.isNotEmpty()) {
                Text("Отвечает за: ${m.responsibility.joinToString(", ")}", color = Pal.Ink2, fontSize = 13.sp)
            }
            if (r.slots.isEmpty()) {
                Text("Выходной", color = Pal.Muted2, fontSize = 14.sp)
            } else {
                r.slots.forEach { SlotLine(it, r.ended) }
            }
        }
    }
}

@Composable
private fun SlotLine(s: StaffSlot, dim: Boolean) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(Color(0xFFF1F5FD)).padding(10.dp, 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(4.dp, 16.dp).background(if (dim) Pal.Muted2 else Pal.Blue))
        Spacer(Modifier.width(8.dp))
        Text("${s.start} — ${s.end}", color = if (dim) Pal.Muted else Pal.Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun WeekDialog(members: List<StaffMember>, weekNo: Int, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = RoundedCornerShape(16.dp), color = Pal.Bg, modifier = Modifier.padding(12.dp).fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("$weekNo-я учебная неделя", Modifier.weight(1f), color = Pal.Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onClose) { Text("Закрыть") }
                }
                LazyColumn(Modifier.heightIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    itemsIndexed(members, key = { i, m -> "$i:${m.title}" }) { _, m ->
                        Surface(shape = RoundedCornerShape(12.dp), color = Color.White, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(m.title, color = Pal.Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                m.location?.let { Text("Рабочее место: $it", color = Pal.Muted, fontSize = 12.sp) }
                                Staff.weekDays.forEach { d ->
                                    val sl = Staff.slotsOf(m, weekNo, d)
                                    Row(verticalAlignment = Alignment.Top) {
                                        Text(d.take(2), Modifier.width(30.dp), color = Pal.Navy, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                        Text(
                                            if (sl.isEmpty()) "—" else sl.joinToString("  ·  ") { "${it.start}–${it.end}" },
                                            color = if (sl.isEmpty()) Pal.Muted2 else Pal.Ink, fontSize = 14.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}