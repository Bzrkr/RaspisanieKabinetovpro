package com.bzrkr.raspisanie

import android.app.Application
import android.util.LruCache
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bzrkr.raspisanie.data.Announcement
import com.bzrkr.raspisanie.data.DayData
import com.bzrkr.raspisanie.data.Engine
import com.bzrkr.raspisanie.data.Lesson
import com.bzrkr.raspisanie.data.LessonItem
import com.bzrkr.raspisanie.data.Repository
import com.bzrkr.raspisanie.data.ScheduleSummary
import com.bzrkr.raspisanie.data.Teacher
import com.bzrkr.raspisanie.data.TeacherInfo
import com.bzrkr.raspisanie.data.TeacherLookup
import com.bzrkr.raspisanie.data.TeacherMeta
import kotlinx.coroutines.CancellationException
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
    private var summary: ScheduleSummary? = null
    private var teacherLookup: TeacherLookup? = null
    private var announcements: List<Announcement> = emptyList()

    /** Потокобезопасный LRU-кэш последних открытых преподавателей (мгновенное переключение без лишней ОЗУ). */
    private val teacherCache = LruCache<String, Pair<List<Lesson>, TeacherMeta?>>(24)
    private var scheduleDownloadJob: Job? = null
    private var selectTeacherJob: Job? = null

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
                applySummary(repo.loadScheduleSummary { stage -> _state.update { it.copy(busyText = stage) } })
                announcements = repo.loadAnnouncements()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                post("Не удалось прочитать сохранённые данные: ${e.message}")
            }
            recompute()
            _state.value.selectedTeacherId?.let { ensureTeacherLoaded(it) }
            if (summary == null) {
                downloadScheduleFromGitHub(auto = true)
            }
            refreshAnnouncements(silent = true)
        }
    }

    private fun applySummary(s: ScheduleSummary?) {
        summary = s
        teacherLookup = s?.let { TeacherLookup(it.teachers) }
        teacherCache.evictAll()
    }

    // ---------------------------------------------------------------- дата / фильтры

    fun setDate(date: LocalDate) {
        if (_state.value.date == date) return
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
        if (scheduleDownloadJob?.isActive == true) return
        scheduleDownloadJob = viewModelScope.launch {
            _state.update { it.copy(busy = true, busyText = "Скачиваю расписание…", progress = null) }
            try {
                val loaded = repo.downloadScheduleFromGitHub(
                    onStage = { stage -> _state.update { it.copy(busyText = stage, progress = null) } },
                    onBytes = { done, total ->
                        val mb = "%.1f".format(done / 1048576.0)
                        _state.update {
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt().coerceIn(0, 100)
                                val left = 100 - pct
                                it.copy(
                                    progress = (done.toFloat() / total).coerceIn(0f, 1f),
                                    busyText = "Скачиваю расписание… $pct%\nосталось $left% ($mb из ${"%.1f".format(total / 1048576.0)} МБ)",
                                )
                            } else {
                                it.copy(progress = null, busyText = "Скачиваю расписание… $mb МБ")
                            }
                        }
                    },
                )
                applySummary(loaded)
                recompute()
                _state.value.selectedTeacherId?.let { ensureTeacherLoaded(it) }
                post("Расписание обновлено")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                post(
                    if (auto) "Нет данных. Не удалось скачать расписание (${e.message}). Откройте «Настройки» → «Обновить расписание»."
                    else "Не удалось скачать расписание: ${e.message}"
                )
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun downloadScheduleFromApi() {
        if (scheduleDownloadJob?.isActive == true) return
        scheduleDownloadJob = viewModelScope.launch {
            _state.update { it.copy(busy = true, busyText = "Выгружаю расписания преподавателей…", progress = 0f) }
            try {
                val loaded = repo.downloadScheduleFromApi { done, total ->
                    _state.update {
                        it.copy(
                            progress = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null,
                            busyText = "Выгружаю расписания: $done из $total",
                        )
                    }
                }
                applySummary(loaded)
                recompute()
                _state.value.selectedTeacherId?.let { ensureTeacherLoaded(it) }
                post("Расписание выгружено с iis.bsuir.by")
            } catch (e: CancellationException) {
                throw e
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
            } catch (e: CancellationException) {
                throw e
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                post("Неверный JSON объявлений: ${e.message}")
            }
        }
    }

    // ---------------------------------------------------------------- преподаватель (индексированные запросы SQLite)

    fun teacherInfo(urlId: String): TeacherInfo? {
        val t = summary?.teachersByUrlId?.get(urlId) ?: return null
        val cached = teacherCache.get(urlId)
        val lessons = cached?.first.orEmpty()
        return TeacherInfo(
            teacher = t,
            meta = cached?.second,
            announcementsCount = lessons.count { it.isAnnouncement },
            hasSchedule = lessons.isNotEmpty(),
            isLoading = cached == null,
        )
    }

    fun teacherDay(urlId: String, date: LocalDate): List<LessonItem> =
        Engine.teacherDay(teacherCache.get(urlId)?.first, date, _state.value.showScheduleAnnouncements)

    fun allTeachers(): List<Teacher> = summary?.teachers.orEmpty()

    /** Мгновенно подгружает расписание преподавателя по индексу SQLite (~1–2 мс). */
    private suspend fun ensureTeacherLoaded(urlId: String) {
        val s = summary ?: return
        if (teacherCache.get(urlId) != null) return
        try {
            val loaded = repo.loadTeacher(urlId, s.teachersByUrlId[urlId])
            teacherCache.put(urlId, loaded)
            _state.update { it.copy(teacherDataVersion = it.teacherDataVersion + 1) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            post("Не удалось загрузить расписание преподавателя: ${e.message}")
        }
    }

    /**
     * Выбирает преподавателя для вкладки «Преподаватели» и запоминает его.
     * navigate = true — дополнительно переключиться на эту вкладку (клик из таймлайна).
     */
    fun selectTeacher(urlId: String, navigate: Boolean = false) {
        selectTeacherJob?.cancel()
        selectTeacherJob = viewModelScope.launch {
            ensureTeacherLoaded(urlId)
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
        val sum = summary
        val lookup = teacherLookup
        val anns = announcements
        val trackedLessons = if (sum != null) {
            repo.loadTrackedLessonsForDay(Engine.dayName(s.date), sum.teachersByUrlId)
        } else {
            emptyList()
        }
        val day = withContext(Dispatchers.Default) {
            Engine.buildDay(trackedLessons, lookup, anns, s.date, s.auditories, s.showScheduleAnnouncements)
        }
        _state.update {
            if (it.date != s.date || it.auditories != s.auditories ||
                it.showScheduleAnnouncements != s.showScheduleAnnouncements
            ) {
                it
            } else {
                it.copy(
                    day = day,
                    hasData = sum != null,
                    generatedAt = sum?.generatedAt,
                    announcementsCount = anns.size,
                    busy = false,
                )
            }
        }
    }
}