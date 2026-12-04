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
    /** Полное ФИО («Ильясова Мария Сергеевна»), если есть части имени; иначе краткое. */
    val fullName: String
        get() = listOfNotNull(lastName, firstName, middleName).filter { it.isNotBlank() }
            .joinToString(" ").ifBlank { fio }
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

/** Данные выгрузки schedules.json в удобном для запросов виде. */
class ScheduleData(
    val generatedAt: Instant?,
    val teachers: List<Teacher>,
    /** Занятия, сгруппированные по названию дня недели ("Понедельник", ...). */
    val byDay: Map<String, List<Lesson>>,
    /** Экзамены/консультации (в API это плоский массив, не привязанный к дню недели). */
    val exams: List<Lesson>,
    /** Все занятия (в любых кабинетах) преподавателей, которые ведут пары в отслеживаемых кабинетах. */
    val teacherLessons: Map<String, List<Lesson>> = emptyMap(),
    val teacherMeta: Map<String, TeacherMeta> = emptyMap(),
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
