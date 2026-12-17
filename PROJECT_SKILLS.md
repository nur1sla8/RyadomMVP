# PROJECT_SKILLS.md — правила проекта «Рядом» (MVP)

Короткий свод правил для всех, кто пишет код в этом репозитории (люди и ИИ-агенты).
Цель MVP — один рабочий сценарий: человек вызывает подходящего волонтёра и говорит с ним голосом внутри приложения.

## 1. Архитектура (намеренно простая)

```
ui/        auth, seeker, volunteer, map, settings — экраны по ролям; общие CallActivity, HoldToCallButton, Ui, HomeBar
data/      HelpRepository — единственный вход к заявкам для экранов; SyncRepository + HttpTransport / LocalTransport
call/      RepositoryCascade и RepositoryIncomingCalls (через сервер), Dispatcher (напрямую), CallSession (активный звонок)
net/       Discovery (UDP-поиск), VolunteerServer (TCP-приём вызовов), CallConnection, Protocol
audio/     AudioLink — PCM 16 кГц моно поверх UDP, AudioRecord/AudioTrack
location/  LocationTracker — Fused, запасной LocationManager, тестовая точка; TripService — GPS в пути
model/     User, HelpRequest, VolunteerStats, Volunteer, GeoPoint
util/      Geo, Prefs, Haptics
```

- Без DI, без MVVM-слоёв, без Rx/корутин. Потоки — `Thread`/`ExecutorService`, в UI — через `App.runOnUi()`.
- Синглтоны живут в `App` (Application): `repository()`, `callSession()`, `locationTracker()`, `volunteerServer()`.
- Статусы заявок меняет только сервер (`backend/requests_api.py`), приложение показывает `Snapshot`. Правила — в `docs/TEAM.md`.
- Формат ответов `LocalTransport` и сервера одинаковый: меняете один — меняйте и второй.
- Карта — osmdroid (OpenStreetMap). Голос идёт через наш сервер или напрямую по Wi‑Fi, ключи не нужны. Замена транспорта (WebRTC/Agora) делается внутри `AudioLink` + `Dispatcher`, UI не меняется.

## 2. Стиль кода Java

- Java 17, Android SDK, AndroidX, Material Components, **ViewBinding** (никакого `findViewById` в экранах).
- Kotlin в проект не добавляем.
- Отступ 4 пробела, `final` для полей, которые не меняются, константы — в `Config`.
- Имена: классы `PascalCase`, методы/поля `camelCase`, константы `UPPER_SNAKE_CASE`.
- Сетевые и аудио-операции **никогда** не выполняются в главном потоке.
- Колбэки из фоновых потоков в UI — только через `App.runOnUi(...)`; в Activity перед обновлением проверяем `isFinishing()`.
- Строки — в `strings_<раздел>.xml`, общие в `strings.xml` (русский язык).
- Любое поле, общее для нескольких потоков, — `volatile` или под `synchronized`.

## 3. Runtime-разрешения

| Разрешение | Где нужно | Если отказали |
|---|---|---|
| `RECORD_AUDIO` | оба режима, без него звонок невозможен | экран показывает пояснение и кнопку «Открыть настройки», вызов не начинается |
| `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` | расчёт дистанции | используем тестовые координаты (`Config.FALLBACK_LAT/LON`), в UI пишем «тестовые координаты» |
| `POST_NOTIFICATIONS` | уведомление о GPS во время помощи | GPS работает, уведомления не видно |

Правила:
- Запрашиваем через `ActivityResultContracts.RequestMultiplePermissions` при входе на экран роли, а не при старте приложения.
- Перед каждым использованием микрофона проверяем `ContextCompat.checkSelfPermission` и ловим `SecurityException`.
- Отказ от геолокации **не** блокирует сценарий.

## 4. Обработка ошибок

**Сеть**
- `connect()` с таймаутом `Config.CONNECT_TIMEOUT_MS`; недоступный волонтёр = «недоступен», переходим к следующему.
- Ожидание ответа — `setSoTimeout(...)`, по истечении `Config.RING_TIMEOUT_MS` отправляем `cancel` и идём дальше по каскаду.
- Обрыв TCP во время звонка = звонок завершён (обе стороны показывают «Соединение потеряно»).
- Нет голосовых пакетов > `Config.AUDIO_SILENCE_WARN_MS` → статус «Слабое соединение», звонок не рвём.
- Порт занят → понятное сообщение на экране волонтёра.

**Аудио**
- `AudioRecord` не инициализировался → звонок завершается с сообщением «Микрофон недоступен».
- Эхоподавление/шумоподавление включаем, только если `isAvailable()`.
- При завершении звонка всегда: `stop()` + `release()`, вернуть `AudioManager.MODE_NORMAL`, выключить громкую связь.

## 5. Доступность и дизайн

- Зоны нажатия ≥ 64dp, основной текст ≥ 18sp, заголовки 28–32sp.
- Светлая палитра, высокий контраст (текст `#111111` на `#F6F5F2`), без градиентов и декоративных иконок.
- Цвет — не единственный носитель смысла: у каждого статуса есть текст.
- Кнопка вызова: удержание 1,2 с, отсчёт по часам (не по анимации), прогресс-кольцо, вибро в начале и при срабатывании.
  Для TalkBack двойное касание (accessibility click) вызывает сразу — это уже осознанное действие.
- Все интерактивные элементы имеют `contentDescription` или видимый текст.

## 6. Запуск

1. Android Studio (Ladybug или новее) → **Open** → папка `RyadomMVP`.
2. Дождаться Gradle Sync (Studio сама скачает Gradle по `gradle/wrapper/gradle-wrapper.properties`).
3. Run ▶ на эмулятор или устройство (minSdk 24).
4. Подробный сценарий тестирования — в `docs/SETUP.md`.

## 7. Чего в MVP сознательно нет

Каталога наград, партнёров, входа по паролю, push-уведомлений, вызовов в фоне (волонтёр принимает вызовы, пока экран приложения открыт),
работы через интернет (сервер без шифрования, только своя сеть).
