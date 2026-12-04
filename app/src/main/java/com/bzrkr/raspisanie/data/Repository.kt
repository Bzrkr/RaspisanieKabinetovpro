package com.bzrkr.raspisanie.data

import android.content.Context
import android.util.JsonReader
import android.util.Log
import android.util.JsonToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.util.UUID

/**
 * Хранение (JSON-файлы во внутренней памяти приложения — тот же формат, что в веб-версии)
 * и загрузка данных.
 *
 *  - schedules.json        — {generatedAt, teachers, teacherSchedules}
 *  - announcement.json     — объявления, скачанные из GitHub (кэш)
 *  - announcement_local.json — объявления, вставленные вручную (не затираются обновлением)
 */
class Repository(context: Context) {

    companion object {
        const val GITHUB_RAW = "https://raw.githubusercontent.com/Bzrkr/raspisanieoffline/main"
        const val SCHEDULES_URL = "$GITHUB_RAW/schedules.json"
        const val ANNOUNCEMENT_URL = "$GITHUB_RAW/announcement.json"
        const val API_EMPLOYEES = "https://iis.bsuir.by/api/v1/employees/all"
        const val API_SCHEDULE = "https://iis.bsuir.by/api/v1/employees/schedule/"
    }

    private val dir: File = context.filesDir
    private val scheduleFile = File(dir, "schedules.json")
    private val remoteAnnFile = File(dir, "announcement.json")
    private val localAnnFile = File(dir, "announcement_local.json")
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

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

    // ---------------------------------------------------------------- расписание

    fun hasSchedule(): Boolean = scheduleFile.exists() && scheduleFile.length() > 0

    suspend fun loadSchedule(onStage: (String) -> Unit = {}): ScheduleData? = withContext(Dispatchers.Default) {
        if (!hasSchedule()) null else {
            onStage("Читаю файл расписания…")
            parseSchedule(scheduleFile.readText(), onStage)
        }
    }

    /** Скачивает готовый schedules.json из репозитория GitHub. */
    suspend fun downloadScheduleFromGitHub(
        onStage: (String) -> Unit = {},
        onBytes: (done: Long, total: Long) -> Unit = { _, _ -> },
    ): ScheduleData = withContext(Dispatchers.IO) {
        val text = httpGet("$SCHEDULES_URL?t=${System.currentTimeMillis()}", onBytes)
        val data = parseSchedule(text, onStage) // проверяем до замены файла
        scheduleFile.writeText(text)
        data
    }

    /**
     * Выгружает расписания всех преподавателей напрямую из iis.bsuir.by
     * (аналог download.html) и сохраняет в schedules.json.
     * Ответы пишутся прямо в файл, без построения огромного дерева JSON в памяти.
     */
    suspend fun downloadScheduleFromApi(onProgress: (done: Int, total: Int) -> Unit): ScheduleData =
        coroutineScope {
            val teachersText = withContext(Dispatchers.IO) { httpGet(API_EMPLOYEES) }
            val teachers = JSONArray(teachersText)
            val total = teachers.length()
            onProgress(0, total)
            val tmp = File(dir, "schedules.json.tmp")
            val emptySchedule = "{\"schedules\":{},\"previousSchedules\":{}}"
            val lock = Any()
            var done = 0
            var first = true
            val gate = Semaphore(10)
            val writer = tmp.bufferedWriter(Charsets.UTF_8)
            try {
                writer.write("{\"generatedAt\":\"${Instant.now()}\",\"teachers\":")
                writer.write(teachersText)
                writer.write(",\"teacherSchedules\":{")
                val jobs = (0 until total).map { i ->
                    val urlId = teachers.getJSONObject(i).optString("urlId")
                    async(Dispatchers.IO) {
                        gate.withPermit {
                            val raw = try {
                                httpGet(API_SCHEDULE + URLEncoder.encode(urlId, "UTF-8"), maxBytes = 5L * 1024 * 1024).trim()
                                    .takeIf { it.startsWith("{") && runCatching { JSONObject(it) }.isSuccess }
                                    ?: emptySchedule
                            } catch (e: Exception) {
                                emptySchedule
                            }
                            val d = synchronized(lock) {
                                if (!first) writer.write(",")
                                first = false
                                writer.write(JSONObject.quote(urlId))
                                writer.write(":")
                                writer.write(raw)
                                ++done
                            }
                            onProgress(d, total)
                        }
                    }
                }
                jobs.forEach { it.await() }
                writer.write("}}")
            } finally {
                writer.close()
            }
            val data = withContext(Dispatchers.Default) { parseSchedule(tmp.readText()) } // проверка
            withContext(Dispatchers.IO) {
                tmp.copyTo(scheduleFile, overwrite = true)
                tmp.delete()
            }
            data
        }

