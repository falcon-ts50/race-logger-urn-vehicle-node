package io.github.falconts50.urn.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.falconts50.urn.mobile.core.DemoScenario

private val Background = Color(0xFF0B1119)
private val Surface = Color(0xFF151F2B)
private val Muted = Color(0xFF9BAFC2)
private val Accent = Color(0xFF69D8D6)
private val TestAmber = Color(0xFFFFCF73)
private enum class Screen(val title: String, val symbol: String) {
    RECORD("Запись", "●"), PROFILES("Профили", "＋"), HISTORY("Заезды", "≡"),
    DIAGNOSTICS("Диагностика", "∿")
}

@Composable
fun UrnApp(platform: AppPlatform) {
    val controller = remember(platform) { AppController(platform) }
    DisposableEffect(controller) { onDispose { controller.close() } }
    val state by controller.state.collectAsState()
    var screen by remember { mutableStateOf(Screen.RECORD) }
    var requestLimit by remember { mutableStateOf(false) }
    fun navigate(target: Screen) {
        if (target == Screen.DIAGNOSTICS && state.storage.limitGb == null) requestLimit = true
        else screen = target
    }
    MaterialTheme(colorScheme = darkColorScheme(
        primary = Accent, onPrimary = Background, secondary = Muted,
        background = Background, surface = Surface, onSurface = Color(0xFFEDF4FA),
        surfaceVariant = Color(0xFF202D3A), onSurfaceVariant = Muted,
        error = Color(0xFFFF938C), outline = Color(0xFF425366),
    )) {
        if (requestLimit) {
            FirstDiagnosticLimit(state, controller, dismiss = { requestLimit = false }, saved = {
                requestLimit = false
                screen = Screen.DIAGNOSTICS
            })
        }
        Scaffold(
            containerColor = Background,
            topBar = {
                Column {
                    BrandHeader(state.device, state.adapter.phase)
                    if (state.storage.nearLimit && screen != Screen.DIAGNOSTICS && !state.recording) {
                        TextButton(onClick = { navigate(Screen.DIAGNOSTICS) }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (state.storage.maintenanceWarning != null) "Проверьте хранилище · Диагностика"
                                else "Занято ≥ 80% лимита · Открыть диагностику", color = TestAmber)
                        }
                    }
                }
            },
            bottomBar = {
                Column(Modifier.fillMaxWidth().background(Surface)) {
                    if (!state.loading && (state.recording || state.pendingSave ||
                        screen == Screen.RECORD || screen == Screen.DIAGNOSTICS)) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                            CaptureButton(state, controller, screen == Screen.DIAGNOSTICS)
                        }
                    }
                    NavigationBar(containerColor = Surface) {
                        Screen.entries.forEach { item ->
                            NavigationBarItem(selected = screen == item, enabled = !state.loading, onClick = { navigate(item) },
                                icon = { Text(item.symbol, style = MaterialTheme.typography.titleLarge) },
                                label = { Text(item.title, style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis) })
                        }
                    }
                }
            },
        ) { insets ->
            Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
                if (state.loading) {
                    Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        CircularProgressIndicator()
                        Text("Открываем сохранённые профили и заезды…", color = Muted)
                    }
                } else key(screen) {
                    val scroll = rememberScrollState()
                    val message = state.error ?: state.notice
                    LaunchedEffect(message, state.diagnosticRecording) {
                        if (message != null || state.diagnosticRecording) scroll.scrollTo(0)
                    }
                    Column(Modifier.widthIn(max = 680.dp).fillMaxWidth()
                        .imePadding().verticalScroll(scroll).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (state.pendingSave && !state.busy) {
                            val hint = if (state.storage.limitGb == null) "Освободите место и повторите сохранение."
                                else "Освободите место или увеличьте лимит в «Диагностике» и повторите сохранение."
                            Text("$hint " +
                                "При закрытии приложения несохранённые данные могут потеряться.", color = TestAmber)
                        }
                        if (message != null) MessageCard(message, state.error != null, controller::dismissMessage)
                        when (screen) {
                            Screen.RECORD -> RecordScreen(state, controller) { screen = Screen.PROFILES }
                            Screen.PROFILES -> ProfilesScreen(state, controller)
                            Screen.HISTORY -> HistoryScreen(state, controller)
                            Screen.DIAGNOSTICS -> DiagnosticsScreen(state, controller) { screen = Screen.PROFILES }
                        }
                        Text("Версия 0.1.1 (4) · ${platform.platformName}",
                            style = MaterialTheme.typography.labelSmall, color = Muted,
                            modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 8.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun BrandHeader(device: Boolean, phase: AdapterPhase) {
    Column(Modifier.fillMaxWidth().background(Background).statusBarsPadding().padding(20.dp, 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Race Logger URN", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        val source = when {
            !device -> "ИМИТАЦИЯ · ТЕСТОВЫЕ ДАННЫЕ"
            phase == AdapterPhase.READY || phase == AdapterPhase.RECORDING -> "ТЕЛЕФОН + vLinker MS"
            else -> "ДАТЧИКИ ТЕЛЕФОНА"
        }
        Text(source, color = if (device) Accent else TestAmber, style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun RecordScreen(state: AppState, controller: AppController, openProfiles: () -> Unit) {
    if (state.diagnosticRecording) {
        LiveReadings(state)
        return
    }
    SectionTitle("Подготовка записи", "Профили сохраняются и доступны при следующем запуске.")
    Panel {
        ProfileSelection(state, controller)
        TextButton(onClick = openProfiles, enabled = !state.recording && !state.busy && !state.pendingSave) {
            Text("Машина, шины и трасса")
        }
    }
    Panel {
        val enabled = state.storageReady && !state.recording && !state.busy && !state.pendingSave
        Text("Сохранение на телефоне", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        ChoiceField("Источник", if (state.device) "device" else state.scenario.name,
            listOf("device" to "Датчики телефона") + DemoScenario.entries.map { it.name to "Тест · " + scenarioTitle(it) },
            enabled = enabled, onSelect = { controller.selectInput(if (it == "device") null else DemoScenario.valueOf(it)) })
        if (state.device) {
            Text("Акселерометр с гравитацией и гироскоп в осях телефона. Калибровки по осям автомобиля пока нет.",
                color = Muted, style = MaterialTheme.typography.bodyMedium)
            if (!state.recording) Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = state.location, enabled = enabled, onCheckedChange = controller::includeLocation)
                Text("Добавить геопозицию в этот заезд и его ZIP", style = MaterialTheme.typography.bodyMedium)
            }
            if (state.location && !state.recording) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = state.weather, enabled = enabled, onCheckedChange = controller::includeWeather)
                    Text("Запросить погоду у Open-Meteo один раз", style = MaterialTheme.typography.bodyMedium)
                }
                Text("Передадим координаты с округлением до 0,01°. Расчётные температура, влажность и давление попадут в ZIP.",
                    color = Muted, style = MaterialTheme.typography.bodySmall)
            }
            AdapterControls(state.adapter, enabled, state.recording, controller)
        } else {
            Text(scenarioDescription(state.scenario), color = Muted, style = MaterialTheme.typography.bodyMedium)
            Text("Все данные синтетические. В этом режиме датчики и Bluetooth выключены.",
                color = TestAmber, style = MaterialTheme.typography.bodySmall)
        }
        Text("До 60 секунд при открытом приложении.",
            color = Muted, style = MaterialTheme.typography.bodySmall)
    }
    LiveReadings(state)
}

@Composable
private fun LiveReadings(state: AppState) {
    Panel {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text(if (state.diagnosticRecording) "Запись диагностики" else if (state.recording) "Идёт запись" else "Длительность", color = Muted,
                    style = MaterialTheme.typography.labelLarge)
                Text(duration(state.elapsedMillis), style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold)
            }
            if (state.recording) CircularProgressIndicator(
                progress = { (state.elapsedMillis / 60_000f).coerceIn(0f, 1f) },
                modifier = Modifier.size(44.dp), strokeWidth = 3.dp)
        }
        if (state.recording || state.sampleCount > 0) {
            Text("${state.sampleCount} отсчётов", color = Muted, style = MaterialTheme.typography.bodySmall)
            val adapter = state.adapterConnected
            if (adapter != null && !state.device) Text(
                if (adapter) "Тестовый адаптер: соединение есть" else "Тестовый адаптер: разрыв связи · телефон продолжает запись",
                color = if (adapter) Accent else TestAmber, style = MaterialTheme.typography.bodySmall)
        }
        if (!state.diagnosticRecording && state.catalog.selectedMetadata() == null) {
            Text("Для записи выберите машину, место и конфигурацию.", color = Muted,
                style = MaterialTheme.typography.bodySmall)
        }
    }
    if (state.readings.isNotEmpty()) {
        SectionTitle("Показания", "Недоступные каналы не заменяются нулями.")
        Panel {
            if (state.readings.any { it.label.endsWith("Open-Meteo") }) {
                val uri = LocalUriHandler.current
                TextButton(onClick = { uri.openUri("https://open-meteo.com/") }) {
                    Text("Погодная модель · Open-Meteo ↗")
                }
            }
            state.readings.forEachIndexed { index, reading ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(reading.label, style = MaterialTheme.typography.bodyMedium)
                        if (reading.stale) Text("Нет свежих данных", color = TestAmber,
                            style = MaterialTheme.typography.labelSmall)
                    }
                    Text(reading.value, color = if (reading.stale) TestAmber else Color(0xFFEDF4FA),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (reading.unit.isNotEmpty() && reading.value != "—") Text(" ${reading.unit}", color = Muted,
                        style = MaterialTheme.typography.bodySmall)
                }
                if (index != state.readings.lastIndex) HorizontalDivider(color = Color(0xFF263646))
            }
        }
    }
}

