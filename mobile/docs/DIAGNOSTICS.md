# OBD diagnostics · Диагностика ЭБУ

[English](#english) · [Русский](#русский) · [JSON](#json)

## English

On the first tap of **Диагностика**, choose a whole number from **2 to 20 GB** and confirm with **Задать лимит**, or select **Отказаться от диагностики**. There is no preset limit. Dismissing or declining keeps the regular recorder available without diagnostic collection. You can reopen the tab to choose later. Saving the limit enables access to diagnostics without starting a recording.

**Диагностика** is an independent foreground recorder. Select a car, switch out of demo mode and connect a vLinker MS via BLE or MFi. To observe a normal engine start, connect with ignition on and engine off, check that RPM is available, tap **Начать диагностику** before the start and keep the app open. Stop manually or wait for the 60 second limit. No track, phone motion, location or weather request is needed. A disconnection finalises the received part if it contains readings. The standalone capture is buffered in memory until finalisation. A forced app exit can lose it.

To also collect data during regular drives, enable **Сохранять статистику ЭБУ** and apply. This keeps only the real adapter's valid readings after a successful run save. It does not change run ZIPs, request GPS, record in the background or increase the normal run polling rate. Synthetic inputs and phone-only sessions do not enter the diagnostic queue. When the phone is disconnected, it cannot observe a start.

### Storage and transfer

- The saved limit can be changed on the Diagnostics tab. The minimum setting is 2 GB (1 GB = 1,000,000,000 bytes). No storage is preallocated. The budget counts file content in `records`, `exports` and `diagnostics`, including profiles, settings, checkpoints, session index, saved runs and ZIP copies. Application binaries, OS caches, filesystem overhead and transient atomic writes are outside it.
- Both automatic collection during runs and oldest-first overwrite start disabled. At 80% the app suggests moving data to the PC. Confirming overwrite permits replacing the oldest diagnostic files, even those not yet transferred. Reducing the limit with overwrite enabled can remove them immediately. Removing a run or clearing ZIPs always needs a separate user action.
- If protected files alone cannot fit, increase the limit or free space. Existing data from earlier builds are preserved on upgrade. A failed save can be retried before closing the app. A run ZIP needs room for its own copy. Clear old ZIPs to reclaim space without deleting runs.
- **Передать статистику на ПК** shares up to 100 files using the OS share sheet. Use **Далее** to select a later batch. Choose a trusted destination that accepts multiple JSON files. No telemetry is sent automatically. Check file counts and dates on the PC after import. Only then confirm deletion of that batch on the phone. Opening the sheet does not prove delivery. Choose **Оставить на телефоне** to keep the files. The selection remains protected from rotation across restarts until you make a choice. You can resend it. Up to 14 KiB of the budget is reserved for the list while statistics exist.
- Save diagnostic files in a dedicated local folder. Each file contains a vehicle profile name and ID, observation time and OBD data including speed when available. They are unencrypted. No GPS coordinates, adapter IDs, venue names, motion sensor data or VIN are exported. The analysis program runs separately on the PC.

## Русский

При первом нажатии на вкладку **Диагностика** выбери от **2 до 20 ГБ** с шагом 1 ГБ и нажми **Задать лимит**. Значения по умолчанию нет. Кнопка **Отказаться от диагностики** или закрытие окна оставит тебя на прежнем экране. Можно продолжать записывать заезды, отдельная статистика собираться не будет. Когда решишь включить диагностику, нажми на вкладку ещё раз.

### Как записать пуск

1. На вкладке **Диагностика** выбери автомобиль. Место и конфигурацию трассы заполнять не нужно. Если выбрана имитация, выйди из неё.
2. При включённом зажигании подключи vLinker MS по BLE или MFi. Дождись, пока ЭБУ ответит на запрос оборотов. Нажми **Начать диагностику** до обычного запуска двигателя.
3. Оставь приложение открытым и останови запись после запуска. Через 60 секунд запись завершится сама. При обрыве связи сохраняется полученная часть. До завершения отдельной диагностики отсчёты находятся в оперативной памяти и могут потеряться, если принудительно закрыть программу.
4. Для накопления статистики в обычных заездах включи **Сохранять статистику ЭБУ** и примени настройки. После сохранения заезда с vLinker MS приложение дополнительно сохранит достоверно декодированные ответы адаптера. Частота опроса и схема ZIP заезда останутся прежними. Имитации и записи без адаптера в статистику не попадают.

Телефон не запускает сбор в фоне. Без активной записи и подключённого адаптера пуск не попадёт в историю.

### Память и перенос

- Лимит сохраняется после перезапуска, его можно изменить на вкладке «Диагностика». Минимальный лимит равен 2 ГБ, максимум 20 ГБ. Один ГБ равен 1 000 000 000 байт. Приложение занимает место по мере записи без предварительного выделения 2 ГБ. Считаются фактические размеры файлов в `records`, `exports` и `diagnostics`. Сюда входят профили, настройки, индекс, контрольные сохранения, заезды, их копии ZIP и файлы статистики. Само приложение, системные кэши, накладные расходы файловой системы и кратковременные копии во время атомарной записи в лимит не входят.
- При заполнении на 80% появится предупреждение. Автосбор при заездах и перезапись изначально выключены. Если разрешить перезапись, приложение сможет удалять самую старую статистику, включая ещё не переданные файлы. При уменьшении лимита это может произойти сразу после подтверждения. Программа не удаляет автоматически заезды, профили и ZIP.
- Если защищённые данные не помещаются, увеличь лимит или удали ненужные копии ZIP. Для создания ZIP нужно место под отдельный файл. При обновлении существующие данные сохраняются. Если сохранение не удалось, освободи место и повтори сохранение до выхода из приложения.
- Нажми **Передать статистику на ПК**. В одной партии до 100 файлов JSON, начиная с самых старых. Кнопка **Далее** позволяет выбрать следующую партию. Выбери получателя, который принимает несколько файлов. В iOS источники также видны в «Файлы» → Race Logger URN → diagnostics. Анализ выполняется на компьютере отдельно от мобильного логгера.
- Сохрани файлы в отдельную папку, импортируй их на компьютере, проверь количество и даты. Затем подтверди удаление переданной партии на телефоне. Открытие меню обмена само по себе ничего не удаляет. При отмене выбери **Оставить на телефоне**. Пока ты не выберешь действие, текущая партия защищена от перезаписи даже после перезапуска приложения. Её можно передать повторно. Пока есть статистика, под список передачи резервируется до 14 КиБ в пределах лимита.
- Файлы содержат название и идентификатор профиля машины, время и показания ЭБУ, включая скорость при её наличии. Они не зашифрованы. Координаты, VIN, идентификатор адаптера, названия трасс и показания датчиков движения телефона в них не входят.

## JSON

One UTF-8 `diag-<epochMillis>-<sessionId>.json` per completed capture. This example illustrates the wire format only.

```json
{
  "format": "urn-vehicle-diagnostics",
  "schemaVersion": 1,
  "testFixture": false,
  "sessionId": "example-session",
  "vehicleId": "example-vehicle",
  "vehicleName": "Car",
  "startedAtEpochMillis": 1798329600000,
  "platform": "IOS",
  "mode": "MFI",
  "kind": "DIAGNOSTIC",
  "durationMillis": 50,
  "stopReason": "USER_STOP",
  "rpmMisses": 0,
  "samples": [{"timeUs": 48000, "channel": "engine.rpm", "value": 201.25}]
}
```

`platform` is IOS or ANDROID, `mode` is BLE or MFI. `kind` is DIAGNOSTIC or RUN. A RUN shares its session ID with the corresponding ZIP. `rpmMisses` is emitted for dedicated captures only and counts ambiguous or undecodable RPM replies. It cannot count lost ECU measurements.

| Channel | Unit | Mode 01 PID |
|---|---|---|
| engine.rpm | rpm | 0C |
| vehicle.speed | m/s | 0D |
| environment.temperature | °C | 46 |
| environment.pressure | hPa | 33 |
| ecu.voltage | V | 42 |
| engine.coolantTemperature | °C | 05 |
| engine.oilTemperature | °C | 5C |

`timeUs` is monotonic time since capture start at phone receipt of a reply. Optional PIDs depend on the car. Only separate diagnostic captures request the last three channels. At 0 < RPM ≤ 500 the dedicated poller prioritizes RPM exclusively. It allows a single request in flight with a minimum 5 ms between RPM request starts. This ceiling of 200 requests/s is **not** a promised sample rate. Replies can be delayed, repeated or filtered. Missing data are not filled. Engine control module voltage differs from battery terminal voltage. Do not infer compression pressure or rated power from these measurements.
