package com.bzrkr.raspisanie.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** "08:30" или "08:30:00" -> минуты от начала суток. */
fun timeToMinutes(t: String): Int {
    val p = t.trim().split(":")
    require(p.size >= 2) { "Invalid time: $t" }
    return p[0].toInt() * 60 + p[1].toInt()
}

data class Slot(val start: String, val end: String, val breakTime: String) {
    val startMin: Int = timeToMinutes(start)
    val endMin: Int = timeToMinutes(end)
    val label: String get() = "$start – $end"
}

/** Предварительно нормализованный индекс преподавателей для быстрого сопоставления ФИО без повторных regex. */
class TeacherLookup(teachers: List<Teacher>) {
    private val exactByNormFio: Map<String, Teacher>
    private val normEntries: List<Pair<String, Teacher>>
    private val lastNamesLower: List<Pair<String, Teacher>>

    init {
        val exact = HashMap<String, Teacher>(teachers.size * 2)
        val norms = ArrayList<Pair<String, Teacher>>(teachers.size)
        val lasts = ArrayList<Pair<String, Teacher>>(teachers.size)
        for (t in teachers) {
            val n = Engine.normFio(t.fio)
            if (n.isNotEmpty()) {
                exact.putIfAbsent(n, t)
                norms.add(n to t)
            }
            val ln = t.lastName?.lowercase()
            if (!ln.isNullOrEmpty()) lasts.add(ln to t)
        }
        exactByNormFio = exact
        normEntries = norms
        lastNamesLower = lasts
    }

    fun find(fio: String?): Teacher? {
        val target = Engine.normFio(fio)
        if (target.isEmpty()) return null
        exactByNormFio[target]?.let { return it }
        normEntries.firstOrNull { (n, _) -> n.contains(target) || target.contains(n) }?.let { return it.second }
        val last = target.substringBefore(" ")
        if (last.isNotEmpty()) {
            lastNamesLower.firstOrNull { (ln, _) -> ln.startsWith(last) }?.let { return it.second }
        }
        return null
    }
}

/** Порт логики из script.js: пары, 4-недельный цикл, подбор занятий по кабинету/дате. */
object Engine {
    val dayNames = listOf("Воскресенье", "Понедельник", "Вторник", "Среда", "Четверг", "Пятница", "Суббота")

    val auditories = listOf(
        "502-2 к.", "601-2 к.", "603-2 к.", "604-2 к.", "605-2 к.",
        "607-2 к.", "611-2 к.", "613-2 к.", "615-2 к.",
    )
    val additionalAuditories = listOf("602-2 к.")

    val slots: List<Slot> = listOf(
        Slot("08:30", "09:55", "09:10—09:15"),
        Slot("10:05", "11:30", "10:45—10:50"),
        Slot("12:00", "13:25", "12:40—12:45"),
        Slot("13:35", "15:00", "14:15—14:20"),
        Slot("15:30", "16:55", "16:10—16:15"),
        Slot("17:05", "18:30", "17:45—17:50"),
        Slot("19:00", "20:25", "19:40—19:45"),
        Slot("20:35", "22:00", "21:15—21:20"),
    )

    fun auditoriesToShow(show602: Boolean): List<String> =
        if (show602) auditories + additionalAuditories else auditories

    fun toMinutes(t: String): Int = timeToMinutes(t)

    fun dayName(date: LocalDate): String = dayNames[date.dayOfWeek.value % 7]

    private fun monday(d: LocalDate): LocalDate = d.with(DayOfWeek.MONDAY)

    /** Номер учебной недели 1..4 (отсчёт от понедельника недели, где 1 сентября). */
    fun weekNumber(date: LocalDate): Int {
        val year = if (date.monthValue >= 9) date.year else date.year - 1
        val startMonday = monday(LocalDate.of(year, 9, 1))
        val diffWeeks = ChronoUnit.WEEKS.between(startMonday, monday(date)).toInt()
        return ((diffWeeks % 4) + 4) % 4 + 1
    }