@Composable
private fun AdapterControls(link: AdapterStatus, enabled: Boolean, recording: Boolean, controller: AppController,
    diagnostics: Boolean = false) {
    if (controller.adapterModes.isEmpty() || (recording && link.phase == AdapterPhase.IDLE)) return
    HorizontalDivider(color = Color(0xFF263646))
    val retry = link.phase == AdapterPhase.IDLE || link.phase == AdapterPhase.FAILED
    val message = when (link.phase) {
        AdapterPhase.IDLE -> if (diagnostics) "Для диагностики подключите адаптер и дождитесь ответа ЭБУ."
            else "Адаптер необязателен. При выборе устройства начнётся проверка параметров ЭБУ."
        AdapterPhase.SCANNING -> when {
            link.devices.isNotEmpty() -> "Выберите адаптер для проверки ЭБУ"
            link.mode == AdapterMode.MFI -> "Ждём vLinker MS, подключённый в настройках Bluetooth iPhone…"
            else -> "Ищем vLinker MS по BLE…"
        }
        AdapterPhase.CONNECTING -> "Подключаемся к vLinker MS…"
        AdapterPhase.PROBING -> "Проверяем обороты, скорость, температуру и давление воздуха…"
        AdapterPhase.READY, AdapterPhase.RECORDING -> link.message
        AdapterPhase.FAILED -> link.message + if (recording) " Запись с телефона продолжается." else ""
    }
    val title = link.mode?.let { "vLinker MS · ${it.label}" } ?: "vLinker MS"
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Text(message, color = if (link.phase == AdapterPhase.FAILED) TestAmber else Muted, style = MaterialTheme.typography.bodyMedium)
    if (recording) return
    if (retry) {
        if (AdapterMode.MFI in controller.adapterModes) {
            Text("Для MFi сначала подключите адаптер в настройках Bluetooth iPhone. Для BLE нужен режим BLE+BT.",
                color = Muted, style = MaterialTheme.typography.bodySmall)
            controller.mfiSigningWarning?.let { Text(it, color = TestAmber, style = MaterialTheme.typography.bodySmall) }
        }
        controller.adapterModes.forEach { mode ->
            OutlinedButton(onClick = { controller.scanAdapter(mode) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Text("Найти vLinker MS по ${mode.label}")
            }
        }
    }
    link.devices.forEach { (id, name) ->
        OutlinedButton(onClick = { controller.connectAdapter(id) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(name)
        }
    }
    if (link.phase != AdapterPhase.IDLE) TextButton(onClick = controller::disconnectAdapter, enabled = enabled) {
        Text(if (link.phase == AdapterPhase.READY) "Отключить адаптер"
            else if (diagnostics) "Отменить подключение" else "Оставить только телефон")
    }
}

@Composable
private fun CaptureButton(state: AppState, controller: AppController, diagnostics: Boolean) {
    when {
        state.pendingSave -> Button(onClick = controller::retrySave, enabled = !state.busy,
            modifier = Modifier.fillMaxWidth()) { Text(if (state.busy) "Сохраняем…" else "Повторить сохранение") }
        state.recording -> Button(onClick = controller::stop, enabled = !state.busy,
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF8C86), contentColor = Background),
            modifier = Modifier.fillMaxWidth()) { Text(if (state.busy) "Завершаем…" else "Остановить и сохранить") }
        diagnostics -> Button(onClick = { controller.startDiagnostics() },
            enabled = state.storageReady && state.storage.limitGb != null && !state.busy && state.device && state.catalog.selectedVehicleId != null &&
                state.rpmAvailable && state.adapter.phase == AdapterPhase.READY,
            modifier = Modifier.fillMaxWidth()) { Text("Начать диагностику") }
        else -> Button(onClick = controller::start,
            enabled = state.storageReady && !state.busy && state.catalog.selectedMetadata() != null && state.adapter.canStart,
            modifier = Modifier.fillMaxWidth()) {
            Text(when {
                state.busy -> "Подготавливаем…"
                !state.device -> "Начать тестовую запись"
                state.adapter.phase == AdapterPhase.READY -> "Начать запись с vLinker MS"
                else -> "Начать запись"
            })
        }
    }
}

