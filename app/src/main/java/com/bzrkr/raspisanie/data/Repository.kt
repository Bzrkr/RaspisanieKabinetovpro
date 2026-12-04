package com.bzrkr.raspisanie.data

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStreamReader
import java.io.Reader
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.util.UUID

/**
 * Хранение данных в локальной БД SQLite (raspisanie.db) и загрузка обновлений.
 * При первом запуске после обновления автоматически переносит старые JSON-файлы в SQLite.
 */
class Repository(context: Context) {

    companion object {
        const val GITHUB_RAW = "https://raw.githubusercontent.com/Bzrkr/raspisanieoffline/main"
        const val SCHEDULES_URL = "$GITHUB_RAW/schedules.json"
        const val ANNOUNCEMENT_URL = "$GITHUB_RAW/announcement.json"
        const val API_EMPLOYEES = "https://iis.bsuir.by/api/v1/employees/all"
        const val API_SCHEDULE = "https://iis.bsuir.by/api/v1/employees/schedule/"

        private const val MAX_SCHEDULE_BYTES = 50L * 1024 * 1024
        private const val MAX_SMALL_BYTES = 5L * 1024 * 1024
    }

    private val appContext = context.applicationContext
    private val db = ScheduleDatabase.getInstance(appContext)
    private val dir: File = appContext.filesDir
    private val legacyScheduleFile = File(dir, "schedules.json")
    private val legacyRemoteAnnFile = File(dir, "announcement.json")
    private val legacyLocalAnnFile = File(dir, "announcement_local.json")
    private val prefs = appContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Кабинеты, которые показывает приложение (для индекса is_tracked в SQLite). */
    private val keptAuditories: Set<String> = (Engine.auditories + Engine.additionalAuditories).toSet()

    // ---------------------------------------------------------------- настройки

    /** Фильтр кабинетов: ALL / FREE / BUSY. */
    var roomFilter: String
        get() = prefs.getString("roomFilter", "ALL") ?: "ALL"
        set(v) = prefs.edit().putString("roomFilter", v).apply()

    /** Последний открытый во вкладке «Преподаватели». */
    var lastTeacherId: String?
        get() = prefs.getString("lastTeacherId", null)
        set(v) = prefs.edit().putString("lastTeacherId", v).apply()

    var showScheduleAnnouncements: Boolean
        get() = prefs.getBoolean("showScheduleAnn", true)
        set(v) = prefs.edit().putBoolean("showScheduleAnn", v).apply()

    var show602: Boolean
        get() = prefs.getBoolean("show602", false)
        set(v) = prefs.edit().putBoolean("show602", v).apply()

    // ---------------------------------------------------------------- расписание (SQLite)

    suspend fun loadScheduleSummary(onStage: (String) -> Unit = {}): ScheduleSummary? =
        withContext(Dispatchers.IO) {
            if (!db.hasSchedule() && legacyScheduleFile.exists() && legacyScheduleFile.length() > 0) {
                onStage("Переношу расписание в базу данных…")
                val text = legacyScheduleFile.readText(Charsets.UTF_8)
                importScheduleText(text, onStage)
                legacyScheduleFile.delete()
            }
            db.loadScheduleSummary()
        }

    suspend fun loadTrackedLessonsForDay(
        dayName: String,
        teachersByUrlId: Map<String, Teacher>,
    ): List<Lesson> = withContext(Dispatchers.IO) {
        db.loadTrackedLessonsForDay(dayName, teachersByUrlId)
    }

    suspend fun loadTeacher(
        urlId: String,
        teacher: Teacher?,
    ): Pair<List<Lesson>, TeacherMeta?> = withContext(Dispatchers.IO) {
        db.loadTeacher(urlId, teacher)
    }

    /** Скачивает готовый schedules.json из GitHub и атомарно записывает в SQLite. */
    suspend fun downloadScheduleFromGitHub(
        onStage: (String) -> Unit = {},
        onBytes: (done: Long, total: Long) -> Unit = { _, _ -> },
    ): ScheduleSummary = withContext(Dispatchers.IO) {
        val summary = importScheduleText(
            httpGet("$SCHEDULES_URL?t=${System.currentTimeMillis()}", onBytes, MAX_SCHEDULE_BYTES),
            onStage,
        )
        legacyScheduleFile.delete()
        summary
    }

