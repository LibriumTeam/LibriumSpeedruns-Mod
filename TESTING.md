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
| Quick | `assemble`, `test` | Сборка JAR и 138 модульных/контрактных JUnit-тестов; клиент не запускается. |
| Standard | `assemble`, `test`, `integrationTest`, `clientSmokeTest` | Локальный HTTP API, реальный Minecraft выбранной версии (26.3 или 26.4.1) и обязательный сквозной игровой сценарий. |
| Full | `assemble`, `test`, `integrationTest`, `clientFullTest`, `clientRestartMenuTest`, `jacocoTestReport` | Standard-проверки в одном клиентском процессе, второй процесс E2E-16/18, воспроизводимая visual matrix и совокупное покрытие. |

`clientFullTest` включает smoke и Standard flow в одну игровую сессию; отдельный клиент для повторения тех же проверок не запускается. Версия может переопределить задачи в `mod-ci.json`.

## Поддержка версий Minecraft

| Minecraft | Loader | Fabric API | Mod Menu (2-й профиль) | Gradle / Loom | Java | Проверки этапа 4 |
|---|---|---|---|---|---|---|
| 26.3 | 0.20.1 | 0.166.0+26.3 | 21.0.3 | 9.8.2 / 1.19.7 | 25+ (фактически JDK 26.0.1) | Standard 195/195, 114,32 с; QA Full 215/215 сохранён из этапа 3 |
| 26.4.1 | 0.20.1 | 0.170.1+26.4.1 | 22.0.0-rc.3 | 9.8.2 / 1.19.7 | 25+ (фактически JDK 26.0.1) | Quick 133/133; Standard 195/195, 117,71 с; предварительный Full 215/215, 223,4 с |
| 1.21.11 | 0.20.1 | 0.141.6+1.21.11 | 17.1.0-beta.2 (2-й профиль) | 9.8.2 / 1.17.21 (`fabric-loom-remap`, `officialMojangMappings`) | 21+ (фактически JDK 21.0.9) | Quick 138/138, 20,41 с; Standard 176/176, 71,01 с; Full 185/185, 111,62 с |
| 1.21.1 | 0.20.1 | 0.116.19+1.21.1 | 11.0.3 (2-й профиль) | 9.8.2 / 1.17.21 (`fabric-loom-remap`, `officialMojangMappings`) | 21+ (фактически JDK 21.0.9) | Quick 138/138, 19,02 с; Standard 177/177, 76,17 с; Full 187/187, 124,05 с |
| 1.20.1 | 0.20.1 | 0.92.13+1.20.1 | 7.2.2 (2-й профиль) | 9.8.2 / 1.17.21 (`fabric-loom-remap`, `officialMojangMappings`) | сборка 21+ (JDK 21.0.9), runtime 17+ (JDK 17.0.12) | Quick 138/138, 26,78 с; Standard 177/177, 81,39 с; Full 188/188, 128,12 с |

Обе версии собираются из общего проекта: параметры `-Pminecraft_version`, `-Pfabric_api_version` и `-Pmodmenu_version` заданы в `mod-ci.json`. Отличаются только тонкие адаптеры клиентского API в `src/compat/<версия>/java`; общий код, ресурсы и тесты остались общими. `fabric.mod.json` продукта и тестовых модов раскрывает точную версию Minecraft соответствующей сборки, а версия продукта берётся из единственного источника `gradle.properties` (сейчас `1.2.0`). GameTest и второй Mod Menu профиль работают в отдельных версионных каталогах `build/run/<версия>/clientGameTest`, `build/run/<версия>/clientGameTestMenu` и `build/run/<версия>/client-metadata`. Фактические версии Minecraft/мода/Loader/Fabric API/Java записываются клиентом в `runtime-<suite>.json`, `restart-menu-observations.json` и `visual-matrix.json`; `GAME-02` независимо сверяет `modVersion` из Fabric metadata, а `WS-02` — `modVersion` из `client.hello` с ожидаемой версией из Gradle system property. Тестовые фикстуры и `client.hello` берут версию Minecraft из запущенного клиента, а не из захардкоженного значения 26.3.

Артефакты этапа 4 (`-ReportDir C:/Users/Ndendena/Documents/ChatGPT/DEV/speedruns-release-artifacts/04-compatibility`):

- Quick 26.4.1: `20261226T031735897Z-e6c787`, [summary.md](../speedruns-release-artifacts/04-compatibility/librium-speedruns/20261226T031735897Z-e6c787/summary.md).
- Standard 26.4.1: `20261226T031957615Z-614b54`, [summary.md](../speedruns-release-artifacts/04-compatibility/librium-speedruns/20261226T031957615Z-614b54/summary.md), [runtime-smoke.json](../speedruns-release-artifacts/04-compatibility/librium-speedruns/20261226T031957615Z-614b54/26.4.1/logs/client/metadata/runtime-smoke.json), [latest.log](../speedruns-release-artifacts/04-compatibility/librium-speedruns/20261226T031957615Z-614b54/26.4.1/logs/client/latest.log), [JAR](../speedruns-release-artifacts/04-compatibility/librium-speedruns/20261226T031957615Z-614b54/build-artifacts/26.4.1/speedruns-mod-26.4.1-1.0.2.jar). В JAR точное `"minecraft": "26.4.1"`, тестовых классов и Mod Menu внутри нет.
- Standard 26.3 (после общих изменений): `20261226T032205163Z-282afc`, [summary.md](../speedruns-release-artifacts/04-compatibility/librium-speedruns/20261226T032205163Z-282afc/summary.md), [JAR](../speedruns-release-artifacts/04-compatibility/librium-speedruns/20261226T032205163Z-282afc/build-artifacts/26.3/speedruns-mod-26.3-1.0.2.jar) с `"minecraft": "26.3"`.
- Предварительный Full 26.4.1 на рабочей (dirty) ревизии: `20261226T032451217Z-711884`, [summary.md](../speedruns-release-artifacts/04-compatibility/librium-speedruns/20261226T032451217Z-711884/summary.md), 215/215, `clientFullTest` 144,10 с + `clientRestartMenuTest` 37,42 с; [runtime-menu.json](../speedruns-release-artifacts/04-compatibility/librium-speedruns/20261226T032451217Z-711884/26.4.1/logs/client/metadata/runtime-menu.json) подтверждает Mod Menu 22.0.0-rc.3, [visual-matrix.json](../speedruns-release-artifacts/04-compatibility/librium-speedruns/20261226T032451217Z-711884/26.4.1/logs/client/metadata/visual-matrix.json) — 28 ячеек без ошибок. Финальный Full на чистой ревизии по матрице 26.3 + 26.4.1 выполняет этап 5 после ревью и коммита.
- Первый красный Standard 26.4.1 (`20261226T031759718Z-d7a783`, 158/159): Loom-ран `clientGameTest` ещё использовал общий `build/run/clientGameTest` с сохранённой refresh-конфигурацией прошлого запуска, поэтому кнопка называлась «Проверить аккаунт» вместо «Привязать аккаунт». Исправлено разделением версионных run-каталогов; после этого Standard и Full зелёные.

### Нативная сборка Minecraft 1.21.11 + Fabric (Java 21, remapping Loom)

