# Race Logger URN Mobile

[English](#english) · [Русский](#русский)

**EN** · Record motion on iPhone or Android, optionally include location, and save each run locally. Export a ZIP to [Race Logger URN for Windows](https://github.com/falcon-ts50/race-logger-urn). The two apps share a Kotlin Multiplatform core and a Compose Multiplatform interface.

**RU** · Записывай движение и по желанию геопозицию на iPhone или Android. Каждый заезд сохраняется на телефоне. Передай его в [Race Logger URN для Windows](https://github.com/falcon-ts50/race-logger-urn) одним ZIP. У двух приложений общее ядро на Kotlin Multiplatform и интерфейс на Compose Multiplatform.

## English

[First phone test](#first-phone-test) · [Build](#build) · [Test without sensors](#test-without-sensors) · [Storage](#storage)

### Recording on the phone

In **0.1.1**, the phone manages vehicle and track profiles, runs the recording, saves checkpoints and exports the ZIP. Each run lasts up to 60 seconds while the app is open. You can try it at a desk with just your phone. No car, reader or microSD card is required.

| Equipment | Channels | What you can test now |
|---|---|---|
| Phone | Accelerometer, gyroscope and optional location | Native iOS and Android sensors. Testing on physical devices is pending |
| Phone + vLinker MS | Engine RPM, ECU speed, ambient temperature and barometric pressure when supported | BLE on iOS and Android. Experimental MFi on iPhone from build 4. Hardware testing pending |
| Phone + custom URN reader | Passive Classical CAN and CAN FD reception, additional channels after decoding | Extended simulation. Physical reader connectivity is still planned |

### vLinker MS and environment

The [first test release](https://github.com/falcon-ts50/race-logger-urn-vehicle-node/releases/tag/mobile-v0.1.1-test.1) is **0.1.1 (3)** and connects to the adapter over BLE only. For MFi, use **0.1.1 (4)** on iPhone. Start on a bench or in a parked vehicle. Close other apps using the adapter and select **Датчики телефона**.

- **MFi on iPhone.** Set the adapter to MFi mode. Connect `vLinker MS XXXXX` in **Settings → Bluetooth**, then tap **Найти vLinker MS по MFi**. The app lists connected accessories offering `com.vgatemall`. After local signing, check that the bundle ID is still `io.github.falconts50.urn.mobile`.
- **BLE on iPhone or Android.** If the adapter is set to MFi, switch to BLE+BT in VgateFwUpdater and cycle its power following Vgate’s instructions for [iOS](https://forum.vgatemall.com/showthread.php?tid=6621) or [Android](https://forum.vgatemall.com/showthread.php?tid=6622). Tap **Найти vLinker MS по BLE**.

Select the device to start standard OBD Mode 01 read requests. Check which channels respond, then tap **Начать запись с vLinker MS**. After stopping, **Заезды** shows the connection mode and valid samples per second over the whole run, including gaps. If the adapter disconnects, phone recording continues. Use a separate run for each mode and reconnect before starting. Multi-ECU polling and vehicle-specific diagnostics remain out of scope.

The phone records local pressure when available. Android also checks for actual ambient temperature and relative humidity sensors. Inside a vehicle these sensors may describe cabin conditions. To add model estimates of outside air temperature, relative humidity and surface pressure, enable location and separately opt into weather for that run. One request sends the first valid position rounded to 0.01° to [Open-Meteo](https://open-meteo.com/). Full location samples stay in the local recording and exported ZIP. The free endpoint is for [non-commercial use](https://open-meteo.com/en/terms). Data by Open-Meteo, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Recording works offline.

### First phone test

The mobile interface currently uses Russian labels. The steps below give the labels as they appear on screen.

1. Create a vehicle, venue and layout. Choose **Датчики телефона** (phone sensors).
2. Leave location off. Place the phone on a desk, tap **Начать запись** (start recording), wait a few seconds and rotate the phone. Tap **Остановить и сохранить** (stop and save). Check that the run appears in the history and survives an app restart.
3. For a second run, you can enable location. Android 8–11 also requires location permission for BLE scans, which do not enable route recording. Android requires precise location. If you decline, motion recording continues. A recording without coordinates has no route.
4. Open **Заезды** (recordings) and tap **Поделиться ZIP** (share ZIP). The archive includes profile names and may contain coordinates. Check the recipient before sharing.
5. On a desktop build that supports mobile schema 1, use **Recording history → Import phone ZIP**. Select the original ZIP without extracting it. Desktop release 0.1.4 predates this feature.

**Measurement limits.** The app requests motion samples every 50 ms. Use the timestamps to check the actual rate. Accelerometer readings include gravity. Axes and signs follow each platform's native API. Longitudinal and lateral vehicle acceleration require a separate calibration step.

When the app moves to the background, it tries to finish the recording. If the OS stops the process first, the app recovers the last saved checkpoint as an interrupted run. It writes checkpoints about once a second. Longer sessions will require continuous disk writes.

### Tyres in the vehicle profile

Under **Профили** (profiles), select the vehicle, enter the tyre make and model and tap **Сохранить шины** (save tyres). Each vehicle keeps its own selection. Check **Шины** (tyres) before you start. If you change tyres, finish the run, update the profile and start another recording. Clear the field and save to remove the selection for future runs.

Device recordings and simulations include `metadata.tyreModel` in `manifest.json` when supplied. Changing the profile leaves previous recordings intact. Older recordings without a model keep that field empty.

### Project layout

| Path | Contents |
|---|---|
| `core` | Profiles, data contract, recorder, simulated sources, JSON and ZIP export, tests |
| `sharedUi` | Shared Compose screens, session controller and platform storage and sharing |
| `androidApp` | Android entry point and access to a single exported ZIP |
| `iosApp` | Xcode project and iOS entry point |
| [`docs/ARCHIVE-FORMAT.md`](docs/ARCHIVE-FORMAT.md) | Mobile archive specification |

The [multiplatform design](../docs/proposals/2026-12-17-multiplatform-telemetry.md) uses one codebase to build a separate package for each OS.

### Build

Versions are pinned in `gradle/libs.versions.toml` and the Gradle Wrapper. Install a **full JDK 21**. Android builds need Android SDK platform 37.1 and target devices running API 26 or later. iOS builds need macOS and a compatible Xcode.

Run the shared tests and Android build from `mobile/`.

```bash
./gradlew :core:jvmTest :sharedUi:jvmTest
./gradlew :androidApp:assembleDebug
```

On Windows, use `gradlew.bat` with the same arguments. Set the Android SDK path in the standard environment variable or in a local `local.properties` file. Keep machine-specific paths out of Git.

To build for a physical iPhone, run this command from `mobile/` on macOS.

```bash
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp \
  -configuration Debug -sdk iphoneos -destination 'generic/platform=iOS' \
  -derivedDataPath build/ios-device \
  CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY= build
```

This produces an unsigned device build. Sign it locally before installing. Simulator packages cannot be installed on an iPhone.

The [Mobile workflow](../.github/workflows/mobile.yml) runs the shared tests, validates the archives independently in Python and builds an Android APK and iOS device and simulator packages. Successful jobs publish the following artifacts.

- `urn-mobile-android-<commit>` contains a debug APK, SHA-256 checksum and build information.
- `urn-mobile-ios-unsigned-<commit>` contains an unsigned device IPA, SHA-256 checksum and build information.
- `urn-mobile-tests-<commit>` contains test reports and synthetic archives.

Check the workflow result for the commit you intend to use. Installation and sensor behaviour still need verification on a physical phone. See the [iPhone setup guide](../docs/IOS-FIRST-TEST.md) for testing without a Mac of your own.

For internal TestFlight distribution, follow the [team setup guide in Russian](../docs/TESTFLIGHT.md). The separate [TestFlight workflow](../.github/workflows/testflight.yml) checks a Release archive without Apple credentials by default. Only a manual upload from `main` can send a signed build to Apple.

### Test without sensors

Select a source marked **Тест** (test). These modes label all readings as synthetic in the history, manifest and interface. Record 35 seconds in each adapter simulation. Vehicle readings should drop out from 20 to 30 seconds while phone readings continue in the same session. The test coordinates near 0°, 0° are unrelated to the selected track.

The shared tests above generate `phone.zip`, `partial.zip` and `extended.zip` in `mobile/core/build/fixtures/`. You can import each file directly into the desktop app. From the repository root, validate the archive structure, checksums and channels.

```bash
python3 tools/check_mobile_archive.py mobile/core/build/fixtures/*.zip
```

### Storage

[OBD diagnostics and data transfer](docs/DIAGNOSTICS.md#english) · The Diagnostics tab supports a dedicated engine recording or optional OBD history from normal drives. On first use, set a 2–20 GB file limit or decline diagnostics and keep using the normal recorder. Overwriting old statistics requires separate consent. Move the JSON files to a PC for local analysis.

The app keeps profiles, the history index and checkpoints in `records`. It writes shared ZIPs to `exports`.

- **iOS** exposes the prototype's Documents folder through Files. Look for Race Logger URN and open `exports`. You can also share a recording from the history.
- **Android** keeps recordings in private app storage. The system share sheet grants access only to the selected ZIP or diagnostic files.

Export recordings you want to keep before uninstalling the app. Uninstalling may remove local data. You decide when to share a recording.

### Next steps

Measure actual sample rates and clock behaviour on physical phones, calibrate the vehicle axes and support longer sessions with queued disk writes. Verify the vLinker MS channels and compare BLE and MFi timing on real hardware. The custom reader will extend this setup as described in [ADR 0003](../docs/decisions/0003-phone-recorder.md).

## Русский

[Первый тест](#первый-тест-на-телефоне) · [Сборка](#сборка) · [Проверка без датчиков](#проверка-без-датчиков) · [Хранение](#где-лежат-данные)

### Телефон записывает заезд

В версии **0.1.1** телефон хранит профили, управляет сессией, сохраняет промежуточные данные и экспортирует заезд в ZIP. Одна запись длится до 60 секунд при открытом приложении. Для первого теста подойдут стол и телефон. Машина, считыватель и microSD не нужны.

| Оборудование | Каналы | Что можно проверить сейчас |
|---|---|---|
| Телефон | Акселерометр и гироскоп, по выбору геопозиция | В приложении подключены датчики iOS и Android. Нужна проверка на устройствах |
| Телефон и vLinker MS | Обороты, скорость ЭБУ, наружная температура и атмосферное давление при поддержке ЭБУ | BLE на iOS и Android. Сборка 4 добавляет экспериментальный MFi на iPhone. Нужна проверка на устройстве |
| Телефон и модуль URN | Пассивный приём Classical CAN и CAN FD, дополнительные каналы после декодирования | Имитация расширенного набора. Связь с физическим модулем ещё в разработке |

### vLinker MS и условия заезда

В [первом тестовом релизе](https://github.com/falcon-ts50/race-logger-urn-vehicle-node/releases/tag/mobile-v0.1.1-test.1) **0.1.1 (3)** доступен только BLE. Для MFi нужна сборка **0.1.1 (4)** на iPhone. Начни со стенда или неподвижной машины. Закрой другие приложения, использующие адаптер, и выбери **«Датчики телефона»**.

- **MFi на iPhone.** Переведи адаптер в режим MFi. Подключи `vLinker MS XXXXX` в **«Настройки» → Bluetooth**, затем нажми **«Найти vLinker MS по MFi»**. Приложение покажет подключённые адаптеры с протоколом `com.vgatemall`. После локальной подписи проверь, что Bundle ID остался `io.github.falconts50.urn.mobile`.
- **BLE на iPhone и Android.** Если адаптер работает в режиме MFi, выбери BLE+BT в VgateFwUpdater и перезапусти питание по инструкции Vgate для [iOS](https://forum.vgatemall.com/showthread.php?tid=6621) или [Android](https://forum.vgatemall.com/showthread.php?tid=6622). Нажми **«Найти vLinker MS по BLE»**.

1. Включи зажигание и выбери устройство. Начнутся диагностические запросы на чтение. Дождись списка доступных каналов.
2. Нажми **«Начать запись с vLinker MS»**. Проверь показания. При потере связи телефон должен продолжить запись. После остановки в разделе **«Заезды»** сверь режим, число отсчётов и среднюю частоту за весь заезд, включая пропуски.
3. Для сравнения BLE и MFi подключись заново и запиши отдельный заезд в другом режиме. Одновременно два подключения не используются.
4. Для сравнения условий запиши заезд с геопозицией и отдельной галочкой погоды. Затем проверь режим без сети и без геопозиции. Датчики телефона и адаптера работают автономно.

Телефон записывает доступные показания барометра. На Android дополнительно проверяется наличие датчиков температуры окружающего воздуха и относительной влажности. Внутри машины они могут отражать условия в салоне. Температуру воздуха на улице и атмосферное давление запрашиваем у ЭБУ отдельно. Получение влажности из автомобиля и одновременный опрос нескольких блоков пока не реализованы.

С твоего согласия приложение один раз за заезд передаёт [Open-Meteo](https://open-meteo.com/) первые принятые координаты с округлением до 0,01°. Точные координаты остаются в записи и ZIP. Погодная модель даёт температуру, относительную влажность и давление у поверхности. Параметры запроса и [условия использования](https://open-meteo.com/en/terms) рассчитаны на некоммерческое применение. Данные Open-Meteo доступны по [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).

### Первый тест на телефоне

1. Создай профили машины, места и конфигурации. Выбери источник **«Датчики телефона»**.
2. Оставь геопозицию выключенной. Положи телефон на стол, нажми **«Начать запись»**, через несколько секунд поверни телефон и нажми **«Остановить и сохранить»**. Убедись, что заезд появился в истории и остался там после перезапуска.
3. При необходимости включи геопозицию перед следующим стартом. На Android 8–11 разрешение на геопозицию нужно и для поиска BLE. Сам поиск запись координат не включает. Для Android нужен доступ к точной геопозиции. При отказе запись движения продолжается. Без координат траектория не строится.
4. На вкладке **«Заезды»** нажми **«Поделиться ZIP»**. Архив содержит названия профилей и может включать координаты. Перед отправкой проверь получателя.
5. В настольной сборке с поддержкой мобильной схемы 1 выбери **«История заездов» → «Импорт ZIP с телефона»**. Укажи исходный ZIP без распаковки. В опубликованной настольной версии 0.1.4 этой кнопки ещё нет.

**Границы измерений.** Приложение запрашивает показания датчиков движения каждые 50 мс. Фактическую частоту можно проверить по меткам времени. Показания акселерометра включают гравитацию. Оси и знаки соответствуют нативному API платформы. Продольное и поперечное ускорение машины требуют отдельной калибровки. Системные источники ещё нужно проверить на физических устройствах.

При уходе приложения в фон оно пытается завершить запись. Если ОС остановит процесс раньше, восстанавливается последняя сохранённая часть с пометкой прерывания. Приложение сохраняет контрольную точку примерно раз в секунду. Для долгих заездов ещё требуется потоковая запись на диск.

### Шины в профиле автомобиля

В «Профилях» выбери машину, введи марку и модель шин и нажми «Сохранить шины». Для каждой машины сохраняется свой выбор. Перед стартом проверь строку «Шины». При смене модели заверши заезд, обнови профиль и начни новую запись. Пустое поле при сохранении удаляет выбор для будущих заездов.

Если указать модель шин, приложение запишет её в поле `metadata.tyreModel` файла `manifest.json`. Это работает и с датчиками телефона, и в тестовых режимах. Старые заезды и записи без модели читаются без подстановки текущего значения.

### Структура

| Каталог | Содержимое |
|---|---|
| `core` | Профили, контракт данных, ядро записи, тестовые источники, JSON/ZIP, проверки |
| `sharedUi` | Общие Compose-экраны, контроллер сессии и платформенные реализации хранения/обмена |
| `androidApp` | Android-точка входа и разрешение доступа к конкретному экспортированному ZIP |
| `iosApp` | Xcode-проект и минимальная iOS-точка входа |
| [`docs/ARCHIVE-FORMAT.md`](docs/ARCHIVE-FORMAT.md) | Контракт мобильного архива |

[Архитектура приложения](../docs/proposals/2026-12-17-multiplatform-telemetry.md) позволяет собирать из общей кодовой базы отдельные установочные пакеты для каждой ОС.

### Сборка

Версии закреплены в `gradle/libs.versions.toml` и Gradle Wrapper. Нужен **полный JDK 21**, Android SDK platform 37.1 для сборки Android, а для iOS — macOS с совместимым Xcode. Android-прототип рассчитан на API 26 и выше.

Запусти общие тесты и сборку Android из каталога `mobile/`.

```bash
./gradlew :core:jvmTest :sharedUi:jvmTest
./gradlew :androidApp:assembleDebug
```

На Windows используй `gradlew.bat` с теми же аргументами. Задай путь к Android SDK в переменной окружения или в локальном файле `local.properties`. Пути своей машины не добавляй в Git.

Для сборки под физический iPhone выполни эту команду из каталога `mobile/` на macOS.

```bash
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp \
  -configuration Debug -sdk iphoneos -destination 'generic/platform=iOS' \
  -derivedDataPath build/ios-device \
  CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY= build
```

Это сборка приложения для физического устройства без подписи. Симуляторный пакет не устанавливается на iPhone. Подпись и установка — отдельный этап.

Процесс [Mobile](../.github/workflows/mobile.yml) запускает общие проверки, независимую проверку ZIP средствами Python, сборку Android APK и сборки iOS для телефона и симулятора. После успешной сборки доступны три архива.

- `urn-mobile-android-<commit>` содержит отладочный APK, контрольную сумму SHA-256 и сведения о сборке.
- `urn-mobile-ios-unsigned-<commit>` содержит неподписанный IPA для iPhone, контрольную сумму SHA-256 и сведения о сборке.
- `urn-mobile-tests-<commit>` содержит отчёты и синтетические архивы.

Проверь результат сборки для нужного коммита. Установку и работу датчиков нужно отдельно проверить на реальном телефоне.

Инструкции для iPhone без собственного Mac находятся в [IOS-FIRST-TEST.md](../docs/IOS-FIRST-TEST.md).

Для установки через [внутренний TestFlight](../docs/TESTFLIGHT.md) нужен доступ к команде Apple Developer Program. Отдельный [сценарий TestFlight](../.github/workflows/testflight.yml) по умолчанию проверяет архив Release без доступа к аккаунту Apple. Подписанную сборку можно отправить вручную из `main`.

### Проверка без датчиков

Выбери режим с пометкой **«Тест»** в списке источников. В нём все показания синтетические. Это отмечено в истории, манифесте и интерфейсе. В каждом из двух режимов с адаптером запиши по 35 секунд. С 20-й до 30-й секунды показания автомобиля должны исчезнуть. Датчики телефона продолжат запись в том же заезде. Тестовые координаты возле 0°, 0° не соответствуют выбранной трассе.

После запуска общих тестов в `mobile/core/build/fixtures/` появятся `phone.zip`, `partial.zip` и `extended.zip`. Каждый архив можно сразу импортировать в настольное приложение. Для проверки структуры архивов, контрольных сумм и каналов выполни команду из корня репозитория.

```bash
python3 tools/check_mobile_archive.py mobile/core/build/fixtures/*.zip
```

### Где лежат данные

[Диагностика и передача статистики](docs/DIAGNOSTICS.md#русский) · При первом входе выбери общий лимит 2–20 ГБ или откажись от диагностики и продолжай записывать заезды. На вкладке можно записать пуск двигателя, включить сбор статистики ЭБУ при заездах и передать файлы JSON на компьютер. Перезапись старых файлов требует отдельного согласия.

Профили, индекс истории и контрольные сохранения сессий находятся в каталоге `records` внутри данных приложения. Готовые ZIP сохраняются в `exports` при передаче.

- В **iOS** содержимое Documents открыто через приложение «Файлы». Найди Race Logger URN и каталог `exports`. Передача также доступна из истории.
- В **Android** записи находятся в закрытом каталоге приложения. При передаче система предложит выбрать получателя или место сохранения и предоставит доступ только к выбранному ZIP или файлам диагностики.

При удалении приложения можно потерять локальные записи. Экспортируй нужные ZIP заранее. Ты сам выбираешь, когда и кому отправить файл.

### Следующий этап

Проверить реальные частоты и временные шкалы на устройствах, откалибровать оси автомобиля и перейти к длительной записи с дисковой очередью. Проверить каждый канал и сравнить задержки BLE и MFi с реальным vLinker MS. Собственный модуль расширяет набор источников по [ADR 0003](../docs/decisions/0003-phone-recorder.md).
