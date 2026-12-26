# Автоматическое тестирование Librium Speedruns

Проект подключён к общему локальному конвейеру `Minecraft-Mod-CI` через [mod-ci.json](mod-ci.json). Конвейер готовит окружение, запускает задачи и собирает доказательства; продуктовые ожидания находятся только в этом репозитории.

## Команды

Из каталога `Minecraft-Mod-CI` рядом с локальным репозиторием мода:

```powershell
.\test.ps1 -Project '..\Librium-MC\LibriumSpeedruns-Mod' -Mode quick
.\test.ps1 -Project '..\Librium-MC\LibriumSpeedruns-Mod' -Mode standard
.\test.ps1 -Project '..\Librium-MC\LibriumSpeedruns-Mod' -Mode full
.\test.ps1 -Project '..\Librium-MC\LibriumSpeedruns-Mod' -Mode full -Version 26.3
.\test.ps1 -Project '..\Librium-MC\LibriumSpeedruns-Mod' -Mode quick -Scenario ITEM-11
```

| Режим | Задачи | Что проверяется |
|---|---|---|
| Quick | `assemble`, `test` | Сборка JAR и 115 модульных/контрактных JUnit-тестов; клиент не запускается. |
| Standard | `assemble`, `test`, `integrationTest`, `clientSmokeTest` | Локальный HTTP API, реальный Minecraft 26.3 и обязательный сквозной игровой сценарий. |
| Full | `assemble`, `test`, `integrationTest`, `clientFullTest`, `jacocoTestReport` | Standard-проверки в одном клиентском процессе, дополнительный visual baseline и совокупное покрытие. |

`clientFullTest` включает smoke и Standard flow в одну игровую сессию; отдельный клиент для повторения тех же проверок не запускается. Версия может переопределить задачи в `mod-ci.json`.

## Модульные и контрактные тесты — 115

`src/test/java`, JUnit Jupiter 5.13.4. Каждый ID из ТЗ — отдельный JUnit-тест или параметризованный набор с tag для `-Scenario`.

| Область | Класс | Сценарии |
|---|---|---:|
| Конфигурация | `LibriumConfigTest` | CFG-01…12 |
| Авторизация | `LibriumAuthManagerTest` | AUTH-01…14 |
| Состояние испытания | `SpeedrunRunTest` | RUN-01…18 |
| Таймер | `RunTimerTest` | TIME-01…11 |
| Инвентарь и цель | `TargetItemTrackerTest` | ITEM-01…12 |
| Политика миров | `ConnectionTransitionPolicyTest` | CON-01…09 |
| Realtime-протокол, backoff, dedupe, UI-политика | `RealtimePolicyTest` | контракт текущего WebSocket |

Прежние автономные `transitionTest` перенесены в JUnit без удаления проверок. Дополнительно проверяются строгий JSON-конверт, UUID/время событий, UTF-8 лимит 8 KiB, допустимые ACK, повторы и отмена.

Управляемые компоненты находятся в основном source set и используются клиентом: `LibriumConfigStore` (атомарная запись и миграция), `LibriumApiClient`/`JdkHttpTransport`, `RunTimer`, `TargetItemTracker`, `IdempotentEventLedger`, `RunData`. `LibriumAuthManager` и `SpeedrunRun` — независимые эталонные state machine для проверки контракта; полный переход `LibriumService` на них не выполнялся, чтобы не переписывать рабочий клиент.

## Интеграционные тесты API — 19

`src/integrationTest/java`, `ApiIntegrationTest` + `LocalLibriumBackend`. Сервер слушает только loopback и хранит состояние: одноразовые коды, ротацию refresh, отзыв, лимит устройств, выданное задание, старт, heartbeat, паузу, продолжение, финиш, error codes и идемпотентные квитанции.

Проверяются HTTP-метод, путь, заголовки `Accept`, `Content-Type`, `Authorization: Bearer …`, JSON, ID запуска/события/запроса, порядок переходов и число запросов. Покрыты HTTP 400/401/403/404/429/500/503, таймаут ответа, разрыв, повреждённый/пустой/неполный ответ, неизвестный статус, недоступный и затем восстановленный backend. При обрыве после серверного commit ответ теряется; повтор с тем же ID возвращает `replayed: true` и не создаёт второе логическое завершение или новую попытку reset. Фикстура отклоняет неверные путь/метод/заголовок/токен/JSON/ID/target и не является безусловным success stub.

## Настоящий Minecraft: Fabric Client GameTest

