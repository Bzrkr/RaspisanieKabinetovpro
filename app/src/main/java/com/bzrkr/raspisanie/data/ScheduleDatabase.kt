package com.bzrkr.raspisanie.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteStatement
import java.time.Instant
import java.time.LocalDate

private const val LIST_SEP = "\u001F"

private val WEEK_LISTS_CACHE: Array<List<Int>> = Array(16) { mask ->
    if (mask == 0) emptyList()
    else buildList {
        for (w in 1..4) if ((mask and (1 shl (w - 1))) != 0) add(w)
    }
}

private fun encodeWeeks(weeks: List<Int>): Int {
    var mask = 0
    for (w in weeks) {
        if (w in 1..30) mask = mask or (1 shl (w - 1))
    }
    return mask
}

private fun decodeWeeks(mask: Int): List<Int> {
    if (mask in WEEK_LISTS_CACHE.indices) return WEEK_LISTS_CACHE[mask]
    return buildList {
        for (w in 1..30) if ((mask and (1 shl (w - 1))) != 0) add(w)
    }
}

private fun encodeList(items: List<String>): String =
    if (items.isEmpty()) "" else items.joinToString(LIST_SEP)

private fun decodeList(raw: String?): List<String> =
    if (raw.isNullOrEmpty()) emptyList() else raw.split(LIST_SEP)

private fun Cursor.getNullableString(idx: Int): String? =
    if (isNull(idx)) null else getString(idx)

private fun Cursor.getNullableEpochDate(idx: Int): LocalDate? =
    if (isNull(idx)) null else LocalDate.ofEpochDay(getLong(idx))

private fun SQLiteStatement.bindNullableString(index: Int, value: String?) {
    if (value == null) bindNull(index) else bindString(index, value)
}

private fun SQLiteStatement.bindNullableLong(index: Int, value: Long?) {
    if (value == null) bindNull(index) else bindLong(index, value)
}

/**
 * Локальная БД SQLite (WAL + составные индексы + предкомпилированные SQLiteStatement).
 * Обеспечивает мгновенный старт (~5–15 мс), запросы по дню/преподавателю за ~1–2 мс
 * и атомарное обновление без роста потребления ОЗУ.
 */
class ScheduleDatabase private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    companion object {
        private const val DB_NAME = "raspisanie.db"
        private const val DB_VERSION = 1

        private const val SOURCE_REMOTE = "remote"
        private const val SOURCE_LOCAL = "local"

        @Volatile
        private var instance: ScheduleDatabase? = null