- Исходная несовместимость корневой сборки зафиксирована в [BASELINE.md](../speedruns-native-artifacts/01-1.21.11/BASELINE.md): корневой `build.gradle` применяет `net.fabricmc.fabric-loom` 1.19.7 без remap, требует Java 25 и использует клиентские API 26.x; `ports/` и нативная версия 1.21.11 в `mod-ci.json` отсутствовали.
- Отдельная сборка `ports/fabric-1.21.11` использует собственный Gradle Wrapper 9.8.2, JDK 21 (фактически 21.0.9), `net.fabricmc.fabric-loom-remap` 1.17.21 и `loom.officialMojangMappings()`. Java-ядро, протокол/контракт, ресурсы, клиентские исходники, unit- и integration-тесты переиспользуются из корня через `sourceSets`; отличия изолированы в тонких адаптерах `src/compat/1.21.11` (`UiGraphics`, `CompatScreen`, `ClientCompat`, `ItemCompat`, `ClientEventsCompat`). Общий код менялся только в точках версионных API: `UiGraphics`/`CompatScreen` для `GuiGraphics`/`Screen.render`, `ClientCompat` для `Minecraft.setScreen/screen`, `Gui`/клавиш/`Screens.getButtons`, `ItemCompat` для `Holder.Reference.isBound`, общий `ClientRuntime.minimumJavaVersion()` (по умолчанию 25, для порта задаётся 21). Для заголовка главного меню в 1.21.11 используется поздняя фаза `ScreenEvents.AFTER_INIT`, чтобы кнопка Librium не пересекалась с кнопкой Mod Menu.
- Сборка даёт отдельный remapped JAR `ports/fabric-1.21.11/build/libs/speedruns-mod-1.21.11-1.2.0.jar` с точным `"minecraft": "1.21.11"` и `"java": ">=21"`; тестовые source set, `LocalLibriumBackend`, `SeededLoopbackFixture`, ViaFabricPlus/ViaProxy, Mod Menu и его зависимости в JAR не входят. Mod Menu 17.1.0-beta.2 подключается только как `modGametestmenuRuntimeOnly` во втором изолированном процессе `clientRestartMenuTest`.
- Нативные проверки: `src/gametest` в порту содержит `NativeClientGameTest` (smoke, UI-привязка тестового аккаунта, карточка `minecraft:diorite_slab` с проверкой модели/имени, временный локальный Fabric server 1.21.11 + server mixin, запрет `start` до реального входа, HUD/монотонный таймер, посторонний `minecraft:dirt` без finish, реальный disconnect/pause и reconnect с тем же `runId`, ровно один accepted finish с `targetId=minecraft:diorite_slab`, отсутствие дублей, HTTP fallback `WS-01`), а в Full — `WS-02…06, WS-08` через реальный WebSocket loopback. `gametestmenu/MenuProfileGameTest` повторяет E2E-16 (refresh-only restart второго процесса) и E2E-18 (Mod Menu entrypoint).
- Команды (из `Minecraft-Mod-CI`, PowerShell 7: `pwsh -NoProfile -File .\test.ps1 ...`; либо `./test.ps1` в pwsh):
  - `.\test.ps1 -Project '<path-to-speedruns-release>' -Mode quick -Version 1.21.11`
  - `.\test.ps1 -Project '<path-to-speedruns-release>' -Mode standard -Version 1.21.11`
  - `.\test.ps1 -Project '<path-to-speedruns-release>' -Mode full -Version 1.21.11`
  - Прямая сборка: `cd ports/fabric-1.21.11 && ./gradlew.bat --no-configuration-cache assemble` (JDK 21).
- Артефакты (только под `../speedruns-native-artifacts/01-1.21.11`): Quick `20261226T092519701Z-3b5e67` (138/138, 20,41 с), Standard `20261226T092555031Z-20c3b1` (176/176, 71,01 с), Full `20261226T092715176Z-725494` (185/185, 111,62 с; `clientFullTest` 23+shutdown, `clientRestartMenuTest` 2+shutdown, `jacocoTestReport`), `build-artifacts/1.21.11/speedruns-mod-1.21.11-1.2.0.jar`, `junit/`, `logs/`, `screenshots/` включая `menu-profile/`, `metadata/runtime-*.json`, `native-observations.json`, `game-checks-*.json`, `restart-menu-observations.json`. Регрессия 26.x после общих изменений: Standard 26.3 `20261226T092916963Z-b8f7a9` (200/200) и Standard 26.4.1 `20261226T093132283Z-9fc7f9` (200/200) в `01-1.21.11/regression-26.3` и `01-1.21.11/regression-26.4.1`. Сводный отчёт, команды, версии зависимостей и ограничения — [REPORT.md](../speedruns-native-artifacts/01-1.21.11/REPORT.md).
- Границы нативного пакета 1.21.11: проверены только 1.21.11 + Fabric на loopback-фикстурах и локальном Fabric dedicated server 1.21.11; production API, реальные аккаунты/токены и production `.minecraft` не использовались. ViaFabricPlus/ViaProxy и внешние vanilla-серверы в этом пакете не проверялись; `fabric-client-gametest-api-v1` 4.3.5 experimental; Loom 1.17 требует явных ASM/sponge-mixin/mixinextras библиотек в classpath порта. Для 1.21.11 не запускался полный visual matrix 26.x; сохранены PNG ключевых состояний нативного сценария.

### Нативная сборка Minecraft 1.21.1 + Fabric (Java 21, remapping Loom, standalone test mod)

- Отдельный порт `ports/fabric-1.21.1` использует Gradle Wrapper 9.8.2, JDK 21 (фактически 21.0.9), `net.fabricmc.fabric-loom-remap` 1.17.21, `loom.officialMojangMappings()`, Fabric Loader 0.20.1 и Fabric API 0.116.19+1.21.1. Общий build/config и клиентский код переиспользуются: `ports/fabric-native-common.gradle` (общая часть), `ports/fabric-native-gametest.gradle` (режим 1.21.11) и `ports/fabric-native-standalone.gradle` (режим 1.21.1). Версия и группа продукта читаются из корневого `gradle.properties`; локальный `version` в портах не дублируется.
- Клиентский API-адаптер 1.21.1 лежит в `src/compat/1.21.1`: `CompatId` (`ResourceLocation`), `CompatScreen`/`UiGraphics`/`GuiCompat` (`GuiGraphics`, `Screen.render`, `blit`, `PlayerFaceRenderer`), `ClientCompat` (`KeyBindingHelper`, `Skins.lookupInsecure`, 3-аргументный `ServerStatusPinger.pingServer`, инвентарь, звук), `ClientEventsCompat` (`ScreenEvents.afterRender`, `HudRenderCallback`) и `ItemCompat`. Общий клиент переведён на `CompatId` и тонкие compat-методы; 26.3/26.4.1/1.21.11 сохраняют свои адаптеры. Для 1.21.1 заголовок `TitleScreen` регистрируется в поздней фазе `ScreenEvents.AFTER_INIT`, чтобы кнопка `Librium Speedruns` не пересекалась с кнопкой `Mods` Mod Menu 11.0.3.
- В Fabric API 0.116.19+1.21.1 нет Fabric Client GameTest API, поэтому используется переиспользуемый test-only Fabric клиентский мод (`ports/fabric-1.21.1/src/standalone` и отдельный `src/standalonemenu` для второго профиля): он живёт в реальном клиенте, ждёт реальные клиентские тики, кликает через настоящие `MouseHandler.onMove/onPress` и `KeyboardHandler`, пишет JUnit XML, PNG, JSON-наблюдения и логи, а также завершает клиент по итогам. Тестовые классы и ресурсы в релизный JAR не входят.
- Сценарии Standard/Full повторяют 1.21.11: `SAFETY-LOOPBACK` (fail-fast до любых кликов), `GAME-01…04/06…08`, `E2E-19`, `NATIVE-UI-PAIR`, `WS-01`, карточка и иконка `minecraft:diorite_slab`, запуск локального официального vanilla dedicated server 1.21.1 (SHA-1 `59353fb40c36d304f2035d51e7d6e6baa98dc05c`, `127.0.0.1:25575`, `online-mode=false`, команды через stdin), вход и `start` только после реального join, HUD/монотонный таймер, `minecraft:dirt` без finish, реальный disconnect/pause/reconnect с тем же `runId`, ровно один accepted finish с `targetId=minecraft:diorite_slab`, отсутствие дублей; в Full — `WS-02…06, WS-08` через реальный WebSocket loopback. Второй процесс `clientRestartMenuTest` с runtime-only Mod Menu 11.0.3 проверяет `E2E-16` (refresh-only restart) и `E2E-18` (вход в настройки Librium через реальный Mod Menu icon-кнопку `configureButton` и `parent=ModsScreen`). Итого Standard/Full содержат дополнительную именованную проверку `SAFETY-LOOPBACK`: 177/177 и 187/187.
- Fail-fast защита: Gradle перед запуском клиента очищает изолированный run-каталог, записывает и проверяет loopback-only `config/librium-speedruns.json` именно в фактический runDir, `options.txt` без onboarding-экрана, `server/server.properties` только с `127.0.0.1:25575/online-mode=false` и SHA-1/размер официального server JAR. В клиенте `SAFETY-LOOPBACK` до первого клика сверяет фактический `FabricLoader` gameDir/config (через `Files.isSameFile` для существующих каталогов), ключи конфига, эффективные `LibriumService.site/api/tokenApi`, отсутствие начальной сессии (или refresh-only сессию в menu-профиле) и локальный адрес сервера. Production API, пользовательские `.minecraft`, аккаунты и токены не используются. Штатный `runClient` не перехватывается guard-ом; он действует только в тестовых run-профилях. Server JAR берётся из явного `-PmodCiServerJar`, локального Loom cache или официального Mojang URL с обязательной проверкой SHA-1/размера; свойства `official_server_sha1`/`official_server_size` заданы в `ports/fabric-1.21.1/gradle.properties` и передаются в JVM свойства SafetyGuard. При таймауте штатного завершения тестового клиента driver логирует timeout и завершает процесс с `System.exit(1)`.
- Особенности 1.21.1: официальный vanilla dedicated server 1.21.1 не загружает серверный Fabric mixin продукта, поэтому `MixinProbe.serverLoadObserved` в этом порту не проверяется (клиентский `MixinProbe.clientRunObserved` проверяется в `GAME-04`); `netty-codec-http:4.1.97.Final` добавлен только в test/integration classpath для loopback WebSocket-фикстуры и отсутствует в релизном JAR; `Minecraft.disconnect` очищает очередь клиентских задач, поэтому standalone-harness повторяет безопасные `onClient`-опросы после `dropAllTasks()`.
- Команды (из `Minecraft-Mod-CI`, PowerShell 7: `pwsh -NoProfile -File .\test.ps1 ...`):
  - `.\test.ps1 -Project '<path-to-speedruns-release>' -Mode quick -Version 1.21.1`
  - `.\test.ps1 -Project '<path-to-speedruns-release>' -Mode standard -Version 1.21.1`
  - `.\test.ps1 -Project '<path-to-speedruns-release>' -Mode full -Version 1.21.1`
  - Прямая сборка: `cd ports/fabric-1.21.1 && ./gradlew.bat --no-configuration-cache assemble` (JDK 21).
