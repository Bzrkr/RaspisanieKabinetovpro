package com.bzrkr.raspisanie.data

import java.time.Instant
import java.time.LocalDate

/** Преподаватель из списка /employees/all. */
data class Teacher(
    val urlId: String,
    val fio: String,
    val lastName: String?,
    val rank: String?,
    val firstName: String? = null,
    val middleName: String? = null,
    val photoLink: String? = null,
    val degree: String? = null,
) {
    /** Полное ФИО («Ильясова Мария Сергеевна»), вычисляется один раз при создании. */
    val fullName: String = listOfNotNull(lastName, firstName, middleName)
        .filter { it.isNotBlank() }
        .joinToString(" ")
        .ifBlank { fio }

    /** Кэшированное ФИО в нижнем регистре для мгновенного поиска без аллокаций. */
    val fullNameLower: String = fullName.lowercase()
}

/** Даты семестра/сессии преподавателя из ответа API. */
data class TeacherMeta(
    val startDate: String?,
    val endDate: String?,
    val startExamsDate: String?,
    val endExamsDate: String?,
)

/** Сводка для карточки преподавателя. */
data class TeacherInfo(
    val teacher: Teacher,
    val meta: TeacherMeta?,
    val announcementsCount: Int,
    val hasSchedule: Boolean,
    val isLoading: Boolean = false,
)

/**
 * Одна запись расписания преподавателя (занятие, экзамен или объявление из расписания).
 * Поля соответствуют JSON API iis.bsuir.by.
 */
data class Lesson(
    val subject: String?,
    val subjectFullName: String?,
    val type: String?,
    val note: String?,
    val startDate: String?,
    val endDate: String?,
    val dateLesson: String?,
    val startDateParsed: LocalDate?,
    val endDateParsed: LocalDate?,
    val lessonDateParsed: LocalDate?,
    val weeks: List<Int>,
    val startTime: String,
    val endTime: String,
    val auditories: List<String>,
    val groups: List<String>,
    val announcementFlag: Boolean,
    val teacher: Teacher?,
    /** Название дня недели ("Понедельник"…); null для экзаменов. */
    val day: String? = null,
) {
    /** Как в оригинале: явный флаг ИЛИ (нет предмета и есть непустая заметка). */
    val isAnnouncement: Boolean
        get() = announcementFlag || (subject == null && subjectFullName == null && !note.isNullOrBlank())
}

/** Лёгкая сводка в памяти — сами занятия читаются по индексу из SQLite. */
class ScheduleSummary(
    val generatedAt: Instant?,
    val teachers: List<Teacher>,
    val teachersByUrlId: Map<String, Teacher>,
)

/** Объявление из announcement.json (формат тот же, что и в веб-версии). */
data class Announcement(
    val id: String,
    val auditories: List<String>,
    val note: String?,
    val startTime: String,
    val endTime: String,
    val startDate: String?,
    val endDate: String?,
    val dateLesson: String?,
    val type: String?,
    val groups: List<String>,
    val teacher: String?,
) {
    val startDateParsed: LocalDate? = Engine.parseDate(startDate)
    val endDateParsed: LocalDate? = Engine.parseDate(endDate)
    val lessonDateParsed: LocalDate? = Engine.parseDate(dateLesson)

    /** Ключ для дедупликации (как в веб-версии: время, дата, аудитории, заметка). */
    val dedupeKey: String
        get() = listOf(startTime, startDate.orEmpty(), auditories.joinToString("|"), note.orEmpty()).joinToString("#")
}

enum class AnnSource { SCHEDULE, MANUAL }

/** Готовый к показу элемент в ячейке «кабинет × пара». */
data class LessonItem(
    val subject: String,
    val type: String?,
    val note: String?,
    val startDate: String?,
    val endDate: String?,
    val dateLesson: String?,
    val weeks: List<Int>,
    val teacher: String,
    val teacherUrlId: String?,
    val rank: String?,
    val groups: List<String>,
    val startTime: String,
    val endTime: String,
    val isAnnouncement: Boolean,
    val annSource: AnnSource?,
    val annId: String?,
    val auditories: List<String> = emptyList(),
)

/** Расписание дня: кабинет -> список (по индексам пар) списков элементов. */
typealias DayData = Map<String, List<List<LessonItem>>>