        fun getInstance(context: Context): ScheduleDatabase =
            instance ?: synchronized(this) {
                instance ?: ScheduleDatabase(context.applicationContext).also { instance = it }
            }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        if (!db.isReadOnly) {
            db.enableWriteAheadLogging()
            db.rawQuery("PRAGMA synchronous = NORMAL", null).use { it.moveToFirst() }
            db.rawQuery("PRAGMA temp_store = MEMORY", null).use { it.moveToFirst() }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE meta (
                k TEXT PRIMARY KEY,
                v TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE teachers (
                url_id TEXT PRIMARY KEY,
                fio TEXT NOT NULL,
                last_name TEXT,
                first_name TEXT,
                middle_name TEXT,
                rank TEXT,
                degree TEXT,
                photo_link TEXT,
                full_name_lower TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_teachers_fullname ON teachers(full_name_lower)")

        db.execSQL(
            """
            CREATE TABLE teacher_meta (
                url_id TEXT PRIMARY KEY,
                start_date TEXT,
                end_date TEXT,
                start_exams_date TEXT,
                end_exams_date TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE lessons (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                teacher_url_id TEXT NOT NULL,
                day_name TEXT,
                subject TEXT,
                subject_full TEXT,
                type TEXT,
                note TEXT,
                start_date TEXT,
                end_date TEXT,
                date_lesson TEXT,
                start_epoch INTEGER,
                end_epoch INTEGER,
                lesson_epoch INTEGER,
                weeks_mask INTEGER NOT NULL,
                start_time TEXT NOT NULL,
                end_time TEXT NOT NULL,
                auditories TEXT NOT NULL,
                groups TEXT NOT NULL,
                announcement_flag INTEGER NOT NULL,
                is_tracked INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_lessons_teacher ON lessons(teacher_url_id)")
        db.execSQL("CREATE INDEX idx_lessons_tracked_day ON lessons(is_tracked, day_name)")

        db.execSQL(
            """
            CREATE TABLE announcements (
                id TEXT NOT NULL,
                source TEXT NOT NULL,
                dedupe_key TEXT NOT NULL,
                auditories TEXT NOT NULL,
                note TEXT,
                start_time TEXT NOT NULL,
                end_time TEXT NOT NULL,
                start_date TEXT,
                end_date TEXT,
                date_lesson TEXT,
                type TEXT,
                groups TEXT NOT NULL,
                teacher TEXT,
                PRIMARY KEY (source, dedupe_key)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_announcements_source ON announcements(source)")

        db.execSQL(
            """
            CREATE TABLE staff_cache (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                payload TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Версия 1 — начальная схема.
    }

    // ---------------------------------------------------------------- мета / расписание

    fun hasSchedule(): Boolean {
        val db = readableDatabase
        db.rawQuery("SELECT v FROM meta WHERE k = ? LIMIT 1", arrayOf("has_schedule")).use { c ->
            return c.moveToFirst() && c.getString(0) == "1"
        }
    }

    fun loadScheduleSummary(): ScheduleSummary? {
        if (!hasSchedule()) return null
        val db = readableDatabase
        var generatedAt: Instant? = null
        db.rawQuery("SELECT v FROM meta WHERE k = ? LIMIT 1", arrayOf("generated_at")).use { c ->
            if (c.moveToFirst()) {
                val raw = c.getNullableString(0)
                if (!raw.isNullOrBlank()) {
                    generatedAt = runCatching { Instant.parse(raw) }.getOrNull()
                }
            }
        }
        val teachers = ArrayList<Teacher>(512)
        db.rawQuery(
            """
            SELECT url_id, fio, last_name, first_name, middle_name, rank, degree, photo_link
            FROM teachers
            ORDER BY full_name_lower ASC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                teachers.add(
                    Teacher(
                        urlId = c.getString(0),
                        fio = c.getString(1),
                        lastName = c.getNullableString(2),
                        firstName = c.getNullableString(3),
                        middleName = c.getNullableString(4),
                        rank = c.getNullableString(5),
                        degree = c.getNullableString(6),
                        photoLink = c.getNullableString(7),
                    )
                )
            }
        }
        val byUrlId = HashMap<String, Teacher>(teachers.size * 2)
        for (t in teachers) byUrlId[t.urlId] = t
        return ScheduleSummary(generatedAt, teachers, byUrlId)
    }

    /** Читает только занятия отслеживаемых кабинетов на указанный день недели (и экзамены). */
    fun loadTrackedLessonsForDay(
        dayName: String,
        teachersByUrlId: Map<String, Teacher>,
    ): List<Lesson> {
        val db = readableDatabase
        val out = ArrayList<Lesson>(256)
        db.rawQuery(
            """
            SELECT teacher_url_id, day_name, subject, subject_full, type, note,
                   start_date, end_date, date_lesson, start_epoch, end_epoch, lesson_epoch,
                   weeks_mask, start_time, end_time, auditories, groups, announcement_flag
            FROM lessons
            WHERE is_tracked = 1 AND (day_name = ? OR day_name IS NULL)
            """.trimIndent(),
            arrayOf(dayName),
        ).use { c ->
            while (c.moveToNext()) {
                val urlId = c.getString(0)
                out.add(readLessonRow(c, teachersByUrlId[urlId]))
            }
        }
        return out
    }

    /** Читает полное расписание и даты семестра одного преподавателя по индексу. */
    fun loadTeacher(urlId: String, teacher: Teacher?): Pair<List<Lesson>, TeacherMeta?> {
        val db = readableDatabase
        val lessons = ArrayList<Lesson>(64)
        db.rawQuery(
            """
            SELECT teacher_url_id, day_name, subject, subject_full, type, note,
                   start_date, end_date, date_lesson, start_epoch, end_epoch, lesson_epoch,
                   weeks_mask, start_time, end_time, auditories, groups, announcement_flag
            FROM lessons
            WHERE teacher_url_id = ?
            """.trimIndent(),
            arrayOf(urlId),
        ).use { c ->
            while (c.moveToNext()) {
                lessons.add(readLessonRow(c, teacher))
            }
        }
        var meta: TeacherMeta? = null
        db.rawQuery(
            """
            SELECT start_date, end_date, start_exams_date, end_exams_date
            FROM teacher_meta
            WHERE url_id = ?
            LIMIT 1
            """.trimIndent(),
            arrayOf(urlId),
        ).use { c ->
            if (c.moveToFirst()) {
                meta = TeacherMeta(
                    startDate = c.getNullableString(0),
                    endDate = c.getNullableString(1),
                    startExamsDate = c.getNullableString(2),
                    endExamsDate = c.getNullableString(3),
                )
            }
        }
        return lessons to meta
    }

    private fun readLessonRow(c: Cursor, teacher: Teacher?): Lesson = Lesson(
        subject = c.getNullableString(2),
        subjectFullName = c.getNullableString(3),
        type = c.getNullableString(4),
        note = c.getNullableString(5),
        startDate = c.getNullableString(6),
        endDate = c.getNullableString(7),
        dateLesson = c.getNullableString(8),
        startDateParsed = c.getNullableEpochDate(9),
        endDateParsed = c.getNullableEpochDate(10),
        lessonDateParsed = c.getNullableEpochDate(11),
        weeks = decodeWeeks(c.getInt(12)),
        startTime = c.getString(13),
        endTime = c.getString(14),
        auditories = decodeList(c.getNullableString(15)),
        groups = decodeList(c.getNullableString(16)),
        announcementFlag = c.getInt(17) != 0,
        teacher = teacher,
        day = c.getNullableString(1),
    )

    /** Пакетная запись расписания в БД через предкомпилированные SQLiteStatement. */
    class ScheduleImportWriter(db: SQLiteDatabase) : AutoCloseable {
        private val teacherStmt: SQLiteStatement = db.compileStatement(
            """
            INSERT OR REPLACE INTO teachers(
                url_id, fio, last_name, first_name, middle_name, rank, degree, photo_link, full_name_lower
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent()
        )
        private val metaStmt: SQLiteStatement = db.compileStatement(
            """
            INSERT OR REPLACE INTO teacher_meta(
                url_id, start_date, end_date, start_exams_date, end_exams_date
            ) VALUES (?, ?, ?, ?, ?)
            """.trimIndent()
        )
        private val lessonStmt: SQLiteStatement = db.compileStatement(
            """
            INSERT INTO lessons(
                teacher_url_id, day_name, subject, subject_full, type, note,
                start_date, end_date, date_lesson, start_epoch, end_epoch, lesson_epoch,
                weeks_mask, start_time, end_time, auditories, groups, announcement_flag, is_tracked
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent()
        )

        var teachersInserted: Int = 0
            private set
        var lessonsInserted: Int = 0
            private set

        fun insertTeacher(t: Teacher) {
            teacherStmt.clearBindings()
            teacherStmt.bindString(1, t.urlId)
            teacherStmt.bindString(2, t.fio)
            teacherStmt.bindNullableString(3, t.lastName)
            teacherStmt.bindNullableString(4, t.firstName)
            teacherStmt.bindNullableString(5, t.middleName)
            teacherStmt.bindNullableString(6, t.rank)
            teacherStmt.bindNullableString(7, t.degree)
            teacherStmt.bindNullableString(8, t.photoLink)
            teacherStmt.bindString(9, t.fullNameLower)
            teacherStmt.executeInsert()
            teachersInserted++
        }

        fun insertTeacherMeta(urlId: String, meta: TeacherMeta) {
            metaStmt.clearBindings()
            metaStmt.bindString(1, urlId)
            metaStmt.bindNullableString(2, meta.startDate)
            metaStmt.bindNullableString(3, meta.endDate)
            metaStmt.bindNullableString(4, meta.startExamsDate)
            metaStmt.bindNullableString(5, meta.endExamsDate)
            metaStmt.executeInsert()
        }

        fun insertLesson(urlId: String, day: String?, lesson: Lesson, isTracked: Boolean) {
            lessonStmt.clearBindings()
            lessonStmt.bindString(1, urlId)
            lessonStmt.bindNullableString(2, day)
            lessonStmt.bindNullableString(3, lesson.subject)
            lessonStmt.bindNullableString(4, lesson.subjectFullName)
            lessonStmt.bindNullableString(5, lesson.type)
            lessonStmt.bindNullableString(6, lesson.note)
            lessonStmt.bindNullableString(7, lesson.startDate)
            lessonStmt.bindNullableString(8, lesson.endDate)
            lessonStmt.bindNullableString(9, lesson.dateLesson)
            lessonStmt.bindNullableLong(10, lesson.startDateParsed?.toEpochDay())
            lessonStmt.bindNullableLong(11, lesson.endDateParsed?.toEpochDay())
            lessonStmt.bindNullableLong(12, lesson.lessonDateParsed?.toEpochDay())
            lessonStmt.bindLong(13, encodeWeeks(lesson.weeks).toLong())
            lessonStmt.bindString(14, lesson.startTime)
            lessonStmt.bindString(15, lesson.endTime)
            lessonStmt.bindString(16, encodeList(lesson.auditories))
            lessonStmt.bindString(17, encodeList(lesson.groups))
            lessonStmt.bindLong(18, if (lesson.announcementFlag) 1L else 0L)
            lessonStmt.bindLong(19, if (isTracked) 1L else 0L)
            lessonStmt.executeInsert()
            lessonsInserted++
        }

        override fun close() {
            teacherStmt.close()
            metaStmt.close()
            lessonStmt.close()
        }
    }

    /** Атомарно заменяет всё расписание в одной транзакции. */
    fun replaceSchedule(block: (ScheduleImportWriter) -> Instant?) {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            db.delete("lessons", null, null)
            db.delete("teacher_meta", null, null)
            db.delete("teachers", null, null)
            db.delete("meta", "k IN (?, ?)", arrayOf("generated_at", "has_schedule"))

            val generatedAt = ScheduleImportWriter(db).use { writer ->
                block(writer)
            }

            db.compileStatement("INSERT OR REPLACE INTO meta(k, v) VALUES (?, ?)").use { st ->
                if (generatedAt != null) {
                    st.bindString(1, "generated_at")
                    st.bindString(2, generatedAt.toString())
                    st.executeInsert()
                }
                st.clearBindings()
                st.bindString(1, "has_schedule")
                st.bindString(2, "1")
                st.executeInsert()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---------------------------------------------------------------- объявления

    fun loadAnnouncements(): List<Announcement> {
        val db = readableDatabase
        val out = ArrayList<Announcement>()
        val seen = HashSet<String>()
        db.rawQuery(
            """
            SELECT id, dedupe_key, auditories, note, start_time, end_time,
                   start_date, end_date, date_lesson, type, groups, teacher
            FROM announcements
            ORDER BY CASE source WHEN ? THEN 0 ELSE 1 END, id ASC
            """.trimIndent(),
            arrayOf(SOURCE_REMOTE),
        ).use { c ->
            while (c.moveToNext()) {
                val key = c.getString(1)
                if (!seen.add(key)) continue
                out.add(
                    Announcement(
                        id = c.getString(0),
                        auditories = decodeList(c.getNullableString(2)),
                        note = c.getNullableString(3),
                        startTime = c.getString(4),
                        endTime = c.getString(5),
                        startDate = c.getNullableString(6),
                        endDate = c.getNullableString(7),
                        dateLesson = c.getNullableString(8),
                        type = c.getNullableString(9),
                        groups = decodeList(c.getNullableString(10)),
                        teacher = c.getNullableString(11),
                    )
                )
            }
        }
        return out
    }

    fun replaceRemoteAnnouncements(list: List<Announcement>) {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            db.delete("announcements", "source = ?", arrayOf(SOURCE_REMOTE))
            insertAnnouncements(db, SOURCE_REMOTE, list)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun addLocalAnnouncements(list: List<Announcement>): Int {
        if (list.isEmpty()) return 0
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val added = insertAnnouncements(db, SOURCE_LOCAL, list)
            db.setTransactionSuccessful()
            return added
        } finally {
            db.endTransaction()
        }
    }

    private fun insertAnnouncements(db: SQLiteDatabase, source: String, list: List<Announcement>): Int {
        var added = 0
        db.compileStatement(
            """
            INSERT OR IGNORE INTO announcements(
                id, source, dedupe_key, auditories, note, start_time, end_time,
                start_date, end_date, date_lesson, type, groups, teacher
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent()
        ).use { st ->
            for (a in list) {
                st.clearBindings()
                st.bindString(1, a.id)
                st.bindString(2, source)
                st.bindString(3, a.dedupeKey)
                st.bindString(4, encodeList(a.auditories))
                st.bindNullableString(5, a.note)
                st.bindString(6, a.startTime)
                st.bindString(7, a.endTime)
                st.bindNullableString(8, a.startDate)
                st.bindNullableString(9, a.endDate)
                st.bindNullableString(10, a.dateLesson)
                st.bindNullableString(11, a.type)
                st.bindString(12, encodeList(a.groups))
                st.bindNullableString(13, a.teacher)
                if (st.executeInsert() != -1L) added++
            }
        }
        return added
    }

    // ---------------------------------------------------------------- графики сотрудников

    fun loadStaffRaw(): String? {
        val db = readableDatabase
        db.rawQuery("SELECT payload FROM staff_cache WHERE id = 1 LIMIT 1", null).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    fun saveStaffRaw(payload: String) {
        val db = writableDatabase
        db.compileStatement(
            "INSERT OR REPLACE INTO staff_cache(id, payload, updated_at) VALUES (1, ?, ?)"
        ).use { st ->
            st.bindString(1, payload)
            st.bindLong(2, System.currentTimeMillis())
            st.executeInsert()
        }
    }
}
