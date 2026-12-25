# Race Logger URN · Vehicle Node

[English](#english) · [Русский](#русский)

**EN** · Record a drive on your iPhone or Android phone and export one ZIP to [Race Logger URN for Windows](https://github.com/falcon-ts50/race-logger-urn). The phone saves each run locally. Its built-in sensors work independently of the vehicle’s make or model.

**RU** · Запиши заезд на iPhone или Android и передай один ZIP в [Race Logger URN для Windows](https://github.com/falcon-ts50/race-logger-urn). Заезд хранится на телефоне. Для записи со встроенных датчиков смартфона марка и модель машины не важны.

## English

[First recording](mobile/README.md#first-phone-test) · [iPhone setup](docs/IOS-FIRST-TEST.md) · [ZIP format](mobile/docs/ARCHIVE-FORMAT.md) · [Roadmap](docs/ROADMAP.md)

### Three recording setups

| Equipment | What it adds | Status in 0.1.1 |
|---|---|---|
| **Phone only** | Accelerometer and gyroscope, with optional position and ground speed | Native iOS and Android sensor support. Physical device testing is pending |
| **Phone + off-the-shelf OBD adapter** | ECU speed, RPM, outside air temperature and barometric pressure | [vLinker MS](mobile/README.md#vlinker-ms-and-environment) over BLE on iOS and Android. Build 4 adds experimental MFi on iPhone. Hardware testing pending |
| **Phone + custom URN reader** | Passive Classical CAN and CAN FD reception, frame timestamps and additional decoded signals | Extended simulation and bench firmware. Frame reception and the phone connection are still planned |

The phone and vLinker MS share the same recording. The adapter simulations already show what happens when the connection drops. The phone keeps recording, and only the vehicle channels have a gap.

Available signals depend on the vehicle, adapter and decoder. Even with CAN FD support, the gateway may not expose transmission or ABS messages at the OBD port. Pedal data, individual wheel speeds and ABS/ESP intervention need verification for each setup.

### Try it now

1. In the [mobile app](mobile/README.md#english), create a vehicle, venue and layout. Select **Датчики телефона** (phone sensors). You can save the tyre model in the vehicle profile.
2. Record a few seconds, stop and open **Заезды** (recordings). Location is optional for each run. Shared archives can contain precise coordinates.
3. Tap **Поделиться ZIP** (share ZIP) and transfer the archive to your computer. In a desktop build that supports mobile schema 1, choose **Recording history → Import phone ZIP**.
4. To test a dropout, select either adapter simulation and record for 35 seconds. Vehicle readings disappear at 20 seconds and return at 30 seconds. Phone readings continue throughout.

**Recording limits.** Each run lasts up to 60 seconds while the app is open. Accelerometer readings include gravity and use phone axes. Vehicle-axis calibration and long background recordings are planned. Modes marked **Тест** use synthetic data.

### Custom reader and backup storage

The URN reader will stream frames to the phone. **Optional microSD backup** could preserve raw frames when the wireless link falls behind. Phone recording works without a card. Automatic gap recovery from a backup is still planned.

The proposed bench setup pairs a LILYGO T-CAN485 based on the original ESP32 with an external MCP2518FD controller and ATA6560 transceiver. The original ESP32's built-in TWAI supports Classical CAN only. We plan to compare BLE and local Wi-Fi for the phone connection. The Bluetooth Classic SPP test on a PC does not establish iPhone compatibility.

**M0 firmware is for bench testing only. Do not connect the prototype to a vehicle or power it from OBD.** It only sends a heartbeat over USB and Bluetooth SPP. Read the [safety checks](docs/SAFETY.md) before testing.

### Development

- [Mobile app](mobile/README.md#english) covers Kotlin Multiplatform, Compose Multiplatform, builds and tests.
- [Architecture](docs/ARCHITECTURE.md) and [desktop integration](docs/INTEGRATION.md) cover data sources, clocks and file exchange.
- [ADR 0003](docs/decisions/0003-phone-recorder.md) explains why the phone owns the recording. [ADR 0002](docs/decisions/0002-can-fd.md) covers CAN FD requirements.
- Hardware resources include the [parts list](docs/BOM.md), [pinout](docs/PINOUT.md), [URN1 protocol](docs/PROTOCOL.md) and [test plan](docs/TEST_PLAN.md).
- [Bench setup](docs/START_HERE.md) and [firmware](firmware/) cover the ESP32 heartbeat.
- [Project context](docs/PROJECT_CONTEXT.md) lists decisions and open questions.

Run the hardware-free checks from the repository root.

```bash
python3 tools/check_stream.py samples/demo.urnlog
python3 tools/check_stream.py samples/demo-canfd.urnlog
python3 -m unittest discover -s tests -v
```

The mobile app, firmware and desktop app have independent releases. This repository uses the [Apache License 2.0](LICENSE).

## Русский

[Первый запуск](mobile/README.md#первый-тест-на-телефоне) · [Установка на iPhone](docs/IOS-FIRST-TEST.md) · [Формат ZIP](mobile/docs/ARCHIVE-FORMAT.md) · [План разработки](docs/ROADMAP.md)

### Три варианта записи

| Оборудование | Что даёт | Состояние в версии 0.1.1 |
|---|---|---|
| **Только телефон** | Акселерометр, гироскоп, по желанию координаты и скорость по геопозиции | Подключены системные датчики iOS и Android. Нужна проверка на устройствах |
| **Телефон и серийный OBD-адаптер** | Скорость ЭБУ, обороты, наружная температура и атмосферное давление | [vLinker MS](mobile/README.md#vlinker-ms-и-условия-заезда) по BLE на iOS и Android. Сборка 4 добавляет экспериментальный режим MFi на iPhone. Нужна проверка на устройстве |
| **Телефон и собственный считыватель URN** | Пассивный приём Classical CAN и CAN FD, время получения кадров и дополнительные сигналы после декодирования | Есть имитация расширенного набора и стендовая прошивка. Приём кадров и связь с телефоном ещё предстоит реализовать |

Телефон и vLinker MS сохраняют данные в одном заезде. В тестовых сценариях уже можно проверить, что произойдёт при потере связи. Телефон продолжит запись, а пропуск останется только в данных автомобиля.

Доступность сигналов зависит от автомобиля, адаптера и декодера. Даже при поддержке CAN FD диагностический шлюз может не передавать на разъём OBD сообщения коробки передач или ABS. Данные педалей, скорости отдельных колёс и срабатывания ABS/ESP нужно проверять для каждой конфигурации.

### Как проверить сейчас

1. В [мобильном приложении](mobile/README.md#русский) создай профили машины, места и конфигурации. Выбери **«Датчики телефона»**. В профиле машины можно сохранить модель шин.
2. Запиши несколько секунд, останови запись и открой **«Заезды»**. Геопозиция включается отдельно для каждого заезда. В архив могут попасть точные координаты.
3. Нажми **«Поделиться ZIP»** и передай архив на компьютер. В настольной сборке с поддержкой мобильной схемы 1 выбери **«История заездов» → «Импорт ZIP с телефона»**.
4. Для проверки разрыва связи выбери любой тестовый режим с адаптером и запиши 35 секунд. На 20-й секунде показания автомобиля исчезнут, на 30-й появятся вновь. Датчики телефона продолжат запись всё это время.

**Ограничения записи.** Один заезд длится до 60 секунд при открытом приложении. Акселерометр учитывает гравитацию и измеряет ускорение в осях телефона. Калибровка по осям автомобиля и длительная фоновая запись пока в планах. Все режимы с пометкой **«Тест»** используют синтетические данные.

### Собственный считыватель и резервная запись

Модуль URN будет передавать кадры приложению. **Резервная запись на microSD** позволит сохранить сырые кадры, если беспроводной канал не успевает их передать. Телефон записывает заезд без карты. Автоматическое восстановление пропусков из резервного файла пока в планах.

Для стенда рассматриваются LILYGO T-CAN485 с оригинальным ESP32 и внешний контроллер MCP2518FD с трансивером ATA6560. Встроенный TWAI оригинального ESP32 поддерживает только Classical CAN. Для связи с телефоном предстоит сравнить BLE и локальный Wi-Fi. Тест Bluetooth Classic SPP с ПК не подтверждает совместимость с iPhone.

**Прошивка M0 предназначена только для лабораторного стола. Подключать прототип к машине и питать его от OBD нельзя.** В прошивке включён только сигнал работоспособности по USB и Bluetooth SPP. Перед испытаниями нужны [проверки безопасности](docs/SAFETY.md).

### Разработка

- [Мобильный проект](mobile/README.md#русский) — Kotlin Multiplatform, Compose Multiplatform, сборка и проверки для обеих ОС.
- [Архитектура](docs/ARCHITECTURE.md) и [интеграция с ПК](docs/INTEGRATION.md) — источники, шкалы времени и обмен.
- [ADR 0003](docs/decisions/0003-phone-recorder.md) — приоритет телефона и резервная роль карты. [ADR 0002](docs/decisions/0002-can-fd.md) — требования CAN FD.
- [Компоненты](docs/BOM.md), [выводы платы](docs/PINOUT.md), [протокол URN1](docs/PROTOCOL.md) и [план испытаний](docs/TEST_PLAN.md) — аппаратная ветка.
- [Запуск стенда](docs/START_HERE.md) и [прошивка](firmware/) — тестовый сигнал ESP32.
- [Контекст проекта](docs/PROJECT_CONTEXT.md) — принятые решения и открытые вопросы.

Проверки без оборудования запускаются из корня репозитория.

```bash
python3 tools/check_stream.py samples/demo.urnlog
python3 tools/check_stream.py samples/demo-canfd.urnlog
python3 -m unittest discover -s tests -v
```

Мобильное приложение, прошивка и настольная программа выпускаются независимо. Лицензия репозитория — [Apache License 2.0](LICENSE).
