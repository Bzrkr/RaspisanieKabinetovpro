package com.bzrkr.raspisanie.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import com.bzrkr.raspisanie.MainViewModel
import com.bzrkr.raspisanie.UiState
import com.bzrkr.raspisanie.data.StaffViewModel
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val genFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")

/** Вкладка «Настройки»: обновление данных, объявления, переключатели. */
@Composable
fun SettingsScreen(vm: MainViewModel, st: UiState, staffVm: StaffViewModel, onPaste: () -> Unit) {
    val gen = st.generatedAt
    val staffState by staffVm.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(Pal.Bg)) {
        ScreenHeader(
            "Настройки",
            if (gen != null) "Данные от: " + genFmt.format(gen.atZone(ZoneId.systemDefault())) else "Расписание не загружено",
        )
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Group("Расписание") {
                Action("Обновить расписание (GitHub)", "Быстро: готовый файл из репозитория") {
                    vm.downloadScheduleFromGitHub()
                }
                HorizontalDivider(color = Pal.ChipBg)
                Action("Выгрузить с iis.bsuir.by", "Напрямую из API, займёт несколько минут") {
                    vm.downloadScheduleFromApi()
                }
            }
            Group("Объявления") {
                Action("Обновить объявления (${st.announcementsCount})", "Скачать announcement.json из GitHub") {
                    vm.refreshAnnouncements()
                }
                HorizontalDivider(color = Pal.ChipBg)
                Action("Вставить объявления (JSON)…", "Скопировать и вставить текст файла") { onPaste() }
            }
            Group("Графики") {
                Action(
                    "Обновить графики работы",
                    if (staffState.loading) "Загрузка графиков…" else "Скачать данные из GitHub",
                ) {
                    if (!staffState.loading) staffVm.refresh()
                }
            }
            Group("Отображение") {
                Toggle("Объявления из расписания", st.showScheduleAnnouncements) { vm.toggleScheduleAnnouncements() }
                HorizontalDivider(color = Pal.ChipBg)
                Toggle("Показывать 602-2 к.", st.show602) { vm.toggle602() }
            }
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = Pal.Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
        Surface(shape = RoundedCornerShape(16.dp), color = Color.White, shadowElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
            Column { content() }
        }
    }
}

@Composable
private fun Action(title: String, subtitle: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp)) {
        Text(title, color = Pal.Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Text(subtitle, color = Pal.Muted, fontSize = 13.sp)
    }
}

@Composable
private fun Toggle(title: String, checked: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), color = Pal.Ink, fontSize = 16.sp)
        Switch(checked = checked, onCheckedChange = null)
    }
}
