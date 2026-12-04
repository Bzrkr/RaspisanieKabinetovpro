# Расписание кабинетов — Android (Kotlin + Jetpack Compose)

Мобильная версия веб-приложения: интерфейс по SVG-макету, логика (4-недельный цикл, пары, замки 🔐🔓🔑,
объявления) портирована из `script.js`.

## Сборка
1. Откройте папку в Android Studio (Koala или новее), дождитесь синхронизации Gradle.
2. Run ▶ или `./gradlew assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`.
(minSdk 26, compileSdk 35, JDK 17)

## Хранение данных (как в веб-версии — JSON)
Во внутренней памяти приложения (`filesDir`):
- `schedules.json` — `{generatedAt, teachers, teacherSchedules}`; поддерживается и зашифрованная обёртка
  (`__encrypted`, PBKDF2 + AES-GCM, пароль по умолчанию — тот же, что в проекте).
- `announcement.json` — объявления, скачанные из GitHub (кэш, заменяется при обновлении).
- `announcement_local.json` — объявления, вставленные вручную (не затираются обновлением).

## Меню «⋮» (справа от времени пары)
- Обновить расписание (GitHub) — скачивает `schedules.json` из `Bzrkr/raspisanieoffline`.
- Выгрузить с iis.bsuir.by — аналог `download.html`, с индикатором прогресса.
- Обновить объявления — скачивает `announcement.json` из GitHub (то же происходит тихо при запуске).
- Вставить объявления (JSON)… — «скопировал и вставил» текст `announcement.json` (в т. ч. зашифрованный).
- Переключатели: объявления из расписания, кабинет 602-2 к.

## Экран
Шапка с пилюлей текущей пары (при прокрутке показывает пару в верхней части списка), карточки кабинетов
по две в ряд («Свободно» / занято с цветной полосой типа занятия), нижняя панель: «Все аудитории (N)»,
счётчики «Свободно/Занято», стрелки ← → и выбор даты по тапу. Тап по занятому кабинету — подробности.

## Структура

```
app/src/main/java/com/bzrkr/raspisanie/
├── MainActivity.kt              — Точка входа, edge-to-edge, RaspisanieTheme, MainScreen(vm)
├── MainViewModel.kt             — Главный ViewModel: StateFlow<UiState>, загрузка/обновление данных, фильтры, преподаватели
├── data/
│   ├── Models.kt                — Data classes: Teacher, Lesson, LessonItem, Announcement, ScheduleData, DayData, AnnSource
│   ├── ScheduleEngine.kt        — Ядро логики: Engine (объект-синглтон), 8 слотов пар, 4-недельный цикл, match занятий
│   ├── Repository.kt            — Хранение (JSON в filesDir), HTTP-загрузки, потоковый парсинг JsonReader, дедупликация
│   ├── Crypto.kt                — PBKDF2-SHA256 + AES-GCM расшифровка обёртки {__encrypted}
│   ├── Staff.kt                 — StaffViewModel + Staff (синглтон): графики работы сотрудников, parse/decrypt из GitHub
└── ui/
    ├── MainScreen.kt            — 4 вкладки (tab 0-3), TimelineScreen, BottomBar, фильтры, диалоги
    ├── TeachersScreen.kt        — Вкладка «Преподаватели»: поиск, карточка преподавателя, его расписание на день
    ├── ChartsScreen.kt          — Вкладка «Графики»: StaffViewModel, Staff.slotsOf, ShiftState (ON_SHIFT/UPCOMING/OTHER)
    ├── SettingsScreen.kt        — Вкладка «Настройки»: кнопки обновления, тогглы объявлений/602-2
    ├── Theme.kt                 — RaspisanieTheme, Pal (палитра: Navy, Blue, Green, Red, Bg, ChipBg, etc.)
    ├── Components.kt            — RoomCard, SlotPill, FilterPill, TypeChip, TeacherLessonCard, TeacherHeader
    ├── ScreenHeader.kt          — Header с заголовком, подзаголовком и опциональным поиском
    ├── TeacherSheet.kt          — Bottom sheet с деталями преподавателя
    ├── NavIcons.kt              — SVG-иконки: ClockIcon, ChevronIcon, CalendarIcon, BarsIcon
```

---

## Архитектура

### Паттерн
**MVVM + Clean-ish**: `Activity → ViewModel → StateFlow → Compose UI`. Данные хранятся в JSON-файлах во внутренней памяти, нет Room/SQLite.

### Состояние
- `MainViewModel._state: MutableStateFlow<UiState>` — единый источник правды для таймлайна/преподавателей
- `UiState` содержит: `date`, `day: DayData?`, `filter: RoomFilter`, `auditories`, `busy/progress`, `message` (Snackbar)
- `StaffViewModel._state: MutableStateFlow<StaffUi>` — отдельный ViewModel для вкладки «Графики»
- `requestRecompute()` отменяет предыдущий пересчёт (`Job.cancel`) — защита от гонок при быстрых тапах

### Жизненный цикл данных
1. **При запуске**: `init` загружает `schedules.json` из файла → `parseSchedule()` → `loadAnnouncements()` → `recompute()` → если нет данных, автоскачивание из GitHub
2. **Обновление**: `downloadScheduleFromGitHub()` / `downloadScheduleFromApi()` — скачивание → парсинг → сохранение → `recompute()`
3. **Объявления**: `announcement.json` (GitHub, перезаписывается) + `announcement_local.json` (ручной ввод, не перезаписывается) → объединение + дедупликация по `dedupeKey`

---

## Ядро: ScheduleEngine (ScheduleEngine.kt)