`src/gametest` — отдельный тестовый мод `speedruns-mod-gametest`, загружаемый Loom только в `runClientGameTest`. Используются Fabric Client GameTest 6.0.12 из Fabric API 0.166.0+26.3, Minecraft 26.3, Loader 0.20.1, Java 25+ (фактически JDK 26.0.1).

До стартовой инициализации продукта Gradle записывает в `build/run/clientGameTest/config/librium-speedruns.json` только `http://127.0.0.1:48731/speedruns` и пустой refresh token. Общего `.minecraft` и production API нет. В Standard тестовый HTTP-стенд остаётся чистым HTTP fallback без WebSocket: после входа realtime-клиент получает отказ upgrade 404, переходит в `MANUAL_SYNC` и не переподключается (`WS-01`), не влияя на REST-сценарий. В Full тот же stateful HTTP-фикстур после Standard flow переносится на случайный loopback-порт, а на порту API поднимается тестовый Netty-фронтенд с `WebSocketServerProtocolHandler`: обычные HTTP-запросы проксируются к фикстуру, `/speedruns/realtime` обслуживает настоящий WebSocket. Это только тестовый код вне релизного JAR.

### Smoke и корректное завершение

- `GAME-01` — окно Minecraft доходит до главного меню; открытое главное меню (`GAME-05`) является предусловием этой проверки.
- `GAME-02` — Fabric загрузил продуктовый мод 1.0.2.
- `GAME-03` — инициализаторы не прервали запуск, экран остался главным меню.
- `GAME-04` — клиентский Mixin реально выполнил injection и оставил пассивную метку `MixinProbe`; серверный Mixin отдельно отмечает загрузку временного dedicated server.
- `GAME-06` — кнопка `Librium Speedruns` видима, активна и целиком находится в GUI-области.
- `GAME-07` — настоящий клик мышью открывает `LibriumScreen` с действиями привязки, задания и сайта.
- `GAME-08` — Escape возвращает в главное меню, кнопка остаётся доступной.
- `GAME-09` — отдельный shutdown hook пишет успешный JUnit только после нормального выхода JVM.

### Обязательный Standard flow — FLOW-01…11

Одна реальная сессия выполняет цепочку: вход в раздел без аккаунта; получение кода от локального API; подтверждение на фикстуре и настоящий клик проверки; появление имени пользователя; загрузка карточки задания; запуск временного dedicated server на `127.0.0.1:25575`; реальное подключение штатной кнопкой; подтверждённый старт и HUD; рост монотонного таймера; выдача `minecraft:dirt` командой серверу не завершает забег; выдача `minecraft:diamond` через настоящее игровое состояние вызывает ровно один finish; уведомление «Предмет получен» и отсутствие повторного finish после ожидания.

Проверки таймера и HUD используют реальные тики, но не ждут 30-секундный heartbeat. UI-взаимодействие идёт через Fabric TestInput: GUI-координаты переводятся в физические пиксели, а номер левой кнопки учитывает нумерацию Minecraft 26.3 с единицы. Открытие системного браузера при привязке отключено только в тестовом процессе внедрением no-op в `LibriumService.UriBrowser`; авторизация и UI выполняются штатно.

### Realtime WebSocket loopback в Full — WS-01…15

`WS-01` выполняется в Standard/Full на чистом HTTP-фикстуре и фиксирует отказ upgrade 404, `MANUAL_SYNC` и отсутствие автопереподключения. В Full после него тот же тестовый аккаунт и состояние фикстура сохраняются за loopback-фронтендом Netty; реальный Minecraft-клиент проверяет:

- `WS-02` — handshake с `Authorization: Bearer …` только в заголовке, URL `/speedruns/realtime` без query/токена, `client.hello` v1 с версиями и именем устройства;
- `WS-03` — `connection.ready` запускает REST `GET /mod/runs/current` и загружает выданное задание;
- `WS-04` — `run.changed` обновляет задание через REST;
- `WS-05` — `run.cancelled` очищает отменённое задание через REST;
- `WS-06` — `client.open_run` перечитывает задание по REST, открывает `RunScreen` и отправляет `client.command_ack` со статусом `opened`;
- `WS-07` — дословный повтор того же `eventId` после закрытия экрана не открывает экран снова, не делает второй ACK и REST-запрос;
- `WS-08` — аварийный обрыв TCP даёт переподключение, повторный `client.hello`, `connection.ready` и актуальное задание по REST;
- `WS-09/10` — событие `connection.superseded` сохраняет сессию, останавливает автопереподключение и продолжается только по явному клику «Подключить этот клиент»;
- `WS-11/12` — close code `4000` так же останавливает автоподключение и требует явного resume;
- `WS-13` — close code `4002` отзывает сессию, очищает память и сохранённый refresh token, не переподключается без новой привязки;
- `WS-14` — новая привязка через UI создаёт новую сессию и ровно одно новое WebSocket-соединение;
- `WS-15` — событие `connection.revoked` очищает сессию и не допускает reconnect без новой привязки.