    private fun unwrap(text: String): JSONObject {
        var o = JSONObject(text)
        if (Crypto.isEncrypted(o)) o = JSONObject(Crypto.decrypt(o))
        return o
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

    // ---------------------------------------------------------------- потоковый разбор schedules.json

    /** Кабинеты, которые показывает приложение: остальные занятия при разборе отбрасываются (экономия памяти). */
    private val keptAuditories: Set<String> = (Engine.auditories + Engine.additionalAuditories).toSet()

    private class Raw(val urlId: String, val day: String?, val lesson: Lesson)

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
        try { timeToMinutes(st); timeToMinutes(en) } catch (e: Exception) { return null }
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

    private fun JsonReader.readTeachers(out: MutableList<Teacher>) {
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
                out.add(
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

    /**
     * Читает расписание одного преподавателя. Занятия сохраняются, только если хотя бы одно из них
     * проходит в отслеживаемом кабинете (тогда нужно и всё остальное его расписание для карточки).
     */
    private fun JsonReader.readTeacherSchedule(
        urlId: String,
        out: MutableList<Raw>,
        meta: MutableMap<String, TeacherMeta>,
        keepAlways: Boolean = false,
    ) {
        if (peek() != JsonToken.BEGIN_OBJECT) { skipValue(); return }
        val local = ArrayList<Raw>()
        var sd: String? = null
        var ed: String? = null
        var sx: String? = null
        var exEnd: String? = null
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
                        while (hasNext()) readLesson()?.let { local.add(Raw(urlId, day, it)) }
                        endArray()
                    }
                    endObject()
                }
                "exams" -> {
                    if (peek() != JsonToken.BEGIN_ARRAY) { skipValue(); continue }
                    beginArray()
                    while (hasNext()) readLesson()?.let { local.add(Raw(urlId, null, it)) }
                    endArray()
                }
                else -> skipValue()
            }
        }
        endObject()
        if (keepAlways || local.any { r -> r.lesson.auditories.any { it in keptAuditories } }) {
            out.addAll(local)
            meta[urlId] = TeacherMeta(sd, ed, sx, exEnd)
        }
    }

    /** Зашифрованная обёртка: ключ __encrypted стоит в самом начале файла. */
    private fun decryptIfNeeded(text: String, onStage: (String) -> Unit = {}): String {
        if (!text.take(400).contains("\"__encrypted\"")) return text
        onStage("Расшифровываю данные…")
        val w = JSONObject(text)
        return if (Crypto.isEncrypted(w)) Crypto.decrypt(w) else text
    }

    /**
     * Загружает полное расписание одного преподавателя из schedules.json (для тех, кто не ведёт пары
     * в отслеживаемых кабинетах и потому не хранится в памяти).
     */
    suspend fun loadTeacher(urlId: String): Pair<List<Lesson>, TeacherMeta?> = withContext(Dispatchers.Default) {
        if (!hasSchedule()) return@withContext Pair(emptyList(), null)
        val plain = decryptIfNeeded(scheduleFile.readText())
        val teachers = ArrayList<Teacher>()
        val raws = ArrayList<Raw>()
        val meta = HashMap<String, TeacherMeta>()
        JsonReader(StringReader(plain)).use { r ->
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "teachers" -> r.readTeachers(teachers)
                    "teacherSchedules" -> {
                        if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
                        r.beginObject()
                        while (r.hasNext()) {
                            val id = r.nextName()
                            if (id == urlId) r.readTeacherSchedule(id, raws, meta, keepAlways = true) else r.skipValue()
                        }
                        r.endObject()
                    }
                    else -> r.skipValue()
                }
            }
            r.endObject()
        }
        val t = teachers.firstOrNull { it.urlId == urlId }
        Pair(raws.map { it.lesson.copy(teacher = t, day = it.day) }, meta[urlId])
    }

    private fun parseSchedule(text: String, onStage: (String) -> Unit = {}): ScheduleData {
        val t0 = System.currentTimeMillis()
        val plain = decryptIfNeeded(text, onStage)
        Log.i("Raspisanie", "decrypt done: ${System.currentTimeMillis() - t0} ms, ${plain.length} chars")
        onStage("Разбираю расписание…")

        val teachers = ArrayList<Teacher>()
        val raws = ArrayList<Raw>()
        val metaMap = HashMap<String, TeacherMeta>()
        var generated: String? = null
        JsonReader(StringReader(plain)).use { r ->
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "generatedAt" -> generated = r.strOrNull()
                    "teachers" -> r.readTeachers(teachers)
                    "teacherSchedules" -> {
                        if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
                        r.beginObject()
                        while (r.hasNext()) {
                            val urlId = r.nextName()
                            r.readTeacherSchedule(urlId, raws, metaMap)
                        }
                        r.endObject()
                    }
                    else -> r.skipValue()
                }
            }
            r.endObject()
        }

        val byUrl = teachers.associateBy { it.urlId }
        val byDay = HashMap<String, MutableList<Lesson>>()
        val exams = ArrayList<Lesson>()
        val teacherLessons = HashMap<String, MutableList<Lesson>>()
        for (raw in raws) {
            val l = raw.lesson.copy(teacher = byUrl[raw.urlId], day = raw.day)
            teacherLessons.getOrPut(raw.urlId) { ArrayList() }.add(l)
            if (l.auditories.none { it in keptAuditories }) continue
            if (raw.day == null) exams.add(l) else byDay.getOrPut(raw.day) { ArrayList() }.add(l)
        }
        Log.i("Raspisanie", "parse done: ${System.currentTimeMillis() - t0} ms, lessons=${raws.size}")
        val gen = try { generated?.let { Instant.parse(it) } } catch (e: Exception) { null }
        return ScheduleData(gen, teachers, byDay, exams, teacherLessons, metaMap)
    }

    // ---------------------------------------------------------------- объявления

    /** Кэш из GitHub + вставленные вручную (без дублей). */
    suspend fun loadAnnouncements(): List<Announcement> = withContext(Dispatchers.Default) {
        val all = ArrayList<Announcement>()
        for (f in listOf(remoteAnnFile, localAnnFile)) {
            if (!f.exists()) continue
            try {
                all.addAll(parseAnnouncements(f.readText()))
            } catch (e: Exception) { /* повреждённый файл — пропускаем */ }
        }
        dedupe(all)
    }

    /** Скачивает announcement.json из GitHub и заменяет кэш. Возвращает число объявлений. */
    suspend fun downloadAnnouncements(): Int = withContext(Dispatchers.IO) {
        val text = httpGet("$ANNOUNCEMENT_URL?t=${System.currentTimeMillis()}", maxBytes = 5L * 1024 * 1024)
        val list = parseAnnouncements(text) // валидация
        remoteAnnFile.writeText(serializeAnnouncements(list))
        list.size
    }

    /**
     * «Скопировать и вставить»: добавляет объявления из JSON-текста (в т. ч. зашифрованного)
     * к локальным. Возвращает число реально добавленных.
     */
    suspend fun addAnnouncementsFromText(text: String): Int = withContext(Dispatchers.Default) {
        val incoming = parseAnnouncements(text)
        val existing = if (localAnnFile.exists()) {
            try { parseAnnouncements(localAnnFile.readText()) } catch (e: Exception) { emptyList() }
        } else emptyList()
        val known = existing.map { it.dedupeKey }.toHashSet()
        val merged = ArrayList(existing)
        var added = 0
        for (a in incoming) {
            if (known.add(a.dedupeKey)) {
                merged.add(a)
                added++
            }
        }
        localAnnFile.writeText(serializeAnnouncements(merged))
        added
    }

    private fun dedupe(list: List<Announcement>): List<Announcement> {
        val seen = HashSet<String>()
        return list.filter { seen.add(it.dedupeKey) }
    }

    /** Принимает {"announcements":[...]}, голый массив или зашифрованную обёртку. */
    fun parseAnnouncements(text: String): List<Announcement> {
        val t = text.trim().removePrefix("﻿")
        val arr: JSONArray = if (t.startsWith("[")) {
            JSONArray(t)
        } else {
            val o = unwrap(t)
            o.optJSONArray("announcements")
                ?: throw IllegalArgumentException("Ожидается объект с полем \"announcements\" (массив)")
        }
        val out = ArrayList<Announcement>()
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

    private fun serializeAnnouncements(list: List<Announcement>): String {
        val arr = JSONArray()
        for (a in list) {
            arr.put(
                JSONObject()
                    .put("_id", a.id)
                    .put("announcement", true)
                    .put("auditories", JSONArray(a.auditories))
                    .put("note", a.note ?: JSONObject.NULL)
                    .put("startLessonTime", a.startTime)
                    .put("endLessonTime", a.endTime)
                    .put("startLessonDate", a.startDate ?: JSONObject.NULL)
                    .put("endLessonDate", a.endDate ?: JSONObject.NULL)
                    .put("dateLesson", a.dateLesson ?: JSONObject.NULL)
                    .put("lessonTypeAbbrev", a.type ?: JSONObject.NULL)
                    .put("studentGroups", JSONArray().also { g -> a.groups.forEach { g.put(JSONObject().put("name", it)) } })
                    .put("teacher", a.teacher ?: JSONObject.NULL)
            )
        }
        return JSONObject().put("announcements", arr).toString(2)
    }

    // ---------------------------------------------------------------- сеть

    private fun httpGet(
        url: String,
        onBytes: ((Long, Long) -> Unit)? = null,
        maxBytes: Long = 50L * 1024 * 1024,
    ): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 60_000
        c.setRequestProperty("Accept", "application/json")
        // без сжатия длина ответа известна точно — можно показывать честные проценты
        if (onBytes != null) c.setRequestProperty("Accept-Encoding", "identity")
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