### Slot (пара)
8 пар в день, каждая с `start`, `end`, `breakTime`:
```
08:30–09:55 | 10:05–11:30 | 12:00–13:25 | 13:35–15:00
15:30–16:55 | 17:05–18:30 | 19:00–20:25 | 20:35–22:00
```

### Кабинеты (9 основных + 1 дополнительный)
```
502-2 к., 601-2 к., 603-2 к., 604-2 к., 605-2 к.
607-2 к., 611-2 к., 613-2 к., 615-2 к.  (+ 602-2 к. по переключателю)
```

### 4-недельный цикл (`weekNumber()`)
Отсчёт от понедельника недели, где 1 сентября. Формула: `((diffWeeks % 4) + 4) % 4 + 1` → возвращает 1, 2, 3 или 4.

### Матчинг занятий (`buildDay()`)
Для каждой даты:
1. Берёт `ScheduleData.byDay[dayName(date)]` + `ScheduleData.exams`
2. Фильтр по: день недели, номер недели (`weeks.contains(week)`), конкретная дата (`lessonDateParsed == date`), период (`dateMatches`)
3. `overlaps(startTime, endTime, slot)` — проверка пересечения времени занятия и слота
4. Фильтр по кабинету: `auditories.any { it in keptAuditories }`
5. Добавляет объявления из `announcement.json` по тем же правилам
6. Дедупликация по `signature()` (время + предмет + преподаватель + дата + группы + заметка)
7. Результат: `DayData = Map<кабинет, Map<пара, List<LessonItem>>>`

### Поиск преподавателя (`findTeacher()`)
Три уровня: точное совпадение (нормализованное) → вхождение → по фамилии. Нормализация: убирает `(к.н.-п.)` и подобные скобки, lowercase.

### Расписание преподавателя (`teacherDay()`)
Аналогично `buildDay()`, но без фильтра по кабинету — показывает все занятия преподавателя на день.

---

## Repository (Repository.kt)

### Источники данных
| Файл | Источник | Поведение |
|------|----------|-----------|
| `schedules.json` | GitHub / API iis.bsuir.by | Перезаписывается при обновлении |
| `announcement.json` | GitHub | Перезаписывается при обновлении |
| `announcement_local.json` | Ручной ввод (paste) | Не перезаписывается, добавляется |

### Загрузка с API iis.bsuir.by (`downloadScheduleFromApi()`)
1. GET `/api/v1/employees/all` → массив преподавателей
2. Для каждого: GET `/api/v1/employees/schedule/{urlId}` → параллельно (Semaphore(10))
3. Пишет **напрямую в файл** через `BufferedWriter` — без загрузки всего JSON в память
4. После завершения: парсинг для валидации → переименование `.tmp` → `schedules.json`

### Потоковый парсинг (`JsonReader`)
`parseSchedule()` читает JSON потоково через `JsonReader` (не `JSONObject`):
- `readTeachers()` — парсит массив `teachers`
- `readTeacherSchedule()` — парсит `teacherSchedules`, сохраняя только занятия в отслеживаемых кабинетах
- `readLesson()` — парсит одну запись занятия, извлекая нужные поля
- Экономия памяти: занятия вне отслеживаемых кабинетов отбрасываются на лету

### Криптография (`Crypto.kt`)
Обёртка `{__encrypted: true, salt, iv, data, iterations}`:
- Ключ: PBKDF2WithHmacSHA256, 100000 итераций, 256 бит
- Шифр: AES/GCM/NoPadding, IV 12 байт, тег 128 бит
- Пароль по умолчанию: `b23avqbq*Mxf)y#D` (из веб-версии)

---

## UI: MainScreen (MainScreen.kt)

### 4 вкладки (BottomBar)
| Tab | Экран | ViewModel |
|-----|-------|-----------|
| 0 | **Таймлайн** — расписание кабинетов по парам | `MainViewModel` |
| 1 | **Преподаватели** — поиск + расписание выбранного | `MainViewModel` |
| 2 | **Графики** — графики работы сотрудников | `StaffViewModel` |
| 3 | **Настройки** — обновление, объявления, тогглы | `MainViewModel` |

### TimelineScreen
- `ListRow` sealed interface: `Header(slot)`, `Rooms(slot, rooms)`, `Empty(slot)`
- `ROOMS_PER_ROW = 2` — карточки по 2 в ряд
- `LazyColumn` с автоскроллом к текущей паре (`scrollToItem(target)`)
- Фильтры: `ALL` / `FREE` / `BUSY` — с пересчётом `freeCount/busyCount` через `derivedStateOf(visibleSlot)`
- `produceState` для `now` — обновляется каждые 15 сек, но значение усечено до минут

### Детали занятия (`DetailsDialog`)
По тапу на занятие: предмет, кабинет, тип, время, преподаватель (кликабельный → переход к преподавателю), группы (кликабельные → ссылка на iis.bsuir.by), недели, период, заметка.

---

## Staff / Charts (Staff.kt + ChartsScreen.kt)

### Источники
- URL: `https://raw.githubusercontent.com/Bzrkr/wraspisanie/main/data%20crypt.json`
- Пароль: `schedule2024`
- Формат: `{schedules: [{title, location, responsibility, schedule: [{week, days: [{day, slots: [{start, end}]}]}]}]}`

### ShiftState
- `ON_SHIFT` — сейчас внутри слота (`nowMin >= start && nowMin <= end`)
- `UPCOMING` — ближайший слот в будущем
- `OTHER` — смена закончена или выходной

### ChartsScreen
Сортирует сотрудников на сегодня: «На смене» → «Скоро смена» → «Смена закончена». Для других дат — один список. Кнопка «↻» для обновления. Кнопка «Неделя» — диалог с расписанием на неделю.
