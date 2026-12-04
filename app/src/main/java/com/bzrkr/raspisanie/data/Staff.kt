package com.bzrkr.raspisanie.data

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalTime

/** Графики работы сотрудников (репозиторий Bzrkr/wraspisanie, файл «data crypt.json»). */
data class StaffSlot(val start: String, val end: String)
data class StaffDay(val day: String, val slots: List<StaffSlot>)
data class StaffWeek(val week: Int, val days: List<StaffDay>)
data class StaffMember(
    val title: String,
    val location: String?,
    val responsibility: List<String>,
    val weeks: List<StaffWeek>,
)

enum class ShiftState { ON_SHIFT, UPCOMING, OTHER }

object Staff {
    const val URL = "https://raw.githubusercontent.com/Bzrkr/wraspisanie/main/data%20crypt.json"
    const val PASSPHRASE = "schedule2024"
    val weekDays = listOf("Понедельник", "Вторник", "Среда", "Четверг", "Пятница")

    fun parse(text: String): List<StaffMember> {
        var root = JSONObject(text)
        if (Crypto.isEncrypted(root)) root = JSONObject(Crypto.decrypt(root, PASSPHRASE))
        val arr = root.getJSONArray("schedules")
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            val resp = o.optJSONArray("responsibility")
            val weeks = o.optJSONArray("schedule")
            StaffMember(
                title = o.optString("title"),
                location = o.optString("location").takeIf { it.isNotBlank() },
                responsibility = List(resp?.length() ?: 0) { resp!!.optString(it) },
                weeks = List(weeks?.length() ?: 0) { wi ->
                    val w = weeks!!.getJSONObject(wi)
                    val days = w.optJSONArray("days")
                    StaffWeek(
                        w.optInt("week"),
                        List(days?.length() ?: 0) { di ->
                            val d = days!!.getJSONObject(di)
                            val sl = d.optJSONArray("slots")
                            StaffDay(
                                d.optString("day"),
                                List(sl?.length() ?: 0) { si ->
                                    val s = sl!!.getJSONObject(si)
                                    StaffSlot(s.optString("start"), s.optString("end"))
                                },
                            )
                        },
                    )
                },
            )
        }
    }

    fun slotsOf(m: StaffMember, weekNumber: Int, dayName: String): List<StaffSlot> =
        m.weeks.firstOrNull { it.week == weekNumber }?.days?.firstOrNull { it.day == dayName }?.slots.orEmpty()

    fun slotsOf(m: StaffMember, date: LocalDate): List<StaffSlot> =
        slotsOf(m, Engine.weekNumber(date), Engine.dayName(date))

    /** Как в script.js: «на смене» — сейчас внутри слота; «скоро» — есть слот позже; иначе — закончена/выходной. */
    fun state(slots: List<StaffSlot>, nowMin: Int): ShiftState {
        if (slots.isEmpty()) return ShiftState.OTHER
        if (slots.any { nowMin >= Engine.toMinutes(it.start) && nowMin <= Engine.toMinutes(it.end) }) return ShiftState.ON_SHIFT
        if (slots.minOf { Engine.toMinutes(it.start) } > nowMin) return ShiftState.UPCOMING
        return ShiftState.OTHER
    }

    fun nowMinutes(): Int = LocalTime.now().let { it.hour * 60 + it.minute }
}

data class StaffUi(
    val date: LocalDate = LocalDate.now(),
    val members: List<StaffMember> = emptyList(),
    val loading: Boolean = true,
    val message: String? = null,
)

class StaffViewModel(app: Application) : AndroidViewModel(app) {
    private val file = File(app.filesDir, "staff.json")
    private val _state = MutableStateFlow(StaffUi())
    val state: StateFlow<StaffUi> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            if (file.exists()) {
                runCatching { withContext(Dispatchers.Default) { Staff.parse(file.readText()) } }
                    .onSuccess { m -> _state.update { it.copy(members = m, loading = false) } }
            }
        }
    }

    fun setDate(d: LocalDate) = _state.update { it.copy(date = d) }
    fun shift(delta: Long) = setDate(_state.value.date.plusDays(delta))
    fun messageShown() = _state.update { it.copy(message = null) }

    fun refresh(silent: Boolean = false) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            try {
                val (text, members) = withContext(Dispatchers.IO) {
                    val c = URL("${Staff.URL}?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection
                    c.connectTimeout = 15_000
                    c.readTimeout = 30_000
                    try {
                        if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
                        val maxBytes = 5L * 1024 * 1024
                        if (c.contentLengthLong > maxBytes) error("Ответ слишком большой")
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        var total = 0L
                        c.inputStream.use { ins ->
                            while (true) {
                                val n = ins.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > maxBytes) error("Превышен лимит размера ответа")
                                out.write(buf, 0, n)
                            }
                        }
                        val t = out.toString("UTF-8")
                        t to Staff.parse(t) // проверяем до сохранения
                    } finally {
                        c.disconnect()
                    }
                }
                file.writeText(text)
                _state.update { it.copy(members = members, loading = false, message = if (silent) null else "Графики обновлены") }
            } catch (e: Exception) {
                _state.update {
                    it.copy(loading = false, message = if (silent) null else "Не удалось загрузить графики: ${e.message}")
                }
            }
        }
    }
}
