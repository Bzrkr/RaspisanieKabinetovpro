package com.bzrkr.raspisanie.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bzrkr.raspisanie.MainViewModel
import com.bzrkr.raspisanie.RoomFilter
import com.bzrkr.raspisanie.UiState
import com.bzrkr.raspisanie.data.Engine
import com.bzrkr.raspisanie.data.StaffViewModel
import com.bzrkr.raspisanie.data.LessonItem
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private sealed interface ListRow {
    val slot: Int
    val key: String

    data class Header(override val slot: Int) : ListRow {
        override val key get() = "h$slot"
    }

    data class Rooms(override val slot: Int, val rooms: List<String>) : ListRow {
        override val key get() = "r$slot-${rooms.first()}"
    }

    data class Empty(override val slot: Int) : ListRow {
        override val key get() = "e$slot"
    }
}

/** Сколько карточек кабинетов в одной строке. */
private const val ROOMS_PER_ROW = 2

private val dateFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")
private val dateTimeFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(vm: MainViewModel) {
    val st by vm.state.collectAsStateWithLifecycle()
    // Значение меняется раз в минуту (усечено до минут) — лишних перерисовок экрана нет.
    val now by produceState(initialValue = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)) {
        while (true) {
            delay(15_000)
            value = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)
        }
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(st.message) {
        st.message?.let {
            snackbar.showSnackbar(it)
            vm.messageShown()
        }
    }

    var tab by rememberSaveable { mutableStateOf(0) }
    // Клик по преподавателю в таймлайне → открыть его во вкладке «Преподаватели»
    LaunchedEffect(st.teacherNavTick) {
        if (st.teacherNavTick > 0) tab = 1
    }
    var showDatePicker by remember { mutableStateOf(false) }
    var showPaste by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<Pair<String, LessonItem>?>(null) }
    val staffVm: StaffViewModel = viewModel()

    Box(Modifier.fillMaxSize().background(Pal.Bg)) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    0 -> TimelineScreen(
                        vm = vm,
                        st = st,
                        now = now,
                        onDetails = { room, item -> details = room to item },
                        onPickDate = { showDatePicker = true },
                    )
                    1 -> TeachersScreen(vm = vm, st = st, onPickDate = { showDatePicker = true })
                    2 -> ChartsScreen()
                    else -> SettingsScreen(vm = vm, st = st, staffVm = staffVm, onPaste = { showPaste = true })
                }
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(8.dp))
            }
            BottomBar(selected = tab, onSelect = { tab = it })
        }

        // ------------------------------------------------ индикатор загрузки (как #loading)
        if (st.busy) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.White.copy(alpha = 0.9f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.padding(32.dp),
                ) {
                    val p = st.progress
                    if (p == null) {
                        CircularProgressIndicator(color = Pal.Navy)
                    } else {
                        LinearProgressIndicator(progress = { p }, color = Pal.Navy, modifier = Modifier.fillMaxWidth())
                    }
                    Text(st.busyText, color = Pal.Ink2, fontSize = 17.sp, textAlign = TextAlign.Center)
                }
            }
        }
    }

    // ------------------------------------------------ диалоги
    if (showDatePicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = st.date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let {
                        vm.setDate(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate())
                    }
                    showDatePicker = false
                }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { vm.setDate(LocalDate.now()); showDatePicker = false }) { Text("Сегодня") }
            },
        ) { DatePicker(state = pickerState) }
    }

    if (showPaste) {
        PasteAnnouncementsDialog(
            onDismiss = { showPaste = false },
            onConfirm = { vm.addAnnouncementsFromText(it); showPaste = false },
        )
    }

    details?.let { d ->
        DetailsDialog(
            d.first, d.second,
            onTeacher = { details = null; vm.selectTeacher(it, navigate = true) },
            onDismiss = { details = null },
        )
    }

}

// ====================================================================== Таймлайн

