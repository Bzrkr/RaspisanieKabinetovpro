package com.bzrkr.raspisanie.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bzrkr.raspisanie.data.Engine
import com.bzrkr.raspisanie.data.ShiftState
import com.bzrkr.raspisanie.data.Staff
import com.bzrkr.raspisanie.data.StaffMember
import com.bzrkr.raspisanie.data.StaffSlot
import com.bzrkr.raspisanie.data.StaffViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val fmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")

private sealed interface Row2 {
    data class Header(val text: String, val color: Color, val bg: Color) : Row2
    data class Person(val m: StaffMember, val slots: List<StaffSlot>, val ended: Boolean) : Row2
}

/** Вкладка «Графики»: графики работы сотрудников (данные из репозитория Bzrkr/wraspisanie). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChartsScreen() {
    val vm: StaffViewModel = viewModel()
    val st by vm.state.collectAsState()
    val snack = remember { SnackbarHostState() }
    var picker by remember { mutableStateOf(false) }
    var week by remember { mutableStateOf(false) }

    LaunchedEffect(st.message) {
        st.message?.let { snack.showSnackbar(it); vm.messageShown() }
    }

    val date = st.date
    val weekNo = Engine.weekNumber(date)
    val rows = remember(st.members, date) {
        val today = date == LocalDate.now()
        if (!today) {
            buildList {
                add(Row2.Header("Смена", Pal.Ink2, Pal.ChipBg))
                st.members.forEach { add(Row2.Person(it, Staff.slotsOf(it, date), false)) }
            }
        } else {
            val now = Staff.nowMinutes()
            val on = ArrayList<Row2.Person>(); val soon = ArrayList<Row2.Person>(); val done = ArrayList<Row2.Person>()
            st.members.forEach { m ->
                val s = Staff.slotsOf(m, date)
                when (Staff.state(s, now)) {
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

    Box(Modifier.fillMaxSize().background(Pal.Bg)) {
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Графики работы", "${fmt.format(date)} · ${Engine.dayName(date)} · $weekNo-я неделя")
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NavButton(left = true) { vm.shift(-1) }
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Pal.ChipBg)
                        .clickable { picker = true }
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        fmt.format(date), color = Pal.Navy, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                    )
                }
                NavButton(left = false) { vm.shift(1) }
                Box(
                    Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).background(Pal.Navy)
                        .clickable { week = true }.padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) { Text("Неделя", color = Color.White, fontSize = 14.sp, maxLines = 1, softWrap = false) }
            }
            if (st.members.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        if (st.loading) "Загрузка графиков…" else "Нет данных. Нажмите ↻ для загрузки.",
                        color = Pal.Muted, fontSize = 16.sp, textAlign = TextAlign.Center,
                    )
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(rows.size, key = { i ->
                        when (val r = rows[i]) { is Row2.Header -> "h:${r.text}"; is Row2.Person -> "p:${r.m.title}" }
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
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
    }

    if (picker) {
        val ps = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { picker = false },
            confirmButton = {
                TextButton(onClick = {
                    ps.selectedDateMillis?.let { vm.setDate(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                    picker = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { vm.setDate(LocalDate.now()); picker = false }) { Text("Сегодня") } },
        ) { DatePicker(state = ps) }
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
                    items(members, key = { it.title }) { m ->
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