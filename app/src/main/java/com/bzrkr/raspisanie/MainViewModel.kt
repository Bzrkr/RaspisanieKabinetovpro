package com.bzrkr.raspisanie

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bzrkr.raspisanie.data.Announcement
import com.bzrkr.raspisanie.data.DayData
import com.bzrkr.raspisanie.data.Engine
import com.bzrkr.raspisanie.data.Lesson
import com.bzrkr.raspisanie.data.LessonItem
import com.bzrkr.raspisanie.data.TeacherMeta
import com.bzrkr.raspisanie.data.Teacher
import com.bzrkr.raspisanie.data.TeacherInfo
import com.bzrkr.raspisanie.data.Repository
import com.bzrkr.raspisanie.data.ScheduleData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate

enum class RoomFilter { ALL, FREE, BUSY }

data class UiState(
    val busy: Boolean = true,
    val busyText: String = "Загрузка…",
    /** 0..1 для определённого прогресса, null — неопределённый. */
    val progress: Float? = null,
    val date: LocalDate = LocalDate.now(),
    val auditories: List<String> = Engine.auditories,
    val day: DayData? = null,
    val hasData: Boolean = false,
    val generatedAt: Instant? = null,
    val filter: RoomFilter = RoomFilter.ALL,
    val showScheduleAnnouncements: Boolean = true,
    val show602: Boolean = false,
    val announcementsCount: Int = 0,
    /** Одноразовое сообщение для Snackbar. */
    val message: String? = null,
    /** Преподаватель, расписание которого показано во вкладке «Преподаватели» (запоминается). */
    val selectedTeacherId: String? = null,
    /** Увеличивается, когда нужно переключиться на вкладку «Преподаватели» (клик из таймлайна). */
    val teacherNavTick: Int = 0,
    /** Увеличивается при подгрузке данных преподавателя — чтобы экран перечитал расписание. */
    val teacherDataVersion: Int = 0,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = Repository(app)
    private var data: ScheduleData? = null
    private var announcements: List<Announcement> = emptyList()

    private val _state = MutableStateFlow(
        UiState(
            filter = runCatching { RoomFilter.valueOf(repo.roomFilter) }.getOrDefault(RoomFilter.ALL),
            showScheduleAnnouncements = repo.showScheduleAnnouncements,
            show602 = repo.show602,
            selectedTeacherId = repo.lastTeacherId,
            auditories = Engine.auditoriesToShow(repo.show602),
        )
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                data = repo.loadSchedule { stage -> _state.update { it.copy(busyText = stage) } }
                announcements = repo.loadAnnouncements()
            } catch (e: Exception) {
                post("Не удалось прочитать сохранённые данные: ${e.message}")
            }
            recompute()
            _state.value.selectedTeacherId?.let { ensureTeacherLoaded(it) }
            if (data == null) {
                downloadScheduleFromGitHub(auto = true)
            }
            refreshAnnouncements(silent = true)
        }
    }

    // ---------------------------------------------------------------- дата / фильтры

    fun setDate(date: LocalDate) {
        _state.update { it.copy(date = date) }
        requestRecompute()
    }

    fun shiftDay(delta: Long) = setDate(_state.value.date.plusDays(delta))

    /** Повторное нажатие на активный фильтр сбрасывает его в ALL. */
    fun setFilter(f: RoomFilter) {
        val v = if (_state.value.filter == f) RoomFilter.ALL else f
        repo.roomFilter = v.name
        _state.update { it.copy(filter = v) }
    }

    fun toggleScheduleAnnouncements() {
        val v = !_state.value.showScheduleAnnouncements
        repo.showScheduleAnnouncements = v
        _state.update { it.copy(showScheduleAnnouncements = v) }
        requestRecompute()
    }

    fun toggle602() {
        val v = !_state.value.show602
        repo.show602 = v
        _state.update { it.copy(show602 = v, auditories = Engine.auditoriesToShow(v)) }
        requestRecompute()
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    // ---------------------------------------------------------------- обновление данных

    fun downloadScheduleFromGitHub(auto: Boolean = false) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, busyText = "Скачиваю расписание…", progress = null) }
            try {
                data = repo.downloadScheduleFromGitHub(
                    onStage = { stage -> _state.update { it.copy(busyText = stage, progress = null) } },
                    onBytes = { done, total ->
                        val mb = "%.1f".format(done / 1048576.0)
                        _state.update {
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                val left = 100 - pct
                                it.copy(
                                    progress = done.toFloat() / total,
                                    busyText = "Скачиваю расписание… $pct%\nосталось $left% ($mb из ${"%.1f".format(total / 1048576.0)} МБ)",
                                )
                            } else {
                                it.copy(progress = null, busyText = "Скачиваю расписание… $mb МБ")
                            }
                        }
                    },
                )
                recompute()
                post("Расписание обновлено")
            } catch (e: Exception) {
                post(
                    if (auto) "Нет данных. Не удалось скачать расписание (${e.message}). Нажмите ⋮ → обновить."
                    else "Не удалось скачать расписание: ${e.message}"
                )
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun downloadScheduleFromApi() {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, busyText = "Выгружаю расписания преподавателей…", progress = 0f) }
            try {
                data = repo.downloadScheduleFromApi { done, total ->
                    _state.update {
                        it.copy(
                            progress = if (total > 0) done.toFloat() / total else null,
                            busyText = "Выгружаю расписания: $done из $total",
                        )
                    }
                }
                recompute()
                post("Расписание выгружено с iis.bsuir.by")
            } catch (e: Exception) {
                post("Ошибка выгрузки: ${e.message}")
            } finally {
                _state.update { it.copy(busy = false, progress = null) }
            }
        }
    }

    fun refreshAnnouncements(silent: Boolean = false) {
        viewModelScope.launch {
            try {
                val n = repo.downloadAnnouncements()
                announcements = repo.loadAnnouncements()
                recompute()
                if (!silent) post("Объявления обновлены ($n)")
            } catch (e: Exception) {
                if (!silent) post("Не удалось обновить объявления: ${e.message}")
            }
        }
    }

    /** Вставка JSON объявлений вручную (скопировать → вставить). */
    fun addAnnouncementsFromText(text: String) {
        viewModelScope.launch {
            try {
                val added = repo.addAnnouncementsFromText(text)
                announcements = repo.loadAnnouncements()
                recompute()
                post("Импорт завершён. Добавлено новых объявлений: $added")
            } catch (e: Exception) {
                post("Неверный JSON объявлений: ${e.message}")
            }
        }
    }

    // ---------------------------------------------------------------- преподаватель

    /** Преподаватели вне отслеживаемых кабинетов подгружаются из файла по требованию. */
    private val extraTeachers = HashMap<String, Pair<List<Lesson>, TeacherMeta?>>()

    private fun lessonsOf(urlId: String): List<Lesson>? =
        data?.teacherLessons?.get(urlId) ?: extraTeachers[urlId]?.first

    private fun metaOf(urlId: String): TeacherMeta? =
        data?.teacherMeta?.get(urlId) ?: extraTeachers[urlId]?.second

    fun teacherInfo(urlId: String): TeacherInfo? {
        val t = data?.teachers?.firstOrNull { it.urlId == urlId } ?: return null
        val lessons = lessonsOf(urlId).orEmpty()
        return TeacherInfo(t, metaOf(urlId), lessons.count { it.isAnnouncement }, lessons.isNotEmpty())
    }

    fun teacherDay(urlId: String, date: LocalDate): List<LessonItem> =
        Engine.teacherDay(lessonsOf(urlId), date, _state.value.showScheduleAnnouncements)

    fun allTeachers(): List<Teacher> = data?.teachers.orEmpty().sortedBy { it.fullName }

    /** Подгружает расписание преподавателя из файла, если его нет в памяти. */
    private suspend fun ensureTeacherLoaded(urlId: String) {
        if (lessonsOf(urlId) != null || data == null) return
        try {
            extraTeachers[urlId] = repo.loadTeacher(urlId)
            _state.update { it.copy(teacherDataVersion = it.teacherDataVersion + 1) }
        } catch (e: Exception) {
            post("Не удалось загрузить расписание преподавателя: ${e.message}")
        }
    }

    /**
     * Выбирает преподавателя для вкладки «Преподаватели» и запоминает его.
     * navigate = true — дополнительно переключиться на эту вкладку (клик из таймлайна).
     */
    fun selectTeacher(urlId: String, navigate: Boolean = false) {
        viewModelScope.launch {
            if (lessonsOf(urlId) == null) {
                _state.update { it.copy(busy = true, busyText = "Загружаю расписание преподавателя…", progress = null) }
                ensureTeacherLoaded(urlId)
                _state.update { it.copy(busy = false) }
            }
            repo.lastTeacherId = urlId
            _state.update {
                it.copy(
                    selectedTeacherId = urlId,
                    teacherNavTick = if (navigate) it.teacherNavTick + 1 else it.teacherNavTick,
                )
            }
        }
    }

    // ---------------------------------------------------------------- вспомогательное

    private var recomputeJob: Job? = null

    /** Пересчёт дня; предыдущий незавершённый пересчёт отменяется (быстрые тапы по датам). */
    private fun requestRecompute() {
        recomputeJob?.cancel()
        recomputeJob = viewModelScope.launch { recompute() }
    }

    private fun post(msg: String) = _state.update { it.copy(message = msg) }

    private suspend fun recompute() {
        val s = _state.value
        val d = data
        val anns = announcements
        val day = withContext(Dispatchers.Default) {
            Engine.buildDay(d, anns, s.date, s.auditories, s.showScheduleAnnouncements)
        }
        _state.update {
            // Если за время расчёта параметры изменились — результат устарел, его заменит новый recompute().
            if (it.date != s.date || it.auditories != s.auditories ||
                it.showScheduleAnnouncements != s.showScheduleAnnouncements
            ) {
                it
            } else {
                it.copy(
                    day = day,
                    hasData = d != null,
                    generatedAt = d?.generatedAt,
                    announcementsCount = anns.size,
                    busy = false,
                )
            }
        }
    }
}