- Артефакты (только под `../speedruns-native-artifacts/02-1.21.1`): Quick `20261226T102810019Z-13a692` (138/138, 19,02 с), Standard `20261226T102841505Z-e98182` (177/177, 76,17 с), Full `20261226T104200885Z-ba8842` (187/187, 124,05 с; `clientFullTest` 56,09 с, `clientRestartMenuTest` 29,78 с, `jacocoTestReport` 11,56 с), `JAR-AUDIT.txt`, `versions.json`, `commands.txt`, `REPORT.md`; в Full: 23 PNG (19 basic + 4 menu-profile), JUnit `clientFullTest`/`clientMenuTest`, логи клиента и `standalone-server.log`, метаданные `runtime-full.json`, `runtime-menu.json`, `native-observations.json`, `restart-menu-observations.json`, `game-checks-*.json`, `session*.json`, покрытие JaCoCo. Регрессии после общих правок: 1.21.11 Quick `20261226T103208022Z-22f78d` (138/138), 1.21.11 Standard `20261226T103413818Z-59f31f` (176/176), 26.3 Standard `20261226T103229842Z-625606` (200/200), 26.4.1 Quick `20261226T103526918Z-eee1a4` (138/138) в соответствующих подкаталогах `regression-*`.
- Границы пакета 1.21.1: проверены только 1.21.1 + Fabric и официальный vanilla dedicated server 1.21.1 на loopback; ViaFabricPlus/ViaProxy, внешние серверы, production API/аккаунты и полный visual matrix 26.x не проверялись. Mod Menu 11.0.3 — beta-совместимый второй профиль только для E2E-16/E2E-18; его icon-кнопка конфигурации отличается от подписанной кнопки более новых версий. Следующие версии очереди (1.18.2, 1.16.5, 1.12.2) не запускались.

### Нативная сборка Minecraft 1.20.1 + Fabric (Java 17 runtime, remapping Loom, standalone test mod)

- Отдельный порт `ports/fabric-1.20.1` использует Gradle Wrapper 9.8.2, `net.fabricmc.fabric-loom-remap` 1.17.21, `loom.officialMojangMappings()`, Fabric Loader 0.20.1, Fabric API 0.92.13+1.20.1. Gradle/Loom в CI идут на JDK 21 (`"java": 21`), компиляция продукта — `--release 17` (major 61), а клиент, standalone UI suite, seeded fixture и dedicated server исполняются на Java 17 toolchain; это подтверждают `runtime-*.json` (`javaVersion=17.0.12`, `minimumJavaVersion=17`) и логи (`javaHome=...jdk-17`).
- Общие `fabric-native-common.gradle`, `fabric-native-standalone.gradle`, Java-ядро, REST/WS-контракт, UI, тесты и standalone harness из `ports/fabric-1.21.1` переиспользуются; отличия API 1.20.1 вынесены в `src/compat/1.20.1` и тонкие compat-методы (`ServerPingState`, `createServerData`, `startConnecting`, skin/face/sprite, звук). `compatibilityLevel` mixin-конфигов раскрывается из `java_version` порта (`JAVA_17`). Тестовая `LocalLibriumBackend` использует Java 17-совместимый cached thread pool; тестовый `netty-codec-http` — `4.1.82.Final` вровень с игровым Netty. Mod Menu 7.2.2 подключается только в test-only menu-профиле (`E2E-16`/`E2E-18`); его отличия (карта `modHasConfigScreen`, кнопка Configure `ModsScreen$1`) подтверждены GUI-test и обработаны в общем harness.
- Проверки: `SAFETY-LOOPBACK` до любых кликов, `GAME-01…04/06…08`, `E2E-19`, `NATIVE-UI-PAIR`, `WS-01`, карточка/иконка `minecraft:diorite_slab`, официальный vanilla dedicated server 1.20.1 на `127.0.0.1:25575` (`online-mode=false`, SHA-1 `84194a2f286ef7c14ed7ce0090dba59902951553`), вход и `start` только после join, HUD/таймер, `minecraft:dirt` без finish, disconnect/pause/reconnect с тем же `runId`, ровно один accepted finish с `targetId=minecraft:diorite_slab`; в Full — `WS-02…06, WS-08` через реальный WebSocket loopback, отдельный menu-процесс с Mod Menu 7.2.2.
- Команды: `.\test.ps1 -Project '<path-to-speedruns-release>' -Mode quick|standard|full -Version 1.20.1`; прямая сборка: `cd ports/fabric-1.20.1 && ./gradlew.bat --no-configuration-cache assemble` (JDK 21); сервер берётся общим `prepareStandaloneServerJar` (`-PmodCiServerJar` / Loom cache / официальный URL с проверкой SHA-1/размера).
- Артефакты (только под `../speedruns-native-artifacts/03-1.20.1`): Quick `20261226T111707643Z-bb8767` (138/138, 26,78 с), Standard `20261226T111751858Z-ac5ac8` (177/177, 81,39 с), исторический Full до визуальной правки `20261226T111933455Z-0f2635` (187/187, 130,80 с), приёмочный Full после правки `20261226T114539521Z-e6bcf3` (188/188, 128,12 с; `clientFullTest` 57,85 с, `clientRestartMenuTest` 30,54 с, `jacocoTestReport` 12,46 с; добавлена проверка `NATIVE-UI-BACKGROUND`), `JAR-AUDIT.txt`, `versions.json`, `commands.txt`, `REPORT.md`, `OBSERVATIONS.md`, `after/`; в Full — 23 PNG (19 + 4 menu-profile), JUnit, логи клиента/`standalone-server.log`, `runtime-*.json`, `native-observations.json`, `restart-menu-observations.json`, `game-checks-*.json`, `session*.json`, покрытие JaCoCo; JAR 262535 байт, 94/94 классов major 61, `"minecraft": "1.20.1"`, `"java": ">=17"`, без тестовых классов и Mod Menu. В 1.20.1 `CompatScreen` явно рисует штатный `renderBackground` до `super.render` (в 1.20.1 `Screen.render` только рисует `renderables`); независимый кадр до правки — `codex-visual-before/1.20.1-assignment-ui-overlap.png`. Регрессии после общих правок: 1.21.1 Full `20261226T112339880Z-eb1d1c` (187/187), 1.21.11 Standard `20261226T112606762Z-268849` (176/176), 26.3 Standard `20261226T112759883Z-efa806` (200/200), 26.4.1 Standard `20261226T113007460Z-0da5c5` (200/200) в соответствующих `regression-*`. Сводный отчёт, доказательства и ограничения — [REPORT.md](../speedruns-native-artifacts/03-1.20.1/REPORT.md) и [OBSERVATIONS.md](../speedruns-native-artifacts/03-1.20.1/OBSERVATIONS.md).

## Opt-in профиль vanilla control servers (Minecraft 26.4.1 + ViaFabricPlus 5.2.2)

Изолированный клиентский профиль проверяет подключение современного клиента 26.4.1 + Fabric Loader 0.20.1 к официальным vanilla dedicated servers 1.8.8, 1.13.2, 1.20.5 и 26.3 без VFP (отрицательный контроль 1.8.8) и с runtime-only ViaFabricPlus 5.2.2 (протоколы 47 / 404 / 766 / 777). Обычные `Quick`/`Standard`/`Full` задачи VFP не загружают, релизный JAR тестовых классов и VFP не содержит. Для 1.8.8 зависимости скачиваются из официальных URL в `build/compat1888/downloads` (или `-Pspeedruns.compatCacheDir=<existing>`). Для 1.13.2/1.20.5/26.3 официальные URL, SHA-1, размер и требуемая Java зафиксированы в `gradle/compat-control-servers.json` (не входит в ресурсы релизного JAR); при явном scenario проверенный jar берётся из локального `build/compat-controls` или скачивается туда из официального URL. Внешняя папка по умолчанию не требуется; явные переопределения `-Pspeedruns.compatControlDir=<existing>` и `-Pspeedruns.compatControlManifest=<file>` сохранены. Скачивание выполняется только задачами явной подготовки opt-in профиля; обычная конфигурация и задачи Quick/Standard/Full без такого scenario не обращаются к Mojang. Запуск только на loopback, тестовые данные и порты уникальны для каждого прогона, серверный процесс останавливается только созданный тестом.