    /**
     * Выгружает расписания всех преподавателей напрямую из iis.bsuir.by
     * во временный файл, затем потоково и атомарно импортирует в SQLite.
     */
    suspend fun downloadScheduleFromApi(onProgress: (done: Int, total: Int) -> Unit): ScheduleSummary =
        coroutineScope {
            val teachersText = withContext(Dispatchers.IO) {
                httpGet(API_EMPLOYEES, maxBytes = MAX_SMALL_BYTES)
            }
            val teachers = JSONArray(teachersText)
            val total = teachers.length()
            onProgress(0, total)
            val tmp = File(dir, "schedules_api.tmp")
            val emptySchedule = "{\"schedules\":{},\"previousSchedules\":{}}"
            val lock = Any()
            var done = 0
            var succeeded = 0
            var first = true
            val gate = Semaphore(10)
            try {
                tmp.bufferedWriter(Charsets.UTF_8).use { writer ->
                    writer.write("{\"generatedAt\":\"${Instant.now()}\",\"teachers\":")
                    writer.write(teachersText)
                    writer.write(",\"teacherSchedules\":{")
                    val jobs = (0 until total).map { i ->
                        val urlId = teachers.getJSONObject(i).optString("urlId").trim()
                        async(Dispatchers.IO) {
                            gate.withPermit {
                                var ok = false
                                val raw = if (urlId.isEmpty()) {
                                    emptySchedule
                                } else {
                                    try {
                                        val body = httpGet(
                                            API_SCHEDULE + URLEncoder.encode(urlId, "UTF-8"),
                                            maxBytes = MAX_SMALL_BYTES,
                                        ).trim()
                                        if (body.startsWith("{") && runCatching { JSONObject(body) }.isSuccess) {
                                            ok = true
                                            body
                                        } else {
                                            emptySchedule
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        emptySchedule
                                    }
                                }
                                val d = synchronized(lock) {
                                    if (ok) succeeded++
                                    if (urlId.isNotEmpty()) {
                                        if (!first) writer.write(",")
                                        first = false
                                        writer.write(JSONObject.quote(urlId))
                                        writer.write(":")
                                        writer.write(raw)
                                    }
                                    ++done
                                }
                                onProgress(d, total)
                            }
                        }
                    }
                    jobs.forEach { it.await() }
                    writer.write("}}")
                }
                if (total > 0 && succeeded == 0) {
                    throw IOException("Не удалось загрузить расписания с сервера")
                }
                withContext(Dispatchers.IO) {
                    BufferedReader(InputStreamReader(FileInputStream(tmp), Charsets.UTF_8), 64 * 1024).use { reader ->
                        importScheduleReader(reader)
                    }
                    legacyScheduleFile.delete()
                    db.loadScheduleSummary() ?: error("Не удалось сохранить расписание в базу данных")
                }
            } finally {
                tmp.delete()
            }
        }

    // ---------------------------------------------------------------- потоковый импорт JSON → SQLite

    private fun unwrap(text: String): JSONObject {
        var o = JSONObject(text)
        if (Crypto.isEncrypted(o)) o = JSONObject(Crypto.decrypt(o))
        return o
    }

    private fun decryptIfNeeded(text: String, onStage: (String) -> Unit = {}): String {
        if (!text.take(400).contains("\"__encrypted\"")) return text
        onStage("Расшифровываю данные…")
        val w = JSONObject(text)
        return if (Crypto.isEncrypted(w)) Crypto.decrypt(w) else text
    }

    private fun importScheduleText(text: String, onStage: (String) -> Unit = {}): ScheduleSummary {
        val t0 = System.currentTimeMillis()
        val plain = decryptIfNeeded(text, onStage)
        Log.i("Raspisanie", "decrypt done: ${System.currentTimeMillis() - t0} ms, ${plain.length} chars")
        onStage("Сохраняю в базу данных…")
        StringReader(plain).use { reader ->
            importScheduleReader(reader)
        }
        Log.i("Raspisanie", "SQLite import done: ${System.currentTimeMillis() - t0} ms")
        return db.loadScheduleSummary() ?: error("Не удалось прочитать импортированное расписание")
    }

    private fun importScheduleReader(reader: Reader) {
        db.replaceSchedule { writer ->
            var generated: String? = null
            JsonReader(reader).use { r ->
                r.beginObject()
                while (r.hasNext()) {
                    when (r.nextName()) {
                        "generatedAt" -> generated = r.strOrNull()
                        "teachers" -> r.readTeachersToDb(writer)
                        "teacherSchedules" -> {
                            if (r.peek() != JsonToken.BEGIN_OBJECT) {
                                r.skipValue()
                                continue
                            }
                            r.beginObject()
                            while (r.hasNext()) {
                                val urlId = r.nextName()
                                r.readTeacherScheduleToDb(urlId, writer)
                            }
                            r.endObject()
                        }
                        else -> r.skipValue()
                    }
                }
                r.endObject()
            }
            if (writer.teachersInserted == 0) {
                throw IllegalArgumentException("Файл не содержит списка преподавателей")
            }
            generated?.let { runCatching { Instant.parse(it) }.getOrNull() }
        }
    }

    private fun JsonReader.strOrNull(): String? = when (peek()) {
        JsonToken.STRING, JsonToken.NUMBER -> nextString()
        else -> { skipValue(); null }
    }

    private fun JsonReader.stringList(): List<String> {
        if (peek() != JsonToken.BEGIN_ARRAY) { skipValue(); return emptyList() }
        val out = ArrayList<String>()
        beginArray()
        while (hasNext()) strOrNull()?.trim()?.let { out.add(it) }
        endArray()
        return out
    }

    private fun JsonReader.groupNames(): List<String> {
        if (peek() != JsonToken.BEGIN_ARRAY) { skipValue(); return emptyList() }
        val out = ArrayList<String>()
        beginArray()
        while (hasNext()) {
            if (peek() == JsonToken.BEGIN_OBJECT) {
                beginObject()
                while (hasNext()) {
                    if (nextName() == "name") strOrNull()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
                    else skipValue()
                }
                endObject()
            } else skipValue()
        }
        endArray()
        return out
    }

    private fun JsonReader.readLesson(): Lesson? {
        if (peek() != JsonToken.BEGIN_OBJECT) { skipValue(); return null }
        var subject: String? = null
        var subjectFull: String? = null
        var type: String? = null
        var note: String? = null
        var sd: String? = null
        var ed: String? = null
        var dl: String? = null
        var st: String? = null
        var en: String? = null
        var weeks: List<Int> = emptyList()
        var auds: List<String> = emptyList()
        var groups: List<String> = emptyList()
        var ann = false
        beginObject()
        while (hasNext()) {
            when (nextName()) {
                "subject" -> subject = strOrNull()
                "subjectFullName" -> subjectFull = strOrNull()
                "lessonTypeAbbrev" -> type = strOrNull()
                "note" -> note = strOrNull()
                "startLessonDate" -> sd = strOrNull()
                "endLessonDate" -> ed = strOrNull()
                "dateLesson" -> dl = strOrNull()
                "startLessonTime" -> st = strOrNull()
                "endLessonTime" -> en = strOrNull()
                "weekNumber" -> weeks = stringList().mapNotNull { it.toIntOrNull() }.filter { it > 0 }
                "auditories" -> auds = stringList()
                "studentGroups" -> groups = groupNames()
                "announcement" -> if (peek() == JsonToken.BOOLEAN) ann = nextBoolean() else skipValue()
                else -> skipValue()
            }
        }
        endObject()
        if (st == null || en == null) return null
        if (runCatching { timeToMinutes(st); timeToMinutes(en) }.isFailure) return null
        return Lesson(
            subject = subject,
            subjectFullName = subjectFull,
            type = type,
            note = note,
            startDate = sd,
            endDate = ed,
            dateLesson = dl?.takeIf { it.isNotBlank() },
            startDateParsed = Engine.parseDate(sd),
            endDateParsed = Engine.parseDate(ed),
            lessonDateParsed = Engine.parseDate(dl),
            weeks = weeks,
            startTime = st,
            endTime = en,
            auditories = auds,
            groups = groups,
            announcementFlag = ann,
            teacher = null,
        )
    }

    private fun JsonReader.readTeachersToDb(writer: ScheduleDatabase.ScheduleImportWriter) {
        if (peek() != JsonToken.BEGIN_ARRAY) { skipValue(); return }
        beginArray()
        while (hasNext()) {
            if (peek() != JsonToken.BEGIN_OBJECT) { skipValue(); continue }
            var urlId: String? = null
            var fio: String? = null
            var last: String? = null
            var first: String? = null
            var middle: String? = null
            var rank: String? = null
            var degree: String? = null
            var degreeAbbrev: String? = null
            var photo: String? = null
            beginObject()
            while (hasNext()) {
                when (nextName()) {
                    "urlId" -> urlId = strOrNull()
                    "fio" -> fio = strOrNull()
                    "lastName" -> last = strOrNull()
                    "firstName" -> first = strOrNull()
                    "middleName" -> middle = strOrNull()
                    "rank" -> rank = strOrNull()
                    "degree" -> degree = strOrNull()
                    "degreeAbbrev" -> degreeAbbrev = strOrNull()
                    "photoLink" -> photo = strOrNull()
                    else -> skipValue()
                }
            }
            endObject()
            if (urlId != null) {
                writer.insertTeacher(
                    Teacher(
                        urlId = urlId,
                        fio = fio ?: urlId,
                        lastName = last,
                        rank = rank?.takeIf { it.isNotBlank() } ?: degreeAbbrev,
                        firstName = first,
                        middleName = middle,
                        photoLink = photo?.takeIf { it.isNotBlank() },
                        degree = degree?.takeIf { it.isNotBlank() },
                    )
                )
            }
        }
        endArray()
    }

    private fun JsonReader.readTeacherScheduleToDb(
        urlId: String,
        writer: ScheduleDatabase.ScheduleImportWriter,
    ) {
        if (peek() != JsonToken.BEGIN_OBJECT) { skipValue(); return }
        var sd: String? = null
        var ed: String? = null
        var sx: String? = null
        var exEnd: String? = null
        var anyLesson = false
        beginObject()
        while (hasNext()) {
            when (nextName()) {
                "startDate" -> sd = strOrNull()
                "endDate" -> ed = strOrNull()
                "startExamsDate" -> sx = strOrNull()
                "endExamsDate" -> exEnd = strOrNull()
                "schedules", "previousSchedules" -> {
                    if (peek() != JsonToken.BEGIN_OBJECT) { skipValue(); continue }
                    beginObject()
                    while (hasNext()) {
                        val day = nextName()
                        if (peek() != JsonToken.BEGIN_ARRAY) { skipValue(); continue }
                        beginArray()
                        while (hasNext()) {
                            readLesson()?.let { lesson ->
                                anyLesson = true
                                val tracked = lesson.auditories.any { it in keptAuditories }
                                writer.insertLesson(urlId, day, lesson, tracked)
                            }
                        }
                        endArray()
                    }
                    endObject()
                }
                "exams" -> {
                    if (peek() != JsonToken.BEGIN_ARRAY) { skipValue(); continue }
                    beginArray()
                    while (hasNext()) {
                        readLesson()?.let { lesson ->
                            anyLesson = true
                            val tracked = lesson.auditories.any { it in keptAuditories }
                            writer.insertLesson(urlId, null, lesson, tracked)
                        }
                    }
                    endArray()
                }
                else -> skipValue()
            }
        }
        endObject()
        if (anyLesson || sd != null || ed != null || sx != null || exEnd != null) {
            writer.insertTeacherMeta(urlId, TeacherMeta(sd, ed, sx, exEnd))
        }
    }

    // ---------------------------------------------------------------- объявления (SQLite)

    suspend fun loadAnnouncements(): List<Announcement> = withContext(Dispatchers.IO) {
        migrateLegacyAnnouncementsIfNeeded()
        db.loadAnnouncements()
    }

    private fun migrateLegacyAnnouncementsIfNeeded() {
        if (legacyRemoteAnnFile.exists()) {
            runCatching {
                val list = parseAnnouncements(legacyRemoteAnnFile.readText(Charsets.UTF_8))
                db.replaceRemoteAnnouncements(list)
            }
            legacyRemoteAnnFile.delete()
        }
        if (legacyLocalAnnFile.exists()) {
            runCatching {
                val list = parseAnnouncements(legacyLocalAnnFile.readText(Charsets.UTF_8))
                db.addLocalAnnouncements(list)
            }
            legacyLocalAnnFile.delete()
        }
    }

    /** Скачивает announcement.json из GitHub и заменяет кэш в SQLite. Возвращает число объявлений. */
    suspend fun downloadAnnouncements(): Int = withContext(Dispatchers.IO) {
        val text = httpGet("$ANNOUNCEMENT_URL?t=${System.currentTimeMillis()}", maxBytes = MAX_SMALL_BYTES)
        val list = parseAnnouncements(text)
        db.replaceRemoteAnnouncements(list)
        legacyRemoteAnnFile.delete()
        list.size
    }

    /**
     * «Скопировать и вставить»: добавляет объявления из JSON-текста (в т. ч. зашифрованного)
     * к локальным в SQLite. Возвращает число реально добавленных.
     */
    suspend fun addAnnouncementsFromText(text: String): Int = withContext(Dispatchers.IO) {
        val incoming = parseAnnouncements(text)
        db.addLocalAnnouncements(incoming)
    }

    private fun str(o: JSONObject, key: String): String? =
        if (o.isNull(key)) null else o.optString(key).takeIf { it != "null" }

    private fun strList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            if (!arr.isNull(i)) out.add(arr.optString(i).trim())
        }
        return out
    }

    /** Принимает {"announcements":[...]}, голый массив или зашифрованную обёртку. */
    fun parseAnnouncements(text: String): List<Announcement> {
        val t = text.trim().removePrefix("\uFEFF")
        val arr: JSONArray = if (t.startsWith("[")) {
            JSONArray(t)
        } else {
            val o = unwrap(t)
            o.optJSONArray("announcements")
                ?: throw IllegalArgumentException("Ожидается объект с полем \"announcements\" (массив)")
        }
        val out = ArrayList<Announcement>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val start = str(o, "startLessonTime") ?: continue
            val end = str(o, "endLessonTime") ?: start
            if (runCatching { timeToMinutes(start); timeToMinutes(end) }.isFailure) continue
            val groupsArr = o.optJSONArray("studentGroups")
            val groups = ArrayList<String>()
            if (groupsArr != null) for (k in 0 until groupsArr.length()) {
                val g = groupsArr.optJSONObject(k)?.let { str(it, "name") }
                if (!g.isNullOrBlank()) groups.add(g)
            }
            out.add(
                Announcement(
                    id = str(o, "_id") ?: ("ann_" + UUID.randomUUID().toString().take(8)),
                    auditories = strList(o.optJSONArray("auditories")),
                    note = str(o, "note"),
                    startTime = start,
                    endTime = end,
                    startDate = str(o, "startLessonDate"),
                    endDate = str(o, "endLessonDate") ?: str(o, "startLessonDate"),
                    dateLesson = str(o, "dateLesson"),
                    type = str(o, "lessonTypeAbbrev"),
                    groups = groups,
                    teacher = str(o, "teacher") ?: str(o, "teacherFio"),
                )
            )
        }
        return out
    }

    // ---------------------------------------------------------------- сеть

    private fun httpGet(
        url: String,
        onBytes: ((Long, Long) -> Unit)? = null,
        maxBytes: Long = MAX_SCHEDULE_BYTES,
    ): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 60_000
        c.setRequestProperty("Accept", "application/json")
        try {
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            val total = c.contentLengthLong
            if (total > maxBytes) throw IOException("Response too large ($total bytes)")
            val initialCap = if (total > 0) total.coerceAtMost(8L * 1024 * 1024).toInt() else 64 * 1024
            val out = java.io.ByteArrayOutputStream(initialCap)
            val buf = ByteArray(64 * 1024)
            var done = 0L
            var last = 0L
            c.inputStream.use { ins ->
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    done += n
                    if (done > maxBytes) throw IOException("Response exceeded size limit")
                    out.write(buf, 0, n)
                    if (onBytes != null) {
                        val now = System.nanoTime()
                        if (now - last > 100_000_000L) { last = now; onBytes(done, total) }
                    }
                }
            }
            onBytes?.invoke(done, total)
            return out.toString("UTF-8")
        } finally {
            c.disconnect()
        }
    }
}