Наблюдаемые счётчики и безопасные метаданные (без токенов, заголовков и тел запросов) пишутся в `logs/client/metadata/realtime-log-full.json` и строку лога `Realtime loopback observations: …`. PNG ключевых состояний: `ws-02-handshake-hello`, `ws-03-connected-ready`, `ws-04-run-changed`, `ws-05-run-cancelled`, `ws-06-open-run-ack`, `ws-07-duplicate-open-run-ignored`, `ws-08-reconnected-run`, `ws-09-superseded`, `ws-10-resumed-connected`, `ws-11-superseded-4000`, `ws-12-resumed-4000`, `ws-13-revoked-4002`, `ws-14-rebound-connected`, `ws-15-revoked-event`.

### UI E2E группа 3Б — E2E-01…06, 17

Группа выполняется в том же реальном клиенте 26.3 в Standard (`clientSmokeTest`) и Full (`clientFullTest`) против локального loopback API из `LocalLibriumBackend`. Каждый ID — отдельный testcase в `TEST-client-smoke.xml` / `TEST-client-full.xml`; исходы также записываются в `logs/client/metadata/game-checks-<suite>.json`. Первичные отчёты: [Standard summary](../speedruns-release-artifacts/03-menu-e2e/librium-speedruns/20261226T015816077Z-07cce9/summary.md) и [Full summary](../speedruns-release-artifacts/03-menu-e2e/librium-speedruns/20261226T015946214Z-e642dc/summary.md).

| ID | Сценарий и проверяемое состояние | Ключевые PNG (Full) |
|---|---|---|
| `E2E-01` | Ответ локального API `410 EXPIRED` на опрос кода: код очищен, подтверждение недоступно, сообщение требует запросить новый код, аккаунт не привязан и токен не сохранён; затем реальный запрос нового кода выдаёт другой код. | `0002_e2e-01-code-expired.png`, `0003_e2e-01-new-code.png` |
| `E2E-02` | Именованный алиас существующего `FLOW-LATE-POLL` (без дублирования): отменённый ответ опроса не создаёт сессию, ник и запрос аккаунта. | JUnit `E2E-02 FLOW-LATE-POLL alias` |
| `E2E-03` | Связанный аккаунт и пустой REST `GET /mod/runs/current` → `404 NO_ACTIVE_RUN`: карточка показывает «Нет задания…», запуск и сброс неактивны, обновление доступно; меню сохраняет ник и уведомление. | `0013_e2e-03-empty-assignment-card.png`, `0014_e2e-03-empty-assignment-menu.png` |
| `E2E-04` | Реальное подключение к гарантированно закрытому loopback-порту: экран ошибки подключения, сообщение о возможности повтора, активная кнопка повтора запускает вторую попытку; `start` и другие события не отправлены. | `0015_e2e-04-server-unavailable.png`, `0016_e2e-04-retry-ready.png` |
| `E2E-05` | Реальный клик `Cancel` в `ConnectScreen` до входа: loopback-listener принимает TCP-соединение и не отвечает, ожидание детерминированное через latch; после отмены нет мира, `start` не отправлен. | `0017_e2e-05-connecting.png`, `0018_e2e-05-connect-cancelled.png` |
| `E2E-06` | Реальное подключение к временному dedicated server `127.0.0.1:25576`; API отвергает `start` с `409`: таймер стоит на нуле, HUD показывает ошибку запуска; после выхода и штатного повторного входа через `JoinMultiplayerScreen → Librium Speedruns` старт принят, таймер идёт. | `0019_e2e-06-start-rejected.png`, `0020_e2e-06-retry-ready.png`, `0021_e2e-06-retry-started.png` |
| `E2E-17` | Реальный клик «Отвязать аккаунт» в `AccountScreen`: ровно один аутентифицированный `POST /mod/auth/logout`, локальные `refreshToken`/`tokenApi` очищены без вывода значений, меню показывает «Аккаунт не привязан», «Привязать аккаунт» и «Вы вышли». | `0022_e2e-17-account-before-logout.png`, `0023_e2e-17-account-unlinked.png` |

JUnit и метаданные Full-прогона: [TEST-client-full.xml](../speedruns-release-artifacts/03-menu-e2e/librium-speedruns/20261226T015946214Z-e642dc/26.3/junit/clientFullTest/TEST-client-full.xml), [game-checks-full.json](../speedruns-release-artifacts/03-menu-e2e/librium-speedruns/20261226T015946214Z-e642dc/26.3/logs/client/metadata/game-checks-full.json), [realtime-log-full.json](../speedruns-release-artifacts/03-menu-e2e/librium-speedruns/20261226T015946214Z-e642dc/26.3/logs/client/metadata/realtime-log-full.json), [latest.log](../speedruns-release-artifacts/03-menu-e2e/librium-speedruns/20261226T015946214Z-e642dc/26.3/logs/client/latest.log). Полный прогон: 200/200 тестов, Standard: 185/185.

### Визуальный baseline Full

`clientFullTest` в том же процессе снимает `full-854x480-main-menu.png`. Standard сохраняет восемь базовых PNG (главное меню, раздел Librium, экран кода, привязанный аккаунт, карточка задания, HUD, уведомление завершения, стабильное состояние после него) и PNG группы UI E2E 3Б. Версия и suite видны в структуре отчёта, Java/API — в `logs/client/metadata/session.json`, результаты каждой проверки — в `game-checks-<suite>.json`.

## Покрытие JaCoCo

`jacocoTestReport` объединяет `test.exec` и `integrationTest.exec`, формирует XML/HTML в `build/reports/jacoco/test`. Фактический срез Java-ядра (без клиентских классов Minecraft, отрисовки и GameTest):

| Компонент | Покрытие строк | Ориентир ТЗ |
|---|---:|---:|
| Вся измеряемая Java-логика | 94,4% | — |
| Конфигурация: `LibriumConfig` + `LibriumConfigStore` | 100% и 93,3% | ≥90% |
| Авторизация: `LibriumAuthManager` | 94,4% | ≥85% |
| Состояние испытания: `SpeedrunRun` + `RunData` | 100% | ≥90% |
| Таймер: `RunTimer` | 98,0% | ≥90% |
| Политика подключений | 100% | ≥90% |
| Сетевой клиент и ошибки: `LibriumApiClient`/`JdkHttpTransport` | 92,5% / 100% | ≥80% |
| Инвентарь: `TargetItemTracker` | 94,9% | ≥85% |

Итог по инструкциям — 91,6%, по ветвям — 73,7%. Это фактические показатели отчёта, а не жёсткие ворота сборки. Покрытие строк не означает автоматизацию всех пользовательских сценариев.

## Исправленные проблемы

- `LibriumService` совмещал загрузку/запись секрета и сеть. Хранилище выделено в `LibriumConfigStore` с атомарной заменой файла; повреждённая конфигурация не перезаписывается.
- Сетевой слой зависел от статического `HttpClient`. Выделен `LibriumApiClient` с внедряемым `Transport`; production использует HTTP/1.1, тесты — реальный loopback и управляемые сбои. Ответы проверяются до передачи в UI.
- Таймер жил в полях `LibriumService` и пересчитывался в UI. Введён монотонный `RunTimer`: он не идёт до подтверждения старта, замораживается при pause/finish, синхронизируется с сервером и сбрасывается.
- Получение цели зависело от `!busy` и понижения baseline. `TargetItemTracker` наблюдает инвентарь каждый тик, хранит суммарное количество как high-water baseline и допускает один логический финиш на запуск. Посторонний предмет, перемещение, drop/re-pick и повторные тики не дают ложный финиш; получение во время другого запроса ставит finish в очередь.
- `finish` при неопределённом сетевом исходе мог при повторном тике получить новый UUID. `IdempotentEventLedger` сохраняет `eventId`/reset `requestId` до подтверждённого ответа; немедленный транспортный повтор использует тот же ID. Стабильный ID и повтор после потерянного ответа проверены на реальном HTTP-соединении.
- Realtime-парсер был терпимее backend: принимал лишние поля, нестрогие UUID/время и превышение байтового лимита. `RealtimeProtocol` проверяет точный конверт, UTF-8 размер 8 KiB, UUID, timestamp, integer version и допустимые client hello/ACK.
- В 26.3 кнопки мыши нумеруются с 1, а не с 0; это выявлено и учтено в реальном GameTest.

## Что не автоматизировано или не доказано

Пункты ниже **не считаются успешно выполненными**. Для части правил есть модульные/интеграционные доказательства, но полный сценарий в настоящем клиенте отсутствует.

| Сценарий ТЗ | Фактический статус |
|---|---|
| E2E-01…06, 17 | Автоматизированы в UI E2E группе 3Б выше; `E2E-02` — алиас `FLOW-LATE-POLL`. |
| E2E-07/08 смерть, возрождение, повторный старт | Таймер/state machine покрыты; DeathScreen и respawn в клиенте не автоматизированы. |
| E2E-09 ручная отмена | Reset backend и state machine покрыты; подтверждение cancel в GameTest не нажималось. |
| E2E-10/11 выход, reconnect, продолжение | `ConnectionTransitionPolicy` и RUN-10/11/18 покрыты; разрыв реального клиента и возврат на сервер не автоматизированы. |
| E2E-12 переход измерения | CON-01…09 покрыты; реальный портал/transfer не автоматизирован. |
| E2E-13/14 потеря и восстановление API в забеге | HTTP-сбои/восстановление покрыты интеграционно; отказ API в середине реального забега не автоматизирован. |
| E2E-15 потерян ответ finish | Реальный потерянный HTTP-ответ с повтором того же ID покрыт интеграционно; обрыв именно в Minecraft-клиенте при finish не автоматизирован. |
| E2E-16 сохранённая авторизация после перезапуска | State machine и хранилище покрыты; повторный запуск клиента с тем же refresh token не автоматизирован. |
| E2E-18/19 Mod Menu и без него | Smoke выполнен без установленного Mod Menu. Наличие/отсутствие и экран настроек Mod Menu не проверялись в двух конфигурациях. |
| WebSocket в реальном клиенте | Full проверяет настоящий клиентский транспорт через тестовый loopback Netty WebSocket и REST-фикстур: WS-01…15 покрывают handshake, `client.hello`, REST sync, ACK, dedupe, reconnect, supersede 4000, revoke 4002/событие и новую привязку. Production `wss`/TLS, реальный backend и ветка `connection.revoked` с `reason=access_expired` (refresh + reconnect) в этом контуре не проверялись. |
| Визуальные Full-проверки | Сохранён только baseline 854×480. 1280×720, 1920×1080, несколько GUI Scale, русский/английский, длинные строки и resize после открытия экранов автоматически не проверялись. |
| Скриншоты смерти, Mod Menu | Не создавались. PNG ключевых ошибок UI E2E группы 3Б сохранены (`e2e-01-code-expired`, `e2e-03-empty-assignment-card`, `e2e-04-server-unavailable`, `e2e-06-start-rejected` и др.); смерти и Mod Menu не охвачены. |

Добавление сценария требует объективной проверки состояния реального клиента и нового JUnit-доказательства; ручной результат нельзя выдавать за автоматический.

## Добавление версии Minecraft

1. Создайте совместимую сборку мода и отдельные игровые адаптеры в её модуле.
2. Проверьте фактические Fabric Loader/API/Loom/Java и наличие совместимого Client GameTest.
3. Добавьте объект версии в `mod-ci.json`: `minecraft`, `java`, `loader`, `projectDirectory`, `gradleArgs`, `tasks`, `timeoutSeconds`.
4. Опишите создание собственных миров, логов, скриншотов и JUnit. Версия не считается поддерживаемой только по записи в JSON.
5. Выполните Standard для версии, затем Full по всей матрице; проверьте итоги всех версий и отсутствие оставшихся процессов.

## Ограничения среды

- Fabric Client GameTest 6.0.12 experimental: в 26.3 стартовый overlay задерживает ввод, а физические координаты мыши отличаются от GUI. Оба факта учтены в тестовом коде.
- В логах настоящего клиента есть несвязанные с модом сообщения: отсутствие PerfLib/OSHI, ошибка анонимного Realms JWT FabricMC и предупреждение Loom об Anisotropic Filtering 0. Это не ошибки Librium Speedruns; тест не скрывает их и не считает любую строку ERROR автоматическим провалом мода.
- Проверка выполнена на Windows 10 с видимым OpenGL-окном NVIDIA; отдельная виртуальная графика не создавалась.
- Инструментальное покрытие клиентского процесса не объединено с JaCoCo ядра.