```powershell
# из Minecraft-Mod-CI; ReportDir опционален
.\test.ps1 -Project '<path-to-speedruns-release>' -Mode standard -Version 26.4.1 -Scenario COMPAT-1888
.\test.ps1 -Project '<path-to-speedruns-release>' -Mode standard -Version 26.4.1 -Scenario COMPAT-1888-LEGACY
.\test.ps1 -Project '<path-to-speedruns-release>' -Mode standard -Version 26.4.1 -Scenario COMPAT-1132
.\test.ps1 -Project '<path-to-speedruns-release>' -Mode standard -Version 26.4.1 -Scenario COMPAT-1205
.\test.ps1 -Project '<path-to-speedruns-release>' -Mode standard -Version 26.4.1 -Scenario COMPAT-263
.\test.ps1 -Project '<path-to-speedruns-release>' -Mode standard -Version 26.4.1 -Scenario COMPAT-ERAS

# прямой запуск Gradle-задач (нужен JDK 26 и -P аргументы версии 26.4.1)
./gradlew.bat --no-configuration-cache clientCompat1888DirectTest clientCompat1888VfpTest clientCompat1888LegacyTest -Pminecraft_version=26.4.1 -Pfabric_api_version=0.170.1+26.4.1 -Pmodmenu_version=22.0.0-rc.3
./gradlew.bat --no-configuration-cache clientCompat1132Test clientCompat1205Test clientCompat263Test -Pminecraft_version=26.4.1 -Pfabric_api_version=0.170.1+26.4.1 -Pmodmenu_version=22.0.0-rc.3
```

- `COMPAT-1888`: direct control (без VFP → `DisconnectedScreen`), VFP diamond card/start/negative `stone 1 3` → modern `diorite` + finish, и legacy `minecraft:grass` 1.8.8 `2:0` → modern `grass_block` с server `targetId=minecraft:grass`.
- `COMPAT-1888-LEGACY`: быстрый отдельный зелёный прогон legacy grass (`clientCompat1888LegacyTest`).
- `COMPAT-1132` / `COMPAT-1205` / `COMPAT-263`: параметризованный VFP-профиль по таблице целей — 1.13.2 (`v1_13_2`, `minecraft:diamond`), 1.20.5 (`v1_20_5`, `minecraft:diamond_sword`), 26.3 (`v26_3`, `minecraft:diamond_pickaxe`); у каждой пары свой run dir, JUnit, JSON наблюдений (включая выбранный protocol и serverVersion), PNG карточки/HUD/финиша и серверный лог. `COMPAT-ERAS` объединяет три пары последовательно.
- Правило клиентской идентичности: только для стабильных каталожных версий `1.8…1.12` (включая патчи, без snapshot/pre-release) `minecraft:grass` отображается в `minecraft:grass_block`; backend `targetId`/finish JSON не переписываются. Пустая/невалидная/неизвестная версия и `1.13+` алиас не применяют; диоритовая плита, diamond, `short_grass`/air/неизвестные id не подменяют цель.
- VFP 5.2.2 SHA-256 `2b31db83c5768d4ece66dd920d00e7c127ca1d1bb3a7d3ffe729def3b7647d7b`; vanilla 1.8.8 server SHA-1 `5fafba3f58c40dc51b5c3ca72a98f62dfdae1db7` (SHA-256 `39aef720dc5309476f56f2e96a516f3dd3041bbbf442cbfd47d63acbd06af31e`).

### Маршруты 26.3 + VFP 5.1.5 и 26.4.1 + ViaProxy 3.5.1

- **26.3 + ViaFabricPlus 5.1.5 → официальный vanilla 1.8.8**: клиент Minecraft `26.3`, Fabric Loader `0.20.1`, Fabric API `0.166.0+26.3`, runtime-only ViaFabricPlus `5.1.5` (client-only; published для 26.3; `ViaFabricPlus-5.1.5.jar`, SHA-256 `a7806768a98ac86ffd573b21d5f04be19da4beb8a17b44b0bbf3e6c61f80d9a6`, URL `https://cdn.modrinth.com/data/rIC2XJV4/versions/ddMWr0Wr/ViaFabricPlus-5.1.5.jar`; по умолчанию скачивается в локальный `build/compat-controls`, явный `-Pspeedruns.compatControlDir` может указать готовый jar/метаданные). Публичный API VFP выбирает `ProtocolVersion.v1_8` (protocol 47); сценарий diamond проверяет карточку/ID/иконку, вход в мир 1.8.8, посторонний `stone 1 3` → diorite без finish и один finish diamond; legacy grass 2:0 также проверяется на 26.3. Команды:

```powershell
.\test.ps1 -Project '<path-to-speedruns-release>' -Mode standard -Version 26.3 -Scenario COMPAT-263-VFP
.\test.ps1 -Project '<path-to-speedruns-release>' -Mode standard -Version 26.3 -Scenario COMPAT-263-VFP-DIAMOND
.\test.ps1 -Project '<path-to-speedruns-release>' -Mode standard -Version 26.3 -Scenario COMPAT-263-VFP-LEGACY
# Gradle напрямую: clientCompat263Vfp1515DiamondTest, clientCompat263Vfp1515LegacyTest, clientCompat263Vfp1515Test
```

- **26.4.1 без ViaFabricPlus → standalone ViaProxy 3.5.1 → official vanilla 1.8.8**: клиент Minecraft `26.4.1`, Fabric Loader `0.20.1`, Fabric API `0.170.1+26.4.1`, без VFP на classpath; ViaProxy `3.5.1` (`ViaProxy-3.5.1.jar`, SHA-256 `d2e5a69bea90e3b5d9e1c8be182070f9af22b008d1ba2ddae998bd3961be660c`, URL `https://github.com/ViaVersion/ViaProxy/releases/download/v3.5.1/ViaProxy-3.5.1.jar`; по умолчанию скачивается в локальный `build/compat-controls`, явный `-Pspeedruns.compatControlDir` может указать готовый jar/метаданные) запускается отдельным процессом на loopback:

```powershell
java -jar ViaProxy-3.5.1.jar cli --bind-address 127.0.0.1:<proxyPort> `
  --backend-address 127.0.0.1:<backendPort> --backend-version 1.8.8 --auth-method NONE