@Composable
private fun TimelineScreen(
    vm: MainViewModel,
    st: UiState,
    now: LocalDateTime,
    onDetails: (String, LessonItem) -> Unit,
    onPickDate: () -> Unit,
) {
    // Текущая/ближайшая пара (только если выбран сегодняшний день)
    val curSlot = if (st.date == now.toLocalDate()) Engine.currentSlotIndex(now.hour * 60 + now.minute) else -1

    val rows = remember(st.day, st.filter, st.auditories) {
        buildList<ListRow> {
            for (i in Engine.slots.indices) {
                if (i > 0) add(ListRow.Header(i))
                val rooms = st.auditories.filter { a ->
                    val busy = st.day?.get(a)?.getOrNull(i)?.isNotEmpty() == true
                    when (st.filter) {
                        RoomFilter.ALL -> true
                        RoomFilter.FREE -> !busy
                        RoomFilter.BUSY -> busy
                    }
                }
                if (rooms.isEmpty()) {
                    add(ListRow.Empty(i))
                } else {
                    rooms.chunked(ROOMS_PER_ROW).forEach { add(ListRow.Rooms(i, it)) }
                }
            }
        }
    }
    val listState = rememberLazyListState()
    val visibleSlot by remember(rows) {
        derivedStateOf { rows.getOrNull(listState.firstVisibleItemIndex)?.slot ?: 0 }
    }
    // При открытии/возврате в приложение, смене даты, фильтра или загрузке данных —
    // прокрутка к текущей (или ближайшей) паре; для других дат — к началу.
    var scrollTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { scrollTick++ }
    LaunchedEffect(st.date, st.hasData, st.busy, st.filter, scrollTick) {
        if (!st.hasData || st.busy) return@LaunchedEffect
        val nowMin = LocalDateTime.now().let { it.hour * 60 + it.minute }
        val slotNow = if (st.date == LocalDate.now()) Engine.currentSlotIndex(nowMin) else -1
        val target = if (slotNow >= 0) rows.indexOfFirst { it.slot == slotNow }.coerceAtLeast(0) else 0
        // дожидаемся первой раскладки списка и прокручиваем; повтор — на случай смены раскладки
        withFrameNanos { }
        listState.scrollToItem(target)
        delay(150)
        if (!listState.isScrollInProgress) listState.scrollToItem(target)
    }

    val busyCount = st.auditories.count { st.day?.get(it)?.getOrNull(visibleSlot)?.isNotEmpty() == true }
    val freeCount = st.auditories.size - busyCount

    Column(Modifier.fillMaxSize()) {
        // ------------------------------------------------ шапка: дата + календарь
        Row(
            Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Pal.Navy, Pal.NavyDark)))
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HeaderButton(onClick = { vm.shiftDay(-1) }) { ChevronIcon(left = true, color = Color.White) }
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Pal.HeaderPill)
                    .clickable(onClick = onPickDate),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 4.dp),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            dateFmt.format(st.date),
                            color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, softWrap = false,
                        )
                        Text(
                            Engine.dayName(st.date) + " · " + Engine.weekNumber(st.date) + "-я неделя",
                            color = Color(0xFFD5DEEE), fontSize = 12.sp,
                            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    Spacer(Modifier.width(2.dp))
                    CalendarIcon(Color.White)
                }
            }
            HeaderButton(onClick = { vm.shiftDay(1) }) { ChevronIcon(left = false, color = Color.White) }
        }

        // ------------------------------------------------ фильтры
        Row(
            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterPill("Все (${st.auditories.size})", st.filter == RoomFilter.ALL, null, Modifier.weight(0.85f)) {
                vm.setFilter(RoomFilter.ALL)
            }
            FilterPill("Свободно $freeCount", st.filter == RoomFilter.FREE, Pal.Green, Modifier.weight(1.15f)) {
                vm.setFilter(RoomFilter.FREE)
            }
            FilterPill("Занято $busyCount", st.filter == RoomFilter.BUSY, Pal.Red, Modifier.weight(1f)) {
                vm.setFilter(RoomFilter.BUSY)
            }
        }

        // ------------------------------------------------ время текущей пары в списке
        Box(
            Modifier.fillMaxWidth().background(Pal.Navy).padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Pal.HeaderPill),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (visibleSlot == curSlot) Dot(Pal.Now)
                    Text(
                        Engine.slots[visibleSlot].label,
                        color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        // ------------------------------------------------ список пар
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (!st.hasData && !st.busy) {
                EmptyState(
                    onGitHub = { vm.downloadScheduleFromGitHub() },
                    onApi = { vm.downloadScheduleFromApi() },
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(rows, key = { _, row -> row.key }) { _, row ->
                        when (row) {
                            is ListRow.Header -> SlotPill(Engine.slots[row.slot], current = row.slot == curSlot)
                            is ListRow.Empty -> Text(
                                if (st.filter == RoomFilter.FREE) "Свободных кабинетов нет" else "Занятий нет",
                                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                                textAlign = TextAlign.Center,
                                color = Pal.Muted2,
                                fontStyle = FontStyle.Italic,
                                fontSize = 16.sp,
                            )
                            is ListRow.Rooms -> Row(
                                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                for (idx in 0 until ROOMS_PER_ROW) {
                                    val room = row.rooms.getOrNull(idx)
                                    if (room == null) {
                                        Spacer(Modifier.weight(1f))
                                    } else {
                                        val perSlot = st.day?.get(room) ?: emptyList()
                                        RoomCard(
                                            room = room,
                                            items = perSlot.getOrNull(row.slot) ?: emptyList(),
                                            slot = Engine.slots[row.slot],
                                            lock = lockState(perSlot, row.slot),
                                            modifier = Modifier.weight(1f).fillMaxHeight(),
                                            onClick = { item -> onDetails(room, item) },
                                            onTeacher = { vm.selectTeacher(it, navigate = true) },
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

@Composable
private fun HeaderButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Pal.HeaderPill)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun FilterPill(text: String, selected: Boolean, dot: Color?, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .heightIn(min = 38.dp)
            .clip(RoundedCornerShape(19.dp))
            .background(if (selected) Pal.Blue else Pal.ChipBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (dot != null) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text,
            color = if (selected) Color.White else Pal.Ink2,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

// ====================================================================== нижняя панель

@Composable
private fun BottomBar(selected: Int, onSelect: (Int) -> Unit) {
    val labels = listOf("Таймлайн", "Преподаватели", "Графики", "Настройки")
    Row(
        Modifier
            .fillMaxWidth()
            .shadow(10.dp)
            .background(Color.White)
            .navigationBarsPadding()
            .padding(vertical = 6.dp),
    ) {
        val weights = listOf(1f, 1.35f, 1f, 1.1f)
        labels.forEachIndexed { i, label ->
            val color = if (selected == i) Pal.Blue else Pal.Muted
            Column(
                Modifier.weight(weights[i]).clickable { onSelect(i) }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when (i) {
                    0 -> ClockIcon(color)
                    1 -> Icon(Icons.Default.Person, contentDescription = null, tint = color, modifier = Modifier.size(26.dp))
                    2 -> BarsIcon(color)
                    else -> Icon(Icons.Default.Settings, contentDescription = null, tint = color, modifier = Modifier.size(26.dp))
                }
                Text(
                    label,
                    color = color,
                    fontSize = 11.sp,
                    fontWeight = if (selected == i) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun FilterChipItem(color: Color, text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) Pal.ChipBg else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Dot(color)
        Text(
            text,
            color = if (selected) Pal.Ink else Pal.Ink2,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

@Composable
internal fun NavButton(left: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Pal.ChipBg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { ChevronIcon(left = left) }
}

@Composable
private fun EmptyState(onGitHub: () -> Unit, onApi: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Расписание не загружено", color = Pal.Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(
            "Скачайте готовую выгрузку из GitHub или соберите её заново с iis.bsuir.by (≈ несколько минут).",
            color = Pal.Muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(vertical = 12.dp),
        )
        Button(
            onClick = onGitHub,
            colors = ButtonDefaults.buttonColors(containerColor = Pal.Navy),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Скачать из GitHub") }
        TextButton(onClick = onApi) { Text("Выгрузить с iis.bsuir.by", color = Pal.Navy) }
    }
}

@Composable
private fun PasteAnnouncementsDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Объявления из JSON") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Вставьте содержимое announcement.json (можно и зашифрованное).",
                    fontSize = 14.sp,
                    color = Pal.Ink2,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 5,
                    maxLines = 10,
                    placeholder = { Text("{\"announcements\": [ … ]}") },
                )
                TextButton(onClick = { clipboard.getText()?.text?.let { text = it } }) {
                    Text("Вставить из буфера обмена")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text("Добавить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailsDialog(room: String, item: LessonItem, onTeacher: (String) -> Unit, onDismiss: () -> Unit) {
    val uri = LocalUriHandler.current
    val style = typeStyle(item)
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
        title = { Text(item.subject.ifBlank { room }, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RoomChip(room)
                    TypeChip(style)
                }
                Text("${item.startTime.take(5)} – ${item.endTime.take(5)}", fontWeight = FontWeight.SemiBold, color = Pal.Navy)
                if (item.teacher.isNotBlank()) {
                    val tid = item.teacherUrlId
                    Text(
                        item.teacher + if (!item.rank.isNullOrBlank()) " · ${item.rank}" else "",
                        color = if (tid != null) Pal.Navy else Pal.Ink2,
                        textDecoration = if (tid != null) TextDecoration.Underline else null,
                        modifier = if (tid != null) Modifier.clickable { onTeacher(tid) } else Modifier,
                    )
                }
                if (item.groups.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        item.groups.forEach { g ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color.White,
                                border = BorderStroke(1.dp, Pal.Navy),
                                onClick = { uri.openUri("https://iis.bsuir.by/schedule/$g") },
                            ) {
                                Text(g, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), color = Pal.Navy, fontSize = 13.sp)
                            }
                        }
                    }
                }
                if (!item.dateLesson.isNullOrBlank()) {
                    Text("Дата: ${item.dateLesson}", fontSize = 14.sp, color = Pal.Ink2)
                } else if (!item.startDate.isNullOrBlank() || !item.endDate.isNullOrBlank()) {
                    Text(
                        "Период: с ${item.startDate.orEmpty()}" +
                                (if (!item.startDate.isNullOrBlank() && !item.endDate.isNullOrBlank()) " по " else " ") +
                                item.endDate.orEmpty(),
                        fontSize = 14.sp,
                        color = Pal.Ink2,
                    )
                }
                if (item.weeks.isNotEmpty()) {
                    Text("Недели: ${item.weeks.joinToString(", ")}", fontSize = 14.sp, color = Pal.Ink2)
                }
                if (!item.note.isNullOrBlank()) {
                    Text(item.note, color = Pal.NoteRed, fontSize = 14.sp)
                }
            }
        },
    )
}