    /** Индекс текущей/ближайшей пары (как в updateSchedule), -1 для не-сегодня. */
    fun currentSlotIndex(nowMinutes: Int): Int {
        for (i in slots.indices) {
            val s = slots[i]
            if (nowMinutes < s.startMin) return i
            if (nowMinutes in s.startMin..s.endMin) return i
        }
        return slots.lastIndex
    }

    private fun overlaps(start: String, end: String, slot: Slot): Boolean {
        val s = toMinutes(start)
        val e = toMinutes(end)
        return s < slot.endMin && e > slot.startMin
    }

    fun parseDate(s: String?): LocalDate? {
        if (s.isNullOrBlank()) return null
        val p = s.trim().split(".")
        if (p.size != 3) return null
        return try {
            LocalDate.of(p[2].toInt(), p[1].toInt(), p[0].toInt())
        } catch (_: Exception) {
            null
        }
    }

    private val parenRegex = Regex("\\s*\\(.*?\\)\\s*")

    internal fun normFio(s: String?): String = (s ?: "").replace(parenRegex, "").trim().lowercase()

    private fun dateMatches(
        date: LocalDate,
        start: LocalDate?,
        end: LocalDate?,
        single: LocalDate?,
    ): Boolean {
        if (start != null && end != null && !date.isBefore(start) && !date.isAfter(end)) return true
        return single != null && single == date
    }

    private fun signature(i: LessonItem): String = listOf(
        i.startTime, i.endTime, i.subject, i.teacher, i.dateLesson.orEmpty(),
        i.startDate.orEmpty(), i.endDate.orEmpty(), i.groups.sorted().joinToString(","),
        i.note.orEmpty(), i.annSource?.name.orEmpty(),
    ).joinToString("||")

    /** Расписание преподавателя на день (во всех кабинетах), по тем же правилам, что и по кабинетам. */
    fun teacherDay(
        list: List<Lesson>?,
        date: LocalDate,
        showScheduleAnnouncements: Boolean,
    ): List<LessonItem> {
        if (list == null) return emptyList()
        val week = weekNumber(date)
        val dn = dayName(date)
        val out = ArrayList<LessonItem>()
        for (l in list) {
            if (l.day != null && l.day != dn) continue
            val isAnn = l.isAnnouncement
            if (!showScheduleAnnouncements && isAnn) continue
            val weekOk = isAnn || l.weeks.contains(week) ||
                (l.lessonDateParsed != null && l.lessonDateParsed == date)
            if (!weekOk) continue
            if (!dateMatches(date, l.startDateParsed, l.endDateParsed, l.lessonDateParsed)) continue
            out.add(
                LessonItem(
                    subject = if (isAnn) "ОБЪЯВЛЕНИЕ" else (l.subject?.takeIf { it.isNotBlank() } ?: ""),
                    type = l.type,
                    note = l.note?.takeIf { it.isNotBlank() },
                    startDate = l.startDate,
                    endDate = l.endDate,
                    dateLesson = l.dateLesson,
                    weeks = l.weeks,
                    teacher = l.teacher?.fio.orEmpty(),
                    teacherUrlId = l.teacher?.urlId,
                    rank = l.teacher?.rank,
                    groups = l.groups,
                    startTime = l.startTime,
                    endTime = l.endTime,
                    isAnnouncement = isAnn,
                    annSource = if (isAnn) AnnSource.SCHEDULE else null,
                    annId = null,
                    auditories = l.auditories,
                )
            )
        }
        val seen = HashSet<String>()
        return out.filter { seen.add(signature(it) + it.auditories.joinToString("|")) }
            .sortedBy { toMinutes(it.startTime) }
    }

    /**
     * Расписание на день для набора кабинетов (принимает уже отфильтрованные по SQLite-индексу занятия дня).
     */
    fun buildDay(
        trackedLessons: List<Lesson>,
        teacherLookup: TeacherLookup?,
        announcements: List<Announcement>,
        date: LocalDate,
        auditoryList: List<String>,
        showScheduleAnnouncements: Boolean,
    ): DayData {
        val acc = LinkedHashMap<String, Array<MutableList<LessonItem>>>()
        for (a in auditoryList) acc[a] = Array(slots.size) { mutableListOf() }
        val targets = auditoryList.toSet()
        val week = weekNumber(date)

        for (l in trackedLessons) {
            val isAnn = l.isAnnouncement
            if (!showScheduleAnnouncements && isAnn) continue
            val weekOk = isAnn || l.weeks.contains(week) ||
                (l.lessonDateParsed != null && l.lessonDateParsed == date)
            if (!weekOk) continue
            if (!dateMatches(date, l.startDateParsed, l.endDateParsed, l.lessonDateParsed)) continue
            val auds = l.auditories.map { it.trim() }.filter { it in targets }
            if (auds.isEmpty()) continue
            val subjectDisplay = if (isAnn) "ОБЪЯВЛЕНИЕ" else (l.subject?.takeIf { it.isNotBlank() } ?: "")
            val distinctAuds = if (auds.size <= 1) auds else auds.distinct()
            for ((idx, slot) in slots.withIndex()) {
                if (!overlaps(l.startTime, l.endTime, slot)) continue
                for (aud in distinctAuds) {
                    acc[aud]!![idx].add(
                        LessonItem(
                            subject = subjectDisplay,
                            type = l.type,
                            note = l.note?.takeIf { it.isNotBlank() },
                            startDate = l.startDate,
                            endDate = l.endDate,
                            dateLesson = l.dateLesson,
                            weeks = l.weeks,
                            teacher = l.teacher?.fio.orEmpty(),
                            teacherUrlId = l.teacher?.urlId,
                            rank = l.teacher?.rank,
                            groups = l.groups,
                            startTime = l.startTime,
                            endTime = l.endTime,
                            isAnnouncement = isAnn,
                            annSource = if (isAnn) AnnSource.SCHEDULE else null,
                            annId = null,
                        )
                    )
                }
            }
        }

        for (ann in announcements) {
            val auds = ann.auditories.map { it.trim() }.filter { it in targets }
            if (auds.isEmpty()) continue
            val start = ann.startDateParsed
            val end = ann.endDateParsed
            val single = ann.lessonDateParsed
            if (!(dateMatches(date, start, end, single) || (start != null && start == date))) continue
            val endTime = ann.endTime.ifBlank { ann.startTime }
            val t = teacherLookup?.find(ann.teacher)
            val teacherName = ann.teacher?.takeIf { it.isNotBlank() } ?: ""
            val distinctAuds = if (auds.size <= 1) auds else auds.distinct()
            for ((idx, slot) in slots.withIndex()) {
                if (!overlaps(ann.startTime, endTime, slot)) continue
                for (aud in distinctAuds) {
                    acc[aud]!![idx].add(
                        LessonItem(
                            subject = "ОБЪЯВЛЕНИЕ",
                            type = ann.type,
                            note = ann.note?.takeIf { it.isNotBlank() },
                            startDate = ann.startDate,
                            endDate = ann.endDate,
                            dateLesson = ann.dateLesson,
                            weeks = emptyList(),
                            teacher = teacherName,
                            teacherUrlId = t?.urlId,
                            rank = t?.rank,
                            groups = ann.groups,
                            startTime = ann.startTime,
                            endTime = endTime,
                            isAnnouncement = true,
                            annSource = AnnSource.MANUAL,
                            annId = ann.id,
                        )
                    )
                }
            }
        }

        val out = LinkedHashMap<String, List<List<LessonItem>>>()
        for ((aud, perSlot) in acc) {
            out[aud] = perSlot.map { list ->
                val seen = HashSet<String>()
                list.filter { seen.add(signature(it)) }
                    .sortedBy { toMinutes(it.startTime) }
            }
        }
        return out
    }
}