.\test.ps1 -Project '<path-to-speedruns-release>' -Mode standard -Version 26.4.1 -Scenario COMPAT-PROXY-1888
```

  Клиент подключается только к `127.0.0.1:<proxyPort>`; backend слушает `127.0.0.1:<backendPort>`; `--auth-method NONE` и `online-mode=false` используются только для изолированной fixture, реальные аккаунты не применяются; флаги подавления ошибок пакетов (`suppress-packet-errors`/`ignore-protocol-translation-errors`) не включаются. Сценарий проверяет адрес подключения, join на backend в лог 1.8.8, отсутствие VFP, server-side `kick`, ровно одну pause с тем же runId, повторный вход через Librium UI, продолжение того же забега, отсутствие finish от `dirt` и один finish diamond с отсутствием повторов.

- **Модовые серверы**: существующий Standard (`FLOW-06`, `GAME-04`) уже подтверждает нативный Fabric server mixin `ExampleMixin` (`MinecraftServer.loadLevel` → `MixinProbe.markServerLoad`, проверка `MixinProbe.serverLoadObserved()` в `SpeedrunsClientGameTest`). Подходящей уже доступной fixture с обязательным серверным модом/каналом в репозитории нет, поэтому отдельный modpack не создавался; vanilla ViaFabricPlus/ViaProxy не заменяет серверный мод или modded channel, для такой пары потребуется отдельная fixture с одинаковым модом/каналом на клиенте и сервере и фиксация границ модпака.
- **Известное ограничение VFP 5.2.2**: независимый чистый 1.8.8 VFP-прогон один раз оборвался в `forceSendKeepAlive` с отсутствующим outbound pipeline (повтор 24/24; артефакты `03-grass/codex-clean`). Положительный ViaProxy-маршрут является независимой альтернативной конфигурацией и не объявляет эту причину устранённой.

### Матрица подтверждённых режимов и границы

| Режим | Клиент | Сервер / транспорт | Подтверждённые результаты |
|---|---|---|---|
| Нативная сборка 26.3 | Minecraft 26.3, Fabric Loader 0.20.1, Fabric API 0.166.0+26.3; Mod Menu 21.0.3 опционально | Локальный временный Fabric dedicated server | Quick 138/138 (`05-routes`, `06-candidate`); Standard и QA Full подтверждены в принятых отчётах этапов 3–4; релизный JAR 26.3 (1.2.0) |
| Нативная сборка 26.4.1 | Minecraft 26.4.1, Fabric Loader 0.20.1, Fabric API 0.170.1+26.4.1; Mod Menu 22.0.0-rc.3 опционально | Локальный временный Fabric dedicated server | Quick 138/138 (`05-routes`, `06-candidate`); Standard 200/200 (`04-eras`) и предварительный Full 215/215 (архив этапа 4); релизный JAR 26.4.1 (1.2.0) |
| Прямой отрицательный контроль | Minecraft 26.4.1 без ViaFabricPlus | Официальный vanilla dedicated server 1.8.8 | Подключение отклоняется (`DisconnectedScreen`), `start` не отправляется; `COMPAT-1888`, `04-eras` |
| ViaFabricPlus 5.2.2 | Minecraft 26.4.1 + runtime-only ViaFabricPlus 5.2.2 | Официальные vanilla dedicated servers 1.8.8, 1.13.2, 1.20.5, 26.3 | Протоколы 47 / 404 / 766 / 777; `COMPAT-1888` 24/24 и `COMPAT-ERAS` 27/27 (`04-eras`) |
| ViaFabricPlus 5.1.5 | Minecraft 26.3 + runtime-only ViaFabricPlus 5.1.5 | Официальный vanilla dedicated server 1.8.8 | Protocol 47; diamond и legacy grass 2:0; `COMPAT-263-VFP` 18/18 (`05-routes`) |
| ViaProxy 3.5.1 | Minecraft 26.4.1 без ViaFabricPlus + standalone ViaProxy 3.5.1 | Официальный vanilla dedicated server 1.8.8 | Frontend/backend только loopback, kick → одна pause → reconnect через Librium UI → тот же `runId` → один finish; `COMPAT-PROXY-1888` 11/11 (`05-routes`) |

Границы репрезентативности: проверены только перечисленные версии и официальные vanilla dedicated servers на loopback с тестовыми данными (`Player0`/`TestRunner`), без production API и реальных аккаунтов; публичные серверы, другие версии и произвольные модпаки не проверялись. Модовый сервер с обязательным серверным модом/каналом не проверялся: Standard подтверждает только нативный Fabric server mixin `ExampleMixin`, для такой пары нужна отдельная fixture; у известных сторонних modpacks статус неподтверждён. ViaFabricPlus и ViaProxy подключаются только в opt-in test-профилях и в релизный JAR не входят.

Наблюдавшийся сбой VFP 5.2.2 (`forceSendKeepAlive`, отсутствующий outbound pipeline; однократный обрыв чистого 1.8.8 прогона, повтор 24/24, `03-grass/codex-clean`) не объявляется устранённым; ViaProxy 3.5.1 — независимая альтернативная конфигурация.

## Модульные и контрактные тесты — 138

`src/test/java`, JUnit Jupiter 5.13.4. Каждый ID из ТЗ — отдельный JUnit-тест или параметризованный набор с tag для `-Scenario`.

| Область | Класс | Сценарии |
|---|---|---:|
| Конфигурация | `LibriumConfigTest` | CFG-01…12 |
| Авторизация | `LibriumAuthManagerTest` | AUTH-01…14 |
| Состояние испытания | `SpeedrunRunTest` | RUN-01…18 |
| Таймер | `RunTimerTest` | TIME-01…11 |
| Инвентарь и цель | `TargetItemTrackerTest` | ITEM-01…12 |
| Клиентская идентичность цели | `TargetIdentityTest` | legacy grass boundaries, empty/invalid version, short_grass/air/unknown, diorite_slab/diamond |
| Политика миров | `ConnectionTransitionPolicyTest` | CON-01…09 |
| Realtime-протокол, backoff, dedupe, UI-политика | `RealtimePolicyTest` | контракт текущего WebSocket |

Прежние автономные `transitionTest` перенесены в JUnit без удаления проверок. Дополнительно проверяются строгий JSON-конверт, UUID/время событий, UTF-8 лимит 8 KiB, допустимые ACK, повторы и отмена.

Управляемые компоненты находятся в основном source set и используются клиентом: `LibriumConfigStore` (атомарная запись и миграция), `LibriumApiClient`/`JdkHttpTransport`, `RunTimer`, `TargetItemTracker`, `IdempotentEventLedger`, `RunData`. `LibriumAuthManager` и `SpeedrunRun` — независимые эталонные state machine для проверки контракта; полный переход `LibriumService` на них не выполнялся, чтобы не переписывать рабочий клиент.

## Интеграционные тесты API — 20

`src/integrationTest/java`, `ApiIntegrationTest` + `LocalLibriumBackend`. Сервер слушает только loopback и хранит состояние: одноразовые коды, ротацию refresh, отзыв, лимит устройств, выданное задание, старт, heartbeat, паузу, продолжение, финиш, error codes и идемпотентные квитанции.

Проверяются HTTP-метод, путь, заголовки `Accept`, `Content-Type`, `Authorization: Bearer …`, JSON, ID запуска/события/запроса, порядок переходов и число запросов. Покрыты HTTP 400/401/403/404/429/500/503, таймаут ответа, разрыв, повреждённый/пустой/неполный ответ, неизвестный статус, недоступный и затем восстановленный backend. При обрыве после серверного commit ответ теряется; повтор с тем же ID возвращает `replayed: true` и не создаёт второе логическое завершение или новую попытку reset. Фикстура отклоняет неверные путь/метод/заголовок/токен/JSON/ID/target и не является безусловным success stub.

## Настоящий Minecraft: Fabric Client GameTest

`src/gametest` — отдельный тестовый мод `speedruns-mod-gametest`, загружаемый Loom только в `runClientGameTest`. Для 26.3 используются Fabric Client GameTest 6.0.12 из Fabric API 0.166.0+26.3, для 26.4.1 — Fabric Client GameTest 6.1.0 из Fabric API 0.170.1+26.4.1; Loader 0.20.1, Loom 1.19.7, Gradle 9.8.2, Java 25+ (фактически JDK 26.0.1).

До стартовой инициализации продукта Gradle записывает в `build/run/<версия>/clientGameTest/config/librium-speedruns.json` только `http://127.0.0.1:48731/speedruns` и пустой refresh token. Общего `.minecraft` и production API нет. В Standard тестовый HTTP-стенд остаётся чистым HTTP fallback без WebSocket: после входа realtime-клиент получает отказ upgrade 404, переходит в `MANUAL_SYNC` и не переподключается (`WS-01`), не влияя на REST-сценарий. В Full тот же stateful HTTP-фикстур после Standard flow переносится на случайный loopback-порт, а на порту API поднимается тестовый Netty-фронтенд с `WebSocketServerProtocolHandler`: обычные HTTP-запросы проксируются к фикстуру, `/speedruns/realtime` обслуживает настоящий WebSocket. Это только тестовый код вне релизного JAR.

### Smoke и корректное завершение

- `GAME-01` — окно Minecraft доходит до главного меню; открытое главное меню (`GAME-05`) является предусловием этой проверки.
- `GAME-02` — Fabric загрузил продуктовый мод; версия из Fabric metadata сверена с Gradle system property `speedruns.test.expectedModVersion` (сейчас `1.2.0`).
- `GAME-03` — инициализаторы не прервали запуск, экран остался главным меню.
- `GAME-04` — клиентский Mixin реально выполнил injection и оставил пассивную метку `MixinProbe`; серверный Mixin отдельно отмечает загрузку временного dedicated server.
- `GAME-06` — кнопка `Librium Speedruns` видима, активна и целиком находится в GUI-области.
- `GAME-07` — настоящий клик мышью открывает `LibriumScreen` с действиями привязки, задания и сайта.
- `GAME-08` — Escape возвращает в главное меню, кнопка остаётся доступной.
- `GAME-09` — отдельный shutdown hook пишет успешный JUnit только после нормального выхода JVM.

### Обязательный Standard flow — FLOW-01…11

Одна реальная сессия выполняет цепочку: вход в раздел без аккаунта; получение кода от локального API; подтверждение на фикстуре и настоящий клик проверки; появление имени пользователя; загрузка карточки задания; запуск временного dedicated server на `127.0.0.1:25575`; реальное подключение штатной кнопкой; подтверждённый старт и HUD; рост монотонного таймера; выдача `minecraft:dirt` командой серверу не завершает забег; выдача `minecraft:diamond` через настоящее игровое состояние вызывает ровно один finish; уведомление «Предмет получен» и отсутствие повторного finish после ожидания.

Проверки таймера и HUD используют реальные тики, но не ждут 30-секундный heartbeat. UI-взаимодействие идёт через Fabric TestInput: GUI-координаты переводятся в физические пиксели и устанавливаются через `setCursorPos`, а номер левой кнопки учитывает нумерацию поддерживаемых Minecraft 26.3/26.4.1 с единицы. Открытие системного браузера при привязке отключено только в тестовом процессе внедрением no-op в `LibriumService.UriBrowser`; авторизация и UI выполняются штатно.

### Realtime WebSocket loopback в Full — WS-01…15

`WS-01` выполняется в Standard/Full на чистом HTTP-фикстуре и фиксирует отказ upgrade 404, `MANUAL_SYNC` и отсутствие автопереподключения. В Full после него тот же тестовый аккаунт и состояние фикстура сохраняются за loopback-фронтендом Netty; реальный Minecraft-клиент проверяет:

