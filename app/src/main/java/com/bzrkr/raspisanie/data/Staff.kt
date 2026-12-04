package com.bzrkr.raspisanie.data

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
data class StaffSlot(
    val start: String,
    val end: String,
    val startMin: Int = timeToMinutes(start),
    val endMin: Int = timeToMinutes(end),
)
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

    /** Расшифровывает при необходимости и возвращает открытый JSON + распарсенный список. */
    fun decryptAndParse(text: String): Pair<String, List<StaffMember>> {
        var root = JSONObject(text)
        val plain = if (Crypto.isEncrypted(root)) {
            Crypto.decrypt(root, PASSPHRASE).also { root = JSONObject(it) }
        } else {
            text
        }
        return plain to parseRoot(root)
    }

    fun parse(text: String): List<StaffMember> = decryptAndParse(text).second

    private fun parseRoot(root: JSONObject): List<StaffMember> {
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
                            val parsedSlots = ArrayList<StaffSlot>(sl?.length() ?: 0)
                            if (sl != null) {
                                for (si in 0 until sl.length()) {
                                    val s = sl.optJSONObject(si) ?: continue
                                    val st = s.optString("start").trim()
                                    val en = s.optString("end").trim()
                                    val stMin = runCatching { timeToMinutes(st) }.getOrNull() ?: continue
                                    val enMin = runCatching { timeToMinutes(en) }.getOrNull() ?: continue
                                    parsedSlots.add(StaffSlot(st, en, stMin, enMin))
                                }
                            }
                            StaffDay(d.optString("day"), parsedSlots)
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
        if (slots.any { nowMin in it.startMin..it.endMin }) return ShiftState.ON_SHIFT
        if (slots.minOf { it.startMin } > nowMin) return ShiftState.UPCOMING
        return ShiftState.OTHER
    }

    fun nowMinutes(): Int = LocalTime.now().let { it.hour * 60 + it.minute }
}

data class StaffUi(
    val members: List<StaffMember> = emptyList(),
    val loading: Boolean = true,
    val message: String? = null,
)

class StaffViewModel(app: Application) : AndroidViewModel(app) {
    private val db = ScheduleDatabase.getInstance(app)
    private val legacyFile = File(app.filesDir, "staff.json")
    private var refreshJob: Job? = null
    private val _state = MutableStateFlow(StaffUi())
    val state: StateFlow<StaffUi> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val cached = db.loadStaffRaw()
                if (cached != null) {
                    runCatching { Staff.parse(cached) }.getOrNull()
                } else if (legacyFile.exists()) {
                    runCatching {
                        val (plain, members) = Staff.decryptAndParse(legacyFile.readText(Charsets.UTF_8))
                        db.saveStaffRaw(plain)
                        legacyFile.delete()
                        members
                    }.getOrNull()
                } else {
                    null
                }
            }
            if (loaded != null && loaded.isNotEmpty()) {
                _state.update { it.copy(members = loaded, loading = false) }
            } else {
                _state.update { it.copy(loading = false) }
                refresh(silent = true)
            }
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    fun refresh(silent: Boolean = false) {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            try {
                val (plain, members) = withContext(Dispatchers.IO) {
                    val c = URL("${Staff.URL}?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection
                    c.connectTimeout = 15_000
                    c.readTimeout = 30_000
                    c.setRequestProperty("Accept", "application/json")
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
                        Staff.decryptAndParse(t)
                    } finally {
                        c.disconnect()
                    }
                }
                withContext(Dispatchers.IO) {
                    db.saveStaffRaw(plain)
                    legacyFile.delete()
                }
                _state.update { it.copy(members = members, loading = false, message = if (silent) null else "Графики обновлены") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(loading = false, message = if (silent) null else "Не удалось загрузить графики: ${e.message}")
                }
            }
        }
    }
}