@Composable
private fun ProfileSelection(state: AppState, controller: AppController) {
    val catalog = state.catalog
    val enabled = state.storageReady && !state.recording && !state.busy && !state.pendingSave
    ChoiceField("Машина", catalog.selectedVehicleId,
        catalog.vehicles.map { it.id to it.name }, enabled, controller::selectVehicle)
    catalog.selectedVehicleId?.let { id ->
        Text("Шины · " + (catalog.tyreModelByVehicle[id] ?: "модель не указана"), color = Muted)
    }
    ChoiceField("Автодром или маршрут", catalog.selectedVenueId,
        catalog.venues.map { it.id to it.name }, enabled, controller::selectVenue)
    ChoiceField("Конфигурация", catalog.selectedVenueId?.let { catalog.lastLayoutByVenue[it] },
        catalog.layouts.filter { it.venueId == catalog.selectedVenueId }.map { it.id to it.name },
        enabled, controller::selectLayout)
}

@Composable
private fun ProfilesScreen(state: AppState, controller: AppController) {
    var vehicleName by remember { mutableStateOf("") }
    var venueName by remember { mutableStateOf("") }
    var layoutName by remember { mutableStateOf("") }
    val enabled = state.storageReady && !state.recording && !state.busy && !state.pendingSave
    SectionTitle("Мои профили", "У места может быть несколько конфигураций. Последний выбор запоминается отдельно для каждого места.")
    Panel { ProfileSelection(state, controller) }
    state.catalog.selectedVehicleId?.let { id ->
        val saved = state.catalog.tyreModelByVehicle[id].orEmpty()
        var model by remember(id, saved) { mutableStateOf(saved) }
        Panel {
            Text("Шины выбранной машины", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(value = model, onValueChange = { if (it.length <= 128) model = it },
                label = { Text("Марка и модель шин") }, placeholder = { Text("Например, Michelin Pilot Sport 5") },
                enabled = enabled, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text("Для следующих заездов. Чтобы убрать модель, очисти поле и сохрани.", color = Muted)
            Button(onClick = { controller.saveTyreModel(id, model) }, enabled = enabled && model.trim() != saved) {
                Text("Сохранить шины")
            }
        }
    }
    ProfileEditor("Добавить машину", "Название машины", "Например, «Трековая машина»", vehicleName,
        enabled, { vehicleName = it }, { controller.addVehicle(vehicleName) })
    ProfileEditor("Добавить место", "Название автодрома или маршрута", "Например: Игора Драйв", venueName,
        enabled, { venueName = it }, { controller.addVenue(venueName) })
    val selectedVenue = state.catalog.venues.firstOrNull { it.id == state.catalog.selectedVenueId }
    ProfileEditor("Добавить конфигурацию", "Название конфигурации", "Например: Основная трасса", layoutName,
        enabled && selectedVenue != null, { layoutName = it }, { controller.addLayout(layoutName) },
        helper = selectedVenue?.let { "Для места: ${it.name}" } ?: "Сначала создайте или выберите место.")
    Text("Названия попадут в архив заезда и сохранятся при передаче другому человеку. " +
        "Место выбирается вручную. Если включить геопозицию перед записью, архив может содержать координаты.",
        color = Muted, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun ProfileEditor(title: String, label: String, placeholder: String, value: String,
    enabled: Boolean, change: (String) -> Unit, save: () -> Unit, helper: String? = null) {
    Panel {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (helper != null) Text(helper, color = Muted, style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(value = value, onValueChange = { if (it.length <= 128) change(it) },
            enabled = enabled, label = { Text(label) }, placeholder = { Text(placeholder) },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            supportingText = { Text("От 1 до 128 символов") })
        OutlinedButton(onClick = save, enabled = enabled && value.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text("Сохранить и выбрать")
        }
    }
}

@Composable
private fun FirstDiagnosticLimit(state: AppState, controller: AppController, dismiss: () -> Unit, saved: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var requested by remember { mutableStateOf<Int?>(null) }
    val limit = text.validLimit()
    val saving = requested != null && state.busy
    val enabled = state.storageReady && !state.busy && !state.recording
    LaunchedEffect(requested, state.storage.limitGb, state.busy, state.error) {
        if (requested != null && state.storage.limitGb == requested && !state.busy && state.error == null) saved()
    }
    AlertDialog(
        onDismissRequest = { if (!saving) dismiss() },
        title = { Text("Задайте лимит для диагностики") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Выберите общий лимит для заездов, профилей, ZIP и диагностики. Файлы занимают место по мере записи.")
                Text("Уже занято ${fileSize(state.storage.usedBytes)}. Автосбор и перезапись старой статистики требуют отдельного согласия.",
                    color = TestAmber, style = MaterialTheme.typography.bodyMedium)
                LimitPicker(text, enabled) { text = it }
                when {
                    !state.storageReady -> Text(state.error ?: "Хранилище недоступно.", color = MaterialTheme.colorScheme.error)
                    state.recording -> Text("Сначала остановите запись.", color = TestAmber)
                    requested != null && state.error != null -> Text(state.error, color = MaterialTheme.colorScheme.error)
                    else -> Text("Если отказаться, обычная запись заездов останется доступной.",
                        color = Muted, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(enabled = enabled && limit != null, onClick = {
                if (limit != null) {
                    requested = limit
                    controller.configureStorage(limit, collect = false, overwrite = false)
                }
            }) { Text(if (saving) "Сохраняем…" else "Задать лимит") }
        },
        dismissButton = {
            TextButton(onClick = dismiss, enabled = !saving) { Text("Отказаться от диагностики") }
        },
    )
}

private fun String.validLimit(): Int? = toIntOrNull()?.takeIf { it in LIMIT_RANGE }

@Composable
private fun LimitPicker(text: String, enabled: Boolean, change: (String) -> Unit) {
    OutlinedTextField(value = text, onValueChange = { value ->
        if (value.length <= 8 && value.all { it in '0'..'9' }) change(value)
    }, enabled = enabled, singleLine = true, label = { Text("Лимит, ГБ") },
        supportingText = { Text("Целое число от ${LIMIT_RANGE.first} до ${LIMIT_RANGE.last} ГБ") },
        isError = text.isNotEmpty() && text.validLimit() == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(LIMIT_RANGE.first, 10, LIMIT_RANGE.last).forEach { size ->
            OutlinedButton(onClick = { change(size.toString()) }, enabled = enabled,
                contentPadding = PaddingValues(horizontal = 4.dp), modifier = Modifier.weight(1f)) {
                Text("$size ГБ", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun DiagnosticsScreen(state: AppState, controller: AppController, openProfiles: () -> Unit) {
    val storage = state.storage
    val ready = state.storageReady && !state.busy && !state.recording
    val manageFirst = storage.nearLimit || storage.transfer.isNotEmpty() || state.pendingSave
    if (state.recording) {
        LiveReadings(state)
        if (state.diagnosticRecording) {
            Text("Оставьте приложение открытым. Запись завершится через 60 секунд от начала.",
                color = Muted, style = MaterialTheme.typography.bodyMedium)
        }
        return
    }

    if (manageFirst) StorageControls(storage, ready, controller)
    if (!state.pendingSave) {
        SectionTitle("Диагностика двигателя", "Обороты и другие показания ЭБУ для анализа на ПК. Без координат и выбора трассы.")
        Panel {
            val catalog = state.catalog
            ChoiceField("Машина", catalog.selectedVehicleId, catalog.vehicles.map { it.id to it.name },
                ready, controller::selectVehicle)
            if (catalog.selectedVehicleId == null) {
                TextButton(onClick = openProfiles, enabled = ready) { Text("Добавить машину") }
            }
            Text("Для записи запуска включите зажигание, подключите адаптер и начните диагностику до пуска двигателя. " +
                "Оставьте приложение открытым до завершения записи, максимум 60 секунд.",
                color = Muted, style = MaterialTheme.typography.bodyMedium)
            when {
                controller.adapterModes.isEmpty() -> Text("На этом устройстве подключение адаптера недоступно.", color = TestAmber)
                !state.device -> OutlinedButton(onClick = { controller.selectInput(null) },
                    enabled = ready, modifier = Modifier.fillMaxWidth()) { Text("Выйти из имитации и подключить адаптер") }
                else -> {
                    AdapterControls(state.adapter, ready, false, controller, diagnostics = true)
                    if (state.adapter.phase == AdapterPhase.READY && !state.rpmAvailable) {
                        Text("ЭБУ не передаёт обороты. Проверьте зажигание и подключитесь заново.", color = TestAmber)
                    }
                }
            }
        }
    }
    if (!manageFirst) StorageControls(storage, ready, controller)
}

private enum class StorageDialog { SETTINGS, TRANSFER, EXPORTS }

@Composable
private fun StorageControls(storage: StorageUi, enabled: Boolean, controller: AppController) {
    val used = storage.usedBytes
    val currentLimit = storage.limitGb ?: return
    val fraction = used.toFloat() / (currentLimit * GB)
    val count = storage.diagnostics
    val batch = storage.transfer.size
    var dialog by remember { mutableStateOf<StorageDialog?>(null) }
    var limitText by remember(currentLimit) { mutableStateOf(currentLimit.toString()) }
    var collect by remember(storage.collect) { mutableStateOf(storage.collect) }
    var overwrite by remember(storage.overwrite) { mutableStateOf(storage.overwrite) }
    val limit = limitText.validLimit()
    val changed = limit != currentLimit || collect != storage.collect || overwrite != storage.overwrite

    SectionTitle("Память телефона", "Лимит для заездов, профилей, архивов ZIP и диагностики.")
    Panel {
        Text("${fileSize(used)} из $currentLimit ГБ", style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold)
        LinearProgressIndicator(progress = { fraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(),
            color = if (storage.nearLimit) TestAmber else Accent)
        Text("Заезды и профили · ${fileSize(used - storage.diagnosticBytes - storage.exportBytes)}\n" +
            "Копии ZIP · ${fileSize(storage.exportBytes)}\n" +
            "Статистика · ${fileSize(storage.diagnosticBytes)} · файлов $count",
            color = Muted, style = MaterialTheme.typography.bodyMedium)
        if (storage.overwritten > 0) Text("С начала работы приложения перезаписано файлов статистики: ${storage.overwritten}.",
            color = TestAmber, style = MaterialTheme.typography.bodySmall)
        storage.maintenanceWarning?.let { Text(it, color = TestAmber) }
        if (storage.nearLimit && storage.maintenanceWarning == null) {
            Text(when {
                count == 0 -> "Лимит почти исчерпан. Увеличьте его или освободите место вручную."
                storage.overwrite -> "Занято 80% лимита или больше. Перенесите статистику до перезаписи старых файлов."
                else -> "Занято 80% лимита или больше. Перенесите статистику, чтобы хватило места для новых записей."
            }, color = TestAmber)
        }
        if (batch > 0) {
            HorizontalDivider()
            Text("Передача на компьютер · файлов $batch", style = MaterialTheme.typography.titleMedium)
            Text("Меню обмена не подтверждает доставку. Проверьте на компьютере все файлы этого пакета.",
                color = TestAmber, style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { controller.shareDiagnostics() }, enabled = enabled,
                modifier = Modifier.fillMaxWidth()) { Text("Передать эту партию повторно") }
            OutlinedButton(onClick = { dialog = StorageDialog.TRANSFER }, enabled = enabled,
                modifier = Modifier.fillMaxWidth()) { Text("Копия на ПК проверена, удалить с телефона") }
            TextButton(onClick = { controller.cancelTransfer() }, enabled = enabled) { Text("Оставить на телефоне") }
        } else if (count > 0) {
            val pages = (count - 1) / BATCH_SIZE + 1
            var page by remember(count) { mutableStateOf(0) }
            Text("Для анализа на ПК передайте JSON через системное меню. В файлах есть название машины, время и показания ЭБУ.",
                color = Muted, style = MaterialTheme.typography.bodyMedium)
            if (pages > 1) {
                Text("Файлы по дате, начиная со старых. Партия ${page + 1} из $pages.")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { page-- }, enabled = enabled && page > 0) { Text("Назад") }
                    TextButton(onClick = { page++ }, enabled = enabled && page + 1 < pages) { Text("Далее") }
                }
            }
            OutlinedButton(onClick = { controller.shareDiagnostics(page) }, enabled = enabled,
                modifier = Modifier.fillMaxWidth()) { Text("Передать статистику на ПК") }
        }
        if (storage.exportBytes > 0) {
            TextButton(onClick = { dialog = StorageDialog.EXPORTS }, enabled = enabled) { Text("Очистить копии ZIP") }
        }
    }
    Panel {
        Text("Лимит и сбор данных", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        LimitPicker(limitText, enabled) { limitText = it }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = collect, enabled = enabled, onCheckedChange = { collect = it })
            Text("Сохранять статистику ЭБУ без GPS при заездах с vLinker MS", style = MaterialTheme.typography.bodyMedium)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = overwrite, enabled = enabled, onCheckedChange = { overwrite = it })
            Text("Перезаписывать самую старую статистику при нехватке места", style = MaterialTheme.typography.bodyMedium)
        }
        Text(if (overwrite) "Можно потерять даже те файлы, которые ещё не перенесены на ПК. Заезды и ZIP сохранятся."
            else "Без перезаписи новые данные могут не сохраниться, когда свободное место закончится.",
            color = if (overwrite) TestAmber else Muted, style = MaterialTheme.typography.bodySmall)
        Button(onClick = {
            if (limit != null) {
                if (limit < currentLimit || (overwrite && !storage.overwrite)) dialog = StorageDialog.SETTINGS
                else controller.configureStorage(limit, collect, overwrite)
            }
        }, enabled = enabled && changed && limit != null, modifier = Modifier.fillMaxWidth()) {
            Text("Применить настройки")
        }
    }
    val dismiss = { dialog = null }
    when (dialog) {
        StorageDialog.SETTINGS -> Confirmation("Изменить настройки памяти?",
            "Новый лимит — $limit ГБ. " + (if (overwrite)
                "Самые старые файлы статистики будут перезаписываться, даже если вы не передали их на ПК. " +
                    "Если данные не помещаются, удаление может начаться сразу. "
            else "Перезапись выключена. Если данные не помещаются, потребуется освободить место вручную. ") +
                "Заезды и их ZIP автоматически не удаляются.", "Применить", dismiss) {
            if (limit != null) controller.configureStorage(limit, collect, overwrite)
        }
        StorageDialog.TRANSFER -> Confirmation("Удалить переданные файлы?",
            "С телефона будет безвозвратно удалена статистика из последнего пакета ($batch файлов). " +
                "Убедитесь, что все файлы открываются на ПК. Остальные записи останутся на телефоне.",
            "Удалить", dismiss) { controller.confirmTransfer() }
        StorageDialog.EXPORTS -> Confirmation("Очистить копии ZIP?",
            "Архивы заездов внутри приложения будут удалены. Сами заезды и статистика останутся на телефоне.",
            "Очистить", dismiss) { controller.clearExports() }
        null -> Unit
    }
}

@Composable
private fun Confirmation(title: String, description: String, confirm: String, dismiss: () -> Unit, action: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = { Text(description) },
        confirmButton = { TextButton(onClick = { dismiss(); action() }) { Text(confirm, color = TestAmber) } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Отмена") } })
}

private fun fileSize(bytes: Long): String {
    if (bytes < 1_000L) return "${bytes.coerceAtLeast(0)} Б"
    val (unit, divisor) = when {
        bytes < 1_000_000L -> "кБ" to 1_000L
        bytes < GB -> "МБ" to 1_000_000L
        else -> "ГБ" to GB
    }
    val hundredths = ((bytes % divisor) * 100 / divisor).toString().padStart(2, '0')
    return "${bytes / divisor},$hundredths $unit"
}

@Composable
private fun HistoryScreen(state: AppState, controller: AppController) {
    var deleting by remember { mutableStateOf<HistoryItem?>(null) }
    deleting?.let { item ->
        Confirmation("Удалить заезд и его ZIP?", "${item.car} · ${item.title}\n${item.timestamp}\n\n" +
            "Запись и её архив на телефоне будут удалены без возможности восстановления. Уже сохранённые файлы статистики останутся на телефоне.",
            "Удалить", { deleting = null }) { controller.deleteRun(item.id) }
    }
    SectionTitle("История заездов", "${state.history.size} сохранённых записей")
    Panel {
        Text("Как передать запись", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text("Заезды хранятся внутри приложения. Кнопка «Поделиться ZIP» откроет системное меню: " +
            "можно сохранить архив в файлы или отправить через мессенджер.", color = Muted,
            style = MaterialTheme.typography.bodyMedium)
        Text("Архив может содержать координаты, названия машины и трассы. " +
            "На ПК откройте «История заездов» → «Импорт ZIP с телефона» в версии с поддержкой мобильных архивов.",
            color = Muted, style = MaterialTheme.typography.bodySmall)
    }
    if (state.history.isEmpty()) Panel {
        Text("Первый заезд ещё впереди", style = MaterialTheme.typography.titleMedium)
        Text("Выберите профили на вкладке «Запись» и запустите короткую запись.", color = Muted)
    }
    state.history.forEach { item ->
        Panel {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (item.testFixture) "ТЕСТОВАЯ ЗАПИСЬ" else "ЗАПИСЬ С ТЕЛЕФОНА", color = if (item.testFixture) TestAmber else Accent, style = MaterialTheme.typography.labelSmall)
                Text(duration(item.durationMillis), color = Accent, style = MaterialTheme.typography.labelLarge)
            }
            Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(item.car, style = MaterialTheme.typography.bodyMedium)
            item.tyreModel?.let { Text("Шины · $it", color = Muted) }
            Text(item.timestamp, color = Muted, style = MaterialTheme.typography.bodySmall)
            val source = item.adapterMode?.let { "Телефон + vLinker MS · ${it.label}" } ?: scenarioTitle(item.scenario)
            Text("$source · ${item.sampleCount} отсчётов", color = Muted,
                style = MaterialTheme.typography.bodySmall)
            if (item.obdRates.isNotEmpty()) {
                Text("Среднее за весь заезд", style = MaterialTheme.typography.labelMedium)
                item.obdRates.forEach { Text(it, color = Muted, style = MaterialTheme.typography.bodySmall) }
            }
            if (item.interrupted) Text("Прерванная запись · восстановлены сохранённые данные", color = TestAmber,
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { controller.share(item.id) },
                enabled = !state.busy && !state.recording && !state.pendingSave,
                modifier = Modifier.fillMaxWidth()) { Text("Поделиться ZIP") }
            if (state.pendingRunId == item.id) {
                Text("Сохраните статистику перед удалением этого заезда.", color = TestAmber)
            } else TextButton(onClick = { deleting = item }, enabled = state.storageReady && !state.busy && !state.recording) {
                Text("Удалить заезд и его ZIP", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun ChoiceField(label: String, selectedId: String?, options: List<Pair<String, String>>,
    enabled: Boolean, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, color = Muted, style = MaterialTheme.typography.labelMedium)
        Box {
            OutlinedButton(onClick = { expanded = true }, enabled = enabled && options.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 13.dp)) {
                Text(options.firstOrNull { it.first == selectedId }?.second ?: "Выберите или добавьте профиль",
                    modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("⌄", modifier = Modifier.padding(start = 8.dp))
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { (id, name) ->
                    DropdownMenuItem(text = { Text(name) }, onClick = { expanded = false; onSelect(id) })
                }
            }
        }
    }
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Surface)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun SectionTitle(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(subtitle, color = Muted, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun MessageCard(message: String, error: Boolean, dismiss: () -> Unit) {
    Surface(color = if (error) Color(0xFF3B2429) else Color(0xFF193331), shape = RoundedCornerShape(12.dp)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(message, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = dismiss) { Text("OK") }
        }
    }
}

private fun scenarioTitle(scenario: DemoScenario?) = when (scenario) {
    null -> "Датчики телефона"
    DemoScenario.PHONE_ONLY -> "Только телефон"
    DemoScenario.PARTIAL_ADAPTER -> "Телефон + серийный OBD-адаптер"
    DemoScenario.EXTENDED_ADAPTER -> "Телефон + модуль URN CAN FD"
}
private fun scenarioDescription(scenario: DemoScenario) = when (scenario) {
    DemoScenario.PHONE_ONLY -> "Тестовые координаты, скорость и ускорения. Без педалей, оборотов и колёс."
    DemoScenario.PARTIAL_ADAPTER -> "Телефон и тестовые обороты двигателя со скоростью ЭБУ. С 20-й по 30-ю секунду связь прерывается."
    DemoScenario.EXTENDED_ADAPTER -> "Дополнительно тестовые педаль, тормоз, руль, скорости колёс и ABS/ESP. С 20-й по 30-ю секунду — разрыв связи."
}
private fun duration(millis: Long): String {
    val total = millis.coerceAtLeast(0L) / 1_000L
    return "${(total / 60L).toString().padStart(2, '0')}:${(total % 60L).toString().padStart(2, '0')}"
}