- `WS-02` — handshake с `Authorization: Bearer …` только в заголовке, URL `/speedruns/realtime` без query/токена, `client.hello` v1 с версиями (ожидаемая версия мода из Gradle system property) и именем устройства;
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

JUnit и метаданные Full-прогона: [TEST-client-full.xml](../speedruns-release-artifacts/03-menu-e2e/librium-speedruns/20261226T015946214Z-e642dc/26.3/junit/clientFullTest/TEST-client-full.xml), [game-checks-full.json](../speedruns-release-artifacts/03-menu-e2e/librium-speedruns/20261226T015946214Z-e642dc/26.3/logs/client/metadata/game-checks-full.json), [realtime-log-full.json](../speedruns-release-artifacts/03-menu-e2e/librium-speedruns/20261226T015946214Z-e642dc/26.3/logs/client/metadata/realtime-log-full.json), [latest.log](../speedruns-release-artifacts/03-menu-e2e/librium-speedruns/20261226T015946214Z-e642dc/26.3/logs/client/latest.log). На момент группы 3Б полный прогон: 200/200 тестов, Standard: 185/185; после добавления группы 3В — Standard 194/194, Full 209/209; после группы 3Г — Standard 195/195, Full 214/214.

### Игровая E2E группа 3В — E2E-07…15

Группа выполняется в том же реальном клиенте 26.3, на том же временном dedicated server `127.0.0.1:25575` и loopback API из `LocalLibriumBackend`, до финального finish существующего FLOW. Отдельные серверы не запускались; для E2E-13/14 тот же HTTP-фикстур управляемо останавливался и перезапускался на прежнем loopback-порту. Каждый ID — отдельный testcase в `TEST-client-smoke.xml` / `TEST-client-full.xml` и в `game-checks-<suite>.json`; безопасные наблюдения без токенов пишутся в `logs/client/metadata/game-world-observations-<suite>.json`.

Первичные отчёты: [Standard summary](../speedruns-release-artifacts/03-game-e2e/librium-speedruns/20261226T022008686Z-068e1e/summary.md), [Full summary](../speedruns-release-artifacts/03-game-e2e/librium-speedruns/20261226T022206435Z-ab250e/summary.md). JUnit, метаданные и логи Full: [TEST-client-full.xml](../speedruns-release-artifacts/03-game-e2e/librium-speedruns/20261226T022206435Z-ab250e/26.3/junit/clientFullTest/TEST-client-full.xml), [game-world-observations-full.json](../speedruns-release-artifacts/03-game-e2e/librium-speedruns/20261226T022206435Z-ab250e/26.3/logs/client/metadata/game-world-observations-full.json), [latest.log](../speedruns-release-artifacts/03-game-e2e/librium-speedruns/20261226T022206435Z-ab250e/26.3/logs/client/latest.log).

| ID | Сценарий и проверяемое состояние | Ключевые PNG (Full) |
|---|---|---|
| `E2E-07` | Реальная серверная смерть виртуального `Player0` (`kill @a`): настоящий `DeathScreen`, ровно один `POST /reset` с `reason=death`, новый `runId`, статус `issued`, клиентское и серверное время 0; кнопка возрождения активна. | `0011_e2e-07-death-screen.png` |
| `E2E-08` | Реальный клик «Возродиться и начать заново»: игрок возрождён и жив, подтверждён ровно один `start` на новом `runId`, таймер снова идёт; повторного reset нет. | `0012_e2e-08-respawn-restarted.png` |
| `E2E-09` | `J` открывает `RunScreen`, «Сбросить» открывает подтверждение; ответ reset потерян после commit (`dropNext("/reset", true)`), повтор использует тот же UUID `requestId`, запросы `0 → 200`, новый `runId` и 0 времени; затем подтверждённый старт новой попытки. | `0013_e2e-09-cancel-confirm.png`, `0014_e2e-09-cancelled-issued.png` |
| `E2E-10` | Штатный `disconnectFromWorld` уводит в `JoinMultiplayerScreen`: ровно одно событие `disconnect` и одна подтверждённая пауза, `runId` сохранён, клиентский и серверный таймер заморожены на 1974 мс вне мира. | `0015_e2e-10-disconnected-paused.png` |
| `E2E-11` | Возврат через штатную кнопку `Librium Speedruns` → `RunScreen` с карточкой паузы; «Продолжить и подключиться» продолжает тот же `runId`, сервер учитывает 2570 мс паузы, к таймеру после возврата добавлено только 38 мс, затем время снова растёт. | `0016_e2e-11-reconnect-paused-card.png`, `0017_e2e-11-resumed-same-run.png` |
| `E2E-12` | Серверная ванильная команда `execute in minecraft:the_nether run tp @a 1 111 1` (безопасная площадка): настоящий клиент видит смену измерения `overworld → the_nether`; без disconnect, pause, reset, start или finish, таймер продолжает идти. | `0018_e2e-12-dimension-change.png` |
| `E2E-13` | Управляемая остановка HTTP API в середине забега: автоматический production heartbeat клиента падает по соединению, выставляется `deliveryUncertain`, сообщение «Нет связи с сервером Librium», забег остаётся активным и таймер идёт; пока API остановлен, до backend не дошло ни одного запроса. | `0019_e2e-13-api-heartbeat-error.png` |
| `E2E-14` | Тот же API перезапущен; production GET `Обновить задание` в `RunScreen` возвращает 200, снимает `deliveryUncertain`, сохраняет тот же `runId` и revision, синхронизирует таймер (22673 против 22674 мс) без повторных start/reset/finish. | `0020_e2e-14-rest-recovered.png` |
| `E2E-15` | Потерян ответ finish после commit (`dropNext("/events", true)`), цель получена реальным инвентарём (`give diamond`): два POST finish с одним и тем же `eventId` и телом (`0 → 200`), revision backend увеличилась ровно на 1 (10 → 11), один принятый finish и одно уведомление в чате/титре. | `0021_e2e-15-finish-retried-same-event-id.png` |

При первом прогоне E2E-09 воспроизведён реальный продуктовый дефект: при отмене попытки в мире кнопка «Начать и подключиться» вызывала `ConnectScreen.startConnecting` без закрытия текущего соединения; на сервере с `max-players=1` новая сессия получала `The server is full!`, а старая висела до таймаута. Red JUnit/лог сохранены отдельно: [TEST-client-smoke.xml](../speedruns-release-artifacts/03-game-e2e/red-e2e-09-server-full/TEST-client-smoke.xml), [latest.log](../speedruns-release-artifacts/03-game-e2e/red-e2e-09-server-full/latest.log), [game-world-observations-smoke.json](../speedruns-release-artifacts/03-game-e2e/red-e2e-09-server-full/game-world-observations-smoke.json). Минимальный фикс в `LibriumScreen.connect`: если клиент уже на назначенном сервере, новая попытка стартует без переподключения; при смене сервера прежнее соединение закрывается через `level.disconnect`. После фикса E2E-09 и все E2E-07…15 зелёные в Standard и Full.

### Конфигурационная E2E группа 3Г — E2E-16, E2E-18, E2E-19

Группа проверяет два реальных профиля клиента без подмены рестарта вызовом `restoreAccount` в той же JVM. `E2E-19` выполняется в существующих Standard/Full (`clientSmokeTest`/`clientFullTest`) без Mod Menu; `E2E-16` и `E2E-18` — во втором изолированном Java/Minecraft процессе `clientRestartMenuTest` с версионной run-директорией `build/run/<версия>/clientGameTestMenu` и тестовой runtime-зависимостью Mod Menu только там: 21.0.3 для 26.3, 22.0.0-rc.3 для 26.4.1. Релизный JAR не содержит классов Mod Menu, тестовых source set и fixture-классов.

Первый процесс в `E2E-16-PREP` выполняет настоящую UI-привязку тестового аккаунта и сохраняет изолированный refresh-only файл `librium-speedruns.json` (только `site`, `api`, `refreshToken`, `tokenApi`; без access token) в `build/run/<версия>/clientGameTest/config`, затем штатно завершается. Второй процесс получает ту же тестовую конфигурацию; test-only pre-launch `SeededLoopbackFixture` поднимает loopback-двойник с тем же фикстурным refresh и отдаёт машинный аудит без значений токенов. Проверяются ровно один `POST /mod/auth/refresh` и один `GET /mod/auth/me`, ротация refresh с сохранением, ник `TestRunner`, отсутствие новых `device`/`token` запросов и отображение привязанного аккаунта. `E2E-18` открывает настоящий Mod Menu → `ModsScreen` → запись Librium Speedruns → Configure → `LibriumScreen` через штатный entrypoint `LibriumModMenu`; `E2E-19` явно проверяет `!isModLoaded("modmenu")` и доступность Librium через титульный экран.

Первичные отчёты: [Standard summary](../speedruns-release-artifacts/03-restart-menu/librium-speedruns/20261226T024334583Z-e20829/summary.md) (195/195, 113,25 с), [Full summary](../speedruns-release-artifacts/03-restart-menu/librium-speedruns/20261226T024530718Z-469aaa/summary.md) (214/214, 179,6 с, `clientFullTest` 104,47 с + `clientRestartMenuTest` 35,76 с). CSV: [menu-e2e.csv](../speedruns-release-artifacts/03-restart-menu/menu-e2e.csv).

| ID | Профиль и проверяемое состояние | Ключевые доказательства |
|---|---|---|
| `E2E-16` | Первый процесс: реальная UI-привязка и refresh-only сохранение (`E2E-16-PREP`, 1 device/token/me). Штатный выход, затем второй Java/Minecraft процесс с тем же loopback config: test-only seeded fixture принял прежний refresh, ровно один refresh+me (200), refresh ротирован и сохранён, ник `TestRunner`, 0 новых device-code/token запросов; второй PID и run dir отличаются. | [TEST-client-menu.xml](../speedruns-release-artifacts/03-restart-menu/librium-speedruns/20261226T024530718Z-469aaa/26.3/junit/clientMenuTest/TEST-client-menu.xml), [restart-prep-observations.json](../speedruns-release-artifacts/03-restart-menu/librium-speedruns/20261226T024530718Z-469aaa/26.3/logs/client/metadata/restart-prep-observations.json), [restart-menu-observations.json](../speedruns-release-artifacts/03-restart-menu/librium-speedruns/20261226T024530718Z-469aaa/26.3/logs/client/metadata/restart-menu-observations.json), PNG `screenshots/menu-profile/0000_e2e-16-restarted-linked-account.png` |
| `E2E-18` | Второй профиль с настоящим Mod Menu 21.0.3: кнопка `Mods` на титульном экране, `ModsScreen` с записью Librium Speedruns, активная Configure, открытие `LibriumScreen` через стандартный `modmenu` entrypoint (`parent == ModsScreen`). | [TEST-client-menu.xml](../speedruns-release-artifacts/03-restart-menu/librium-speedruns/20261226T024530718Z-469aaa/26.3/junit/clientMenuTest/TEST-client-menu.xml), [session-menu.json](../speedruns-release-artifacts/03-restart-menu/librium-speedruns/20261226T024530718Z-469aaa/26.3/logs/client/metadata/session-menu.json), PNG `screenshots/menu-profile/0001_e2e-18-modmenu-opened.png`, `0002_e2e-18-modmenu-librium-selected.png`, `0003_e2e-18-modmenu-librium-settings.png` |
| `E2E-19` | Реальный клиент без Mod Menu в Standard/Full: явный `!isModLoaded` и доступная кнопка `Librium Speedruns` на титульном экране; профиль не переключается в той же JVM. | [TEST-client-smoke.xml](../speedruns-release-artifacts/03-restart-menu/librium-speedruns/20261226T024334583Z-e20829/26.3/junit/clientSmokeTest/TEST-client-smoke.xml), [TEST-client-full.xml](../speedruns-release-artifacts/03-restart-menu/librium-speedruns/20261226T024530718Z-469aaa/26.3/junit/clientFullTest/TEST-client-full.xml), PNG `screenshots/0050_e2e-19-title-without-modmenu.png` |

JUnit, метаданные и логи Full: [TEST-client-full.xml](../speedruns-release-artifacts/03-restart-menu/librium-speedruns/20261226T024530718Z-469aaa/26.3/junit/clientFullTest/TEST-client-full.xml), [TEST-client-menu.xml](../speedruns-release-artifacts/03-restart-menu/librium-speedruns/20261226T024530718Z-469aaa/26.3/junit/clientMenuTest/TEST-client-menu.xml), [game-checks-full.json](../speedruns-release-artifacts/03-restart-menu/librium-speedruns/20261226T024530718Z-469aaa/26.3/logs/client/metadata/game-checks-full.json), [game-checks-menu.json](../speedruns-release-artifacts/03-restart-menu/librium-speedruns/20261226T024530718Z-469aaa/26.3/logs/client/metadata/game-checks-menu.json), [latest.log](../speedruns-release-artifacts/03-restart-menu/librium-speedruns/20261226T024530718Z-469aaa/26.3/logs/client/latest.log), [menu-profile latest.log](../speedruns-release-artifacts/03-restart-menu/librium-speedruns/20261226T024530718Z-469aaa/26.3/logs/client/menu-profile/latest.log). В отчётах и метаданных только булевы/счётчики без значений токенов; временный refresh-only config остаётся только в изолированных run-директориях.

### Визуальный baseline и visual matrix Full

`clientFullTest` в том же процессе снимает baseline `full-854x480-main-menu.png` (`VISUAL-BASELINE`) и выполняет `VISUAL-MATRIX` (`src/gametest/.../VisualMatrix.java`). Матрица реально меняет `Window.setWindowed`, `Options.guiScale()` и `LanguageManager.setSelected` с ожиданием фактического framebuffer/GUI-размера, GUI Scale, загрузки ресурсов перевода и переоткрытия экранов. Проверяются 4 окружения × 6 сценариев (`main-title`, `link-expired` после реального HTTP 410 E2E-01, `card-plate`, `card-diamond`, `card-long-localized` с `minecraft:jungle_hanging_sign`, `card-unknown`) и 4 baseline-ячейки существующих E2E PNG (`hud-running`, `hud-start-error`, `death-screen`, `link-expired-baseline`). Окружения: `854×480 en_us guiScale=2`, `1280×720 ru_ru guiScale=3`, `1280×720 ru_ru guiScale=2`, `1920×1080 en_us guiScale=2` (помечается `UNREACHABLE` с причиной, если framebuffer не достигает запрошенного размера, а не подменяется). Размер меняется при открытом `RunScreen`: `854×480 → 1920×1080` с сохранением того же экземпляра и `1280×720 guiScale 3 → 2` с сохранением того же экземпляра. Для каждой ячейки пишутся фактические framebuffer/screen/GUI размеры, GUI Scale, locale, класс экрана, PNG и позитивные проверки: кнопки видны/активны и внутри viewport, заголовок/цель/имя/статус помещаются по ширине и высоте, PNG совпадает с framebuffer, сигнатура иконки цели положительна для плиты/алмаза/барьера. Пиксельное сравнение по случайному/размытому фону меню не используется. Метаданные: `logs/client/metadata/visual-matrix.json`; первичные PNG: `screenshots/0049…0073_*.png`.

Фактический прогон этапа 3Д: [summary.md](../speedruns-release-artifacts/03-visual/librium-speedruns/20261226T030343364Z-2d0ada/summary.md) (Full 215/215, 214,88 с), [visual-matrix.json](../speedruns-release-artifacts/03-visual/librium-speedruns/20261226T030343364Z-2d0ada/26.3/logs/client/metadata/visual-matrix.json), [TEST-client-full.xml](../speedruns-release-artifacts/03-visual/librium-speedruns/20261226T030343364Z-2d0ada/26.3/junit/clientFullTest/TEST-client-full.xml), [TEST-client-menu.xml](../speedruns-release-artifacts/03-visual/librium-speedruns/20261226T030343364Z-2d0ada/26.3/junit/clientMenuTest/TEST-client-menu.xml), [отчёт приёмки](../speedruns-release-artifacts/03-visual/visual-acceptance-report.md). Standard сохраняет восемь базовых PNG (главное меню, раздел Librium, экран кода, привязанный аккаунт, карточка задания, HUD, уведомление завершения, стабильное состояние после него), PNG группы UI E2E 3Б и отдельные PNG группы 3В: смерть, возрождение, отмена, пауза/возврат, измерение, ошибка API, восстановление и потерянный ответ finish.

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
- В 26.4.1 изменились клиентские сигнатуры `Screen.extractRenderState`, событий `ScreenEvents.AfterExtract`/`HudElement`, `GuiGraphicsExtractor.blit/blitSprite` (`GuiPipeline`), доступ к `AbstractWidget.visible`, конструкторы UI-звука и `MouseHandler`; добавлены тонкие адаптеры `src/compat/26.4.1` и `src/compat/26.3` без дублирования логики. `TestInput.setCursorPos` используется для физических координат в обеих версиях.
- Первый Standard 26.4.1 (`20261226T031759718Z-d7a783`, 158/159) выявил, что Loom-ран `clientGameTest` ещё писал в общий `build/run/clientGameTest` и подхватил сохранённую refresh-сессию прошлого прогона. Run- и metadata-каталоги обоих клиентских профилей разделены по версии; повторные Standard 26.4.1/26.3 и предварительный Full 26.4.1 зелёные.
- `LibriumScreen.connect` при нажатии «Начать и подключиться» из мира не закрывал текущее соединение перед `ConnectScreen.startConnecting`. После отмены попытки на сервере с `max-players=1` это давало `The server is full!`. Теперь на уже открытом назначенном сервере новая попытка стартует без переподключения, а для другого сервера ванильный `ConnectScreen.startConnecting` сам вызывает `Minecraft.disconnectWithProgressScreen` (лишний ручной `mc.level.disconnect` удалён).
- В раннем HUD E2E-06 при 854×480 строка `Ошибка: Сервер ответил: HTTP 409` обрезалась до `HTTP`. Минимальный фикс удаляет только транспортную фразу `Сервер ответил: ` внутри существующего HUD-слота 155 px: отображается `Ошибка: HTTP 409`, ширина UI не увеличена. Red PNG до фикса сохранён в `03-visual/red/hud-e2e-06-start-rejected-before-fix.png`, зелёный PNG после фикса — `screenshots/0030_e2e-06-start-rejected.png`.

## Что не автоматизировано или не доказано

Пункты ниже **не считаются успешно выполненными**. Для части правил есть модульные/интеграционные доказательства, но полный сценарий в настоящем клиенте отсутствует.

| Сценарий ТЗ | Фактический статус |
|---|---|
| E2E-01…06, 17 | Автоматизированы в UI E2E группе 3Б выше; `E2E-02` — алиас `FLOW-LATE-POLL`. |
| E2E-07/08 смерть, возрождение, повторный старт | Автоматизированы в группе 3В: реальный `kill`, `DeathScreen`, один reset, новый `runId`/0, клик возрождения и подтверждённый старт. |
| E2E-09 ручная отмена | Автоматизирована в группе 3В: подтверждение в `RunScreen`, потерянный ответ reset и стабильный `requestId`, новый `runId`/0, подтверждённый повторный старт. |
| E2E-10/11 выход, reconnect, продолжение | Автоматизированы в группе 3В: штатный выход, одна подтверждённая пауза, заморозка времени, возврат через `RunScreen`, тот же `runId` без времени вне мира. |
| E2E-12 переход измерения | Автоматизирован в группе 3В ванильной серверной командой `execute in ... tp`: клиент видит смену dimension без disconnect/reset. Реальный портал как отдельный вариант не проверялся. |
| E2E-13/14 потеря и восстановление API в забеге | Автоматизированы в группе 3В: остановка/возврат loopback API, реальный production heartbeat с ошибкой, затем production GET и синхронизация без повторов. |
| E2E-15 потерян ответ finish | Автоматизирован в группе 3В: `dropNext` после commit, реальный инвентарь, повтор того же `eventId`, один backend finish и одно уведомление. |
| E2E-16 сохранённая авторизация после перезапуска | Автоматизирован в группе 3Г: реальная UI-привязка и refresh-only конфиг в первом процессе, штатный выход, второй Java/Minecraft процесс с test-only seeded loopback fixture; один refresh+me, ротация, ник, отсутствие новых device-code. |
| E2E-18/19 Mod Menu и без него | Автоматизированы в группе 3Г в разных процессах/профилях: Standard/Full без Mod Menu (`!isModLoaded`, кнопка Librium) и второй процесс с настоящим Mod Menu 21.0.3 (ModsScreen → Librium entry → Configure → LibriumScreen через штатный entrypoint). |
| WebSocket в реальном клиенте | Full проверяет настоящий клиентский транспорт через тестовый loopback Netty WebSocket и REST-фикстур: WS-01…15 покрывают handshake, `client.hello`, REST sync, ACK, dedupe, reconnect, supersede 4000, revoke 4002/событие и новую привязку. Production `wss`/TLS, реальный backend и ветка `connection.revoked` с `reason=access_expired` (refresh + reconnect) в этом контуре не проверялись. |
| Визуальные Full-проверки | Автоматизированы `VISUAL-BASELINE` и `VISUAL-MATRIX`: 854×480 `en_us` GUI Scale 2, 1280×720 `ru_ru` GUI Scale 3 и 2, 1920×1080 `en_us` GUI Scale 2 (опционально, `UNREACHABLE` при недоступном framebuffer), главный экран, E2E-01 ошибка привязки, 4 карточки задания, baseline-ячейки HUD/ошибки/смерти, живой resize и смена GUI Scale при открытом `RunScreen`. Не проверяются другие языки, другие размеры/DPI, реальное физическое окно/монитор (Fabric GameTest виртуализирует размер окна) и пиксельное сравнение по случайному фону. |
| Скриншоты смерти, Mod Menu | PNG смерти, возрождения и ошибок группы 3В сохранены (`e2e-07-death-screen`, `e2e-08-respawn-restarted`, `e2e-09-cancel-confirm`, `e2e-13-api-heartbeat-error` и др.), как и PNG ошибок группы 3Б. Для PNG E2E-13 реальный `LibriumScreen` открыт тестом поверх активного мира, чтобы показать живое сообщение об ошибке; сам сбой вызван автоматическим production heartbeat. В группе 3Г сохранены PNG двух профилей: без Mod Menu (`e2e-19-title-without-modmenu`) и с настоящим Mod Menu 21.0.3 (`menu-profile/0000…0003`). `e2e-06-start-rejected`, `e2e-07-death-screen`, `06-challenge-hud` и `e2e-01-code-expired` включены в `visual-matrix.json` как baseline-ячейки. |

Добавление сценария требует объективной проверки состояния реального клиента и нового JUnit-доказательства; ручной результат нельзя выдавать за автоматический.

## Добавление версии Minecraft

1. Предпочитайте общий код и параметры версии; тонкие различия клиентского API размещайте в `src/compat/<версия>/java` и не дублируйте UI/логику без необходимости.
2. Проверьте фактические Fabric Loader/API/Loom/Java и наличие совместимого Client GameTest; раскрывайте точную версию Minecraft в `fabric.mod.json` продукта и тестовых модов.
3. Добавьте объект версии в `mod-ci.json`: `minecraft`, `java`, `loader`, `projectDirectory`, `gradleArgs` (например `-Pminecraft_version`, `-Pfabric_api_version`, `-Pmodmenu_version`), `tasks`, `timeoutSeconds`; добавьте версию в `versions` нужных сценариев.
4. Опишите создание собственных версионных миров, логов, скриншотов и JUnit. Версия не считается поддерживаемой только по записи в JSON.
5. Выполните Quick и Standard для версии; при общих изменениях — Standard для ранее поддерживаемой версии. Финальный Full по всей матрице запускайте на чистой ревизии после ревью и коммита; проверьте итоги всех версий и отсутствие оставшихся процессов.

## Ограничения среды

- Fabric Client GameTest 6.0.12 (26.3) / 6.1.0 (26.4.1) experimental: стартовый overlay задерживает ввод, а физические координаты мыши отличаются от GUI. Оба факта учтены в тестовом коде.
- В логах настоящего клиента есть несвязанные с модом сообщения: отсутствие PerfLib/OSHI, ошибка анонимного Realms JWT FabricMC и предупреждение Loom об Anisotropic Filtering 0. Это не ошибки Librium Speedruns; тест не скрывает их и не считает любую строку ERROR автоматическим провалом мода.
- Проверка выполнена на Windows 10 с видимым OpenGL-окном NVIDIA; отдельная виртуальная графика не создавалась.
- Инструментальное покрытие клиентского процесса не объединено с JaCoCo ядра.
- Группа 3В проверена только на изолированном loopback API и временном dedicated server с виртуальным `Player0`; production API, реальные аккаунты/credentials и реальный портал не использовались. E2E-16/18/19 и visual matrix используют тот же изолированный контур, но не входят в dedicated-server сценарии 3В.
- Группа 3Г и visual matrix используют только изолированные loopback-фикстуры, временные run-директории и тестовый аккаунт `TestRunner`; production API/credentials/.minecraft не читались. Тестовые токены не попадают в отчёты, JUnit, PNG и метаданные (только булевы/счётчики); временный refresh-only config остаётся в изолированных run-директориях. Второй процесс и Mod Menu runtime dependency включены только в `clientRestartMenuTest` (Full). `stopSeededLoopbackFixture` завершает только `Process`, сохранённый текущей Gradle-инвокацией, и не использует сохранённый PID-файл после прерванного прогона.
- Visual matrix проверяет реальные framebuffer/GUI-метрики и PNG внутри Fabric Client GameTest; Fabric-миксин виртуализирует размер окна (`Window.setWindowed` → `fabric_resize`), поэтому физическое изменение размера OS-окна и DPI-монитора не утверждается. 1920×1080 в этом прогоне достигнут и не был `UNREACHABLE`.
- Этап 4 проверил 26.4.1 в Quick/Standard и предварительным Full на рабочей (dirty) ревизии; 26.3 — Standard после общих изменений, прежний QA Full 215/215 сохранён в архиве этапа 3. Финальный Full на чистой ревизии по матрице 26.3 + 26.4.1 остаётся этапом 5 после ревью и коммита. Production API, реальные credentials и реальный `.minecraft` не читались; Mod Menu 22.0.0-rc.3 проверен только в изолированном втором профиле.
