package io.github.falconts50.urn.mobile.ui

import io.github.falconts50.urn.mobile.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
private data class SessionIndex(
    val schemaVersion: Int = 1,
    val sessionIds: List<String> = emptyList(),
    val activeSessionId: String? = null,
)

data class ReadingUi(val label: String, val value: String, val unit: String, val stale: Boolean)

data class HistoryItem(
    val id: String,
    val title: String,
    val car: String,
    val testFixture: Boolean,
    val timestamp: String,
    val durationMillis: Long,
    val scenario: DemoScenario?,
    val interrupted: Boolean,
    val sampleCount: Int,
    val tyreModel: String? = null,
    val obdRates: List<String> = emptyList(),
    val adapterMode: AdapterMode? = null,
)

data class AppState(
    val storage: StorageUi = StorageUi(),
    val diagnosticRecording: Boolean = false,
    val rpmAvailable: Boolean = false,
    val loading: Boolean = true,
    val storageReady: Boolean = false,
    val busy: Boolean = false,
    val catalog: ProfileCatalog = ProfileCatalog(),
    val scenario: DemoScenario = DemoScenario.PHONE_ONLY,
    val device: Boolean = false,
    val adapter: AdapterStatus = AdapterStatus(),
    val location: Boolean = false,
    val weather: Boolean = false,
    val recording: Boolean = false,
    val elapsedMillis: Long = 0,
    val adapterConnected: Boolean? = null,
    val readings: List<ReadingUi> = emptyList(),
    val sampleCount: Int = 0,
    val history: List<HistoryItem> = emptyList(),
    val pendingSave: Boolean = false,
    val pendingRunId: String? = null,
    val error: String? = null,
    val notice: String? = null,
)

/** A single recorder owner for the application. Changing screens never changes this owner. */
class AppController(
    private val platform: AppPlatform,
    private val workerDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val gate = Mutex()
    private val mutableState = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = mutableState.asStateFlow()
    private val indexJson = Json { encodeDefaults = true }
    private var index = SessionIndex()
    private var recorder: MobileRecorder? = null
    private var sink: PhoneSink? = null
    private var weatherJob: Job? = null
    private var startedMonotonicMicros = 0L
    private var pendingSession: RecordedSession? = null
    private var diagnostic: DiagnosticCapture? = null
    private var pendingDiagnostic: DiagnosticFile? = null
    private val storage = DiagnosticStorage(platform) { usage ->
        mutableState.update { it.copy(storage = usage) }
    }
    private val adapter: VLinker = VLinker(buildMap {
        platform.mfi?.let { put(AdapterMode.MFI, it) }
        platform.ble?.let { put(AdapterMode.BLE, it) }
    }, scope, platform::monotonicMicros, ::adapterChanged)
    private fun adapterChanged(status: AdapterStatus) {
        mutableState.update { it.copy(adapter = status,
            rpmAvailable = status.phase == AdapterPhase.READY && ObdPid.RPM in adapter.supported) }
    }
    val adapterModes: Set<AdapterMode> get() = adapter.modes
    val mfiSigningWarning: String? get() = platform.mfiSigningWarning

    init {
        scope.launch {
            gate.withLock {
                try {
                    load()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    mutableState.update {
                        it.copy(loading = false, storageReady = false,
                            error = "Не удалось прочитать сохранённые данные. Файлы не перезаписаны. ${detail(e)}")
                    }
                }
            }
        }
    }

    private suspend fun load() {
        storage.load()
        val catalog = platform.readText(CATALOG_FILE)?.let(CoreJson::decodeCatalog) ?: ProfileCatalog()
        index = platform.readText(INDEX_FILE)?.let { indexJson.decodeFromString<SessionIndex>(it) } ?: SessionIndex()
        require(index.schemaVersion == 1) { "Неподдерживаемая версия истории" }
        index.sessionIds.forEach(::requireSafeId)
        index.activeSessionId?.let(::requireSafeId)
        var recovered = false
        index.activeSessionId?.let { activeId ->
            val checkpoint = readSession(activeId)
            val finalized = checkpoint.markInterrupted()
            // Older builds may already exceed the new default. Never lock the user
            // out of storage controls or lose a valid checkpoint on recovery.
            platform.writeText(sessionFile(activeId), withContext(workerDispatcher) { CoreJson.encodeSession(finalized) })
            val next = index.copy(sessionIds = (listOf(activeId) + index.sessionIds).distinct(), activeSessionId = null)
            platform.writeText(INDEX_FILE, indexJson.encodeToString(next))
            storage.refresh()
            index = next
            recovered = true
        }
        val history = index.sessionIds.map { id ->
            val session = readSession(id)
            require(session.manifest.status != SessionStatus.IN_PROGRESS) { "Незавершённая запись в истории: $id" }
            historyItem(session)
        }
        mutableState.value = AppState(storage = mutableState.value.storage, loading = false, storageReady = true, catalog = catalog, history = history, device = platform.sensors != null,
            notice = if (recovered) "Восстановлена сохранённая часть предыдущей записи. Её состояние отмечено в истории." else null)
    }

    fun selectInput(scenario: DemoScenario?) {
        val state = mutableState.value
        if (state.recording || state.busy || state.pendingSave || (scenario == null && platform.sensors == null)) return
        adapter.stop()
        mutableState.update { it.copy(device = scenario == null, location = false, weather = false,
            scenario = scenario ?: DemoScenario.PHONE_ONLY, readings = emptyList(), adapterConnected = null,
            elapsedMillis = 0, sampleCount = 0, notice = null) }
    }

    private fun canConfigureAdapter(): Boolean = mutableState.value.let {
        it.storageReady && it.device && !it.recording && !it.pendingSave && !it.busy
    }

    fun scanAdapter(mode: AdapterMode) { if (canConfigureAdapter()) adapter.scan(mode) }
    fun connectAdapter(id: String) { if (canConfigureAdapter()) adapter.connect(id) }
    fun disconnectAdapter() { if (canConfigureAdapter()) adapter.stop() }

    fun includeLocation(enabled: Boolean) {
        mutableState.update { if (it.device && !it.recording && !it.busy && !it.pendingSave)
            it.copy(location = enabled, weather = enabled && it.weather) else it }
    }

    fun includeWeather(enabled: Boolean) {
        mutableState.update { if (it.device && it.location && !it.recording && !it.busy && !it.pendingSave)
            it.copy(weather = enabled) else it }
    }

    fun addVehicle(name: String) = changeCatalog { catalog ->
        val vehicle = VehicleProfile(platform.newId(), profileName(name))
        catalog.copy(vehicles = catalog.vehicles + vehicle, selectedVehicleId = vehicle.id)
    }

    fun addVenue(name: String) = changeCatalog { catalog ->
        val venue = VenueProfile(platform.newId(), profileName(name))
        catalog.copy(venues = catalog.venues + venue, selectedVenueId = venue.id)
    }

    fun addLayout(name: String) = changeCatalog { catalog ->
        val venueId = requireNotNull(catalog.selectedVenueId) { "Сначала выберите место" }
        val layout = LayoutProfile(platform.newId(), venueId, profileName(name))
        catalog.copy(layouts = catalog.layouts + layout,
            lastLayoutByVenue = catalog.lastLayoutByVenue + (venueId to layout.id))
    }

    fun saveTyreModel(vehicleId: String, value: String) = changeCatalog { catalog ->
        require(vehicleId == catalog.selectedVehicleId) { "Выбран другой автомобиль" }
        val models = if (value.isBlank()) catalog.tyreModelByVehicle - vehicleId
            else catalog.tyreModelByVehicle + (vehicleId to profileName(value))
        catalog.copy(tyreModelByVehicle = models)
    }

    fun selectVehicle(id: String) = changeCatalog { catalog ->
        require(catalog.vehicles.any { it.id == id })
        catalog.copy(selectedVehicleId = id)
    }

    fun selectVenue(id: String) = changeCatalog { catalog ->
        require(catalog.venues.any { it.id == id })
        val firstLayout = catalog.layouts.firstOrNull { it.venueId == id }
        val choices = if (catalog.lastLayoutByVenue[id] == null && firstLayout != null)
            catalog.lastLayoutByVenue + (id to firstLayout.id) else catalog.lastLayoutByVenue
        catalog.copy(selectedVenueId = id, lastLayoutByVenue = choices)
    }

    fun selectLayout(id: String) = changeCatalog { catalog ->
        val venueId = requireNotNull(catalog.selectedVenueId)
        require(catalog.layouts.any { it.id == id && it.venueId == venueId })
        catalog.copy(lastLayoutByVenue = catalog.lastLayoutByVenue + (venueId to id))
    }

    private fun changeCatalog(transform: (ProfileCatalog) -> ProfileCatalog) = action("Не удалось сохранить профиль") {
        check(!mutableState.value.recording && !mutableState.value.pendingSave) { "Сначала завершите сохранение записи" }
        val catalog = transform(mutableState.value.catalog)
        storage.record(CATALOG_FILE, CoreJson.encodeCatalog(catalog))
        mutableState.update { it.copy(catalog = catalog, notice = "Выбор сохранён для следующих записей.") }
    }

    fun start() = action("Не удалось начать запись") {
        check(!mutableState.value.recording && !mutableState.value.pendingSave) { "Сначала завершите сохранение предыдущей записи" }
        val metadata = requireNotNull(mutableState.value.catalog.selectedMetadata()) {
            "Выберите машину, место и конфигурацию"
        }
        val sessionId = platform.newId().also(::requireSafeId)
        val state = mutableState.value
        check(state.adapter.canStart) { "Завершите подключение или выберите запись только с телефона" }
        val pids = adapter.supported
        val os = RecorderPlatform.valueOf(platform.platformName)
        startedMonotonicMicros = platform.monotonicMicros()
        val newRecorder = if (state.device) {
            PhoneCapture(sessionId, platform.epochMillis(), startedMonotonicMicros, os, metadata, state.location, pids,
                platform.sensors?.environment() ?: 0, state.weather, state.adapter.mode)
        } else DemoRecorder(sessionId, platform.epochMillis(), os, metadata, state.scenario)
        newRecorder.advanceTo(0)
        // Publish data before the pointer. A failed index write never reports a started recording.
        writeSession(newRecorder.recordedSession())
        val next = index.copy(activeSessionId = sessionId)
        try {
            writeIndex(next)
        } catch (e: Exception) {
            // An unreferenced initial checkpoint must not consume the next attempt's budget.
            if (e !is CancellationException) runCatching {
                platform.deleteRecord(sessionFile(sessionId))
                storage.refresh()
            }.onFailure { e.addSuppressed(it) }
            throw e
        }
        index = next
        recorder = newRecorder
        mutableState.update { it.copy(notice = null, error = null, readings = emptyList(), location = false, weather = false) }
        if (newRecorder is PhoneCapture) {
            val handle = PhoneSink(newRecorder, platform::monotonicMicros,
                { message -> mutableState.update { it.copy(notice = message) } },
                { stop() }, if (state.weather) { lat, lon -> requestWeather(newRecorder, lat, lon) } else null)
            sink = handle
            val available = try { platform.sensors?.start(state.location, handle) == true }
                catch (_: Exception) { false }
            if (!available) {
                stopSensors()
                complete(newRecorder.recordedSession().markInterrupted())
                error("Не удалось запустить датчики телефона. Можно проверить запись в режиме имитации.")
            }
            if (pids.isNotEmpty()) adapter.start(newRecorder)
        } else startedMonotonicMicros = platform.monotonicMicros()
        publish(newRecorder.snapshot(), newRecorder.channels)
        runCapture(newRecorder)
    }

    private fun requestWeather(owner: PhoneCapture, lat: Double, lon: Double) {
        weatherJob = scope.launch {
            val result = try {
                withTimeoutOrNull(7_000) {
                    platform.fetchWeather(WeatherSnapshot.url(lat, lon))?.let {
                        WeatherSnapshot.parse(it, platform.epochMillis())
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                null
            }
            if (recorder !== owner) return@launch
            owner.weather(result, platform.monotonicMicros())
            if (result == null) mutableState.update {
                it.copy(notice = "Не удалось получить погоду. Запись с датчиков продолжается.")
            }
        }
    }

    private fun stopSensors() {
        weatherJob?.cancel()
        weatherJob = null
        adapter.stop()
        val handle = sink ?: return
        handle.active = false
        sink = null
        platform.sensors?.stop()
    }

    private fun runCapture(owner: MobileRecorder) {
        scope.launch {
            var lastCheckpointMillis = 0L
            while (true) {
                delay(100)
                var finished = false
                gate.withLock {
                    if (recorder !== owner) {
                        finished = true
                    } else {
                        try {
                            val elapsed = elapsedMillis()
                            val snapshot = owner.advanceTo(elapsed)
                            publish(snapshot, owner.channels)
                            if (!snapshot.isRecording) {
                                complete(owner.finish(elapsed))
                                finished = true
                            } else if (snapshot.elapsedMillis - lastCheckpointMillis >= 1_000L) {
                                writeSession(owner.recordedSession())
                                lastCheckpointMillis = snapshot.elapsedMillis
                            }
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            stopSensors()
                            recorder = null
                            if (pendingSession == null) pendingSession = owner.recordedSession().markInterrupted()
                            mutableState.update { it.copy(recording = false, pendingSave = true,
                                error = "Запись остановлена: не удалось сохранить данные. Повторите сохранение. ${detail(e)}") }
                            finished = true
                        }
                    }
                }
                if (finished) break
            }
        }
    }

    fun stop() = action("Не удалось завершить запись") {
        diagnostic?.let { finishDiagnostics(it, "USER_STOP"); return@action }
        val owner = recorder ?: return@action
        val elapsed = elapsedMillis()
        owner.advanceTo(elapsed)
        publish(owner.snapshot(), owner.channels)
        complete(owner.finish(elapsed))
    }

    fun retrySave() = action("Не удалось сохранить запись") {
        pendingSession?.let { complete(it); return@action }
        pendingDiagnostic?.let { saveDiagnostics(it) }
    }

    private suspend fun complete(session: RecordedSession) {
        stopSensors()
        recorder = null
        pendingSession = session
        mutableState.update { it.copy(recording = false, pendingSave = true) }
        writeSession(session)
        val next = index.copy(sessionIds = (listOf(session.manifest.sessionId) + index.sessionIds).distinct(),
            activeSessionId = null)
        writeIndex(next)
        index = next
        pendingSession = null
        mutableState.update {
            it.copy(pendingSave = false, elapsedMillis = session.diagnostics.durationMillis,
                history = listOf(historyItem(session)) + it.history.filterNot { h -> h.id == session.manifest.sessionId },
                notice = if (session.samples.isEmpty()) "Запись сохранена без измерений. Проверьте доступность датчиков."
                    else "Запись сохранена на телефоне. ZIP доступен на вкладке «Заезды».", error = null)
        }
        // Committing a run and saving the optional OBD copy are independent operations.
        if (mutableState.value.storage.collect) {
            val file = withContext(workerDispatcher) { DiagnosticFile.fromRun(session) }
            if (file != null) {
                try { saveDiagnostics(file) }
                catch (e: Exception) {
                    if (e is CancellationException) throw e
                    mutableState.update { it.copy(error = "Заезд сохранён. Статистика ожидает сохранения. " + detail(e)) }
                }
            }
        }
    }

    fun share(id: String) = action("Не удалось подготовить архив") {
        requireIdle()
        val session = readSession(id)
        val bytes = withContext(workerDispatcher) { ArchiveExporter.export(session) }
        val prefix = if (session.manifest.testFixture) "urn-test" else "urn-phone"
        val outcome = storage.export("$prefix-${session.manifest.sessionId}.zip", bytes)
        mutableState.update { it.copy(notice = outcome) }
    }

    private fun requireIdle() {
        check(recorder == null && diagnostic == null) { "Сначала остановите запись." }
    }

    fun configureStorage(limitGb: Int, collect: Boolean, overwrite: Boolean) = action("Лимит не применён") {
        requireIdle()
        storage.configure(StorageSettings(limitGb, collect, overwrite))
        mutableState.update { it.copy(notice = "Настройки хранения сохранены.") }
    }

    fun shareDiagnostics(page: Int = 0) = action("Не удалось передать статистику") {
        requireIdle()
        val message = storage.share(page)
        mutableState.update { it.copy(notice = message) }
    }

    fun cancelTransfer() = action("Не удалось завершить передачу") {
        requireIdle()
        storage.cancelTransfer()
        mutableState.update { it.copy(notice = "Данные остались на телефоне.") }
    }

    fun confirmTransfer() = action("Не удалось удалить переданные файлы") {
        requireIdle()
        storage.confirmTransfer()
        mutableState.update { it.copy(notice = "Подтверждённая партия удалена с телефона.") }
    }

    fun clearExports() = action("Не удалось очистить ZIP") {
        requireIdle()
        storage.clearExports()
        mutableState.update { it.copy(notice = "Копии ZIP удалены. Записи заездов сохранены.") }
    }

    fun deleteRun(id: String) = action("Не удалось удалить заезд") {
        requireIdle()
        requireSafeId(id)
        check(id in index.sessionIds && id != index.activeSessionId && id != pendingSession?.manifest?.sessionId)
        check(id != pendingDiagnostic?.sessionId) { "Сначала сохраните статистику этого заезда." }
        val zip = if (mutableState.value.history.single { it.id == id }.testFixture) "urn-test-$id.zip" else "urn-phone-$id.zip"
        val previous = index
        val next = previous.copy(sessionIds = previous.sessionIds - id)
        if (zip in platform.dataFiles().exports) platform.deleteExport(zip)
        writeIndex(next)
        try {
            platform.deleteRecord(sessionFile(id))
        } catch (e: Exception) {
            platform.writeText(INDEX_FILE, indexJson.encodeToString(previous))
            throw e
        }
        index = next
        mutableState.update { it.copy(history = it.history.filterNot { h -> h.id == id }, notice = "Заезд и его ZIP удалены.") }
        storage.refresh()
    }

    fun startDiagnostics() = action("Не удалось начать диагностику") {
        requireIdle()
        val state = mutableState.value
        check(!state.pendingSave) { "Сначала сохраните предыдущую запись." }
        check(state.storage.limitGb != null) { "Для диагностики задайте лимит от 2 до 20 ГБ." }
        val car = requireNotNull(state.catalog.vehicles.find { it.id == state.catalog.selectedVehicleId }) {
            "Выберите автомобиль."
        }
        check(state.device && state.rpmAvailable) { "Подключите vLinker MS и проверьте доступность оборотов." }
        val mode = requireNotNull(state.adapter.mode)
        startedMonotonicMicros = platform.monotonicMicros()
        val owner = DiagnosticCapture(platform.newId().also(::requireSafeId), car, platform.epochMillis(),
            startedMonotonicMicros, platform.platformName, mode)
        diagnostic = owner
        mutableState.update { it.copy(recording = true, diagnosticRecording = true, elapsedMillis = 0,
            readings = emptyList(), sampleCount = 0, notice = null, adapterConnected = null) }
        try {
            adapter.startDiagnostics(owner::add) { requestDiagnosticStop(owner, "ADAPTER_LOST") }
        } catch (e: Exception) {
            diagnostic = null
            adapter.stop()
            mutableState.update { it.copy(recording = false, diagnosticRecording = false) }
            throw e
        }
        scope.launch {
            while (diagnostic === owner) {
                delay(100)
                if (diagnostic !== owner) break
                val elapsed = elapsedMillis()
                if (elapsed >= 60_000 || owner.count >= 20_000) {
                    requestDiagnosticStop(owner, if (elapsed >= 60_000) "DURATION_LIMIT" else "SAMPLE_LIMIT")
                    break
                }
                val readings = owner.latest.map { (pid, reading) ->
                    val (number, unit) = displayNumber(pid.channel, reading.value)
                    val interval = if (pid == ObdPid.SPEED) 1_000L else pid.periodMs
                    val stale = elapsed - reading.timeUs / 1000 > maxOf(500L, 3 * interval)
                    ReadingUi(pid.channel.label, if (stale) "—" else number, if (stale) "" else unit, stale)
                }
                mutableState.update { it.copy(elapsedMillis = elapsed, sampleCount = owner.count, readings = readings) }
            }
        }
    }

    private fun requestDiagnosticStop(owner: DiagnosticCapture, reason: String) {
        scope.launch {
            gate.withLock {
                if (diagnostic !== owner) return@withLock
                mutableState.update { it.copy(busy = true) }
                try { finishDiagnostics(owner, reason) }
                catch (e: Exception) {
                    if (e is CancellationException) throw e
                    mutableState.update { it.copy(error = "Диагностика остановлена. " + detail(e)) }
                } finally { mutableState.update { it.copy(busy = false) } }
            }
        }
    }

    private suspend fun finishDiagnostics(owner: DiagnosticCapture, reason: String) {
        val file = owner.finish(elapsedMillis(), reason, adapter.diagnosticRpmMisses)
        diagnostic = null
        if (reason != "ADAPTER_LOST") adapter.stop()
        mutableState.update { it.copy(recording = false, diagnosticRecording = false, readings = emptyList(),
            elapsedMillis = file?.durationMillis ?: 0L, sampleCount = owner.count) }
        if (file == null) {
            mutableState.update { it.copy(error = "Нет ответов с оборотами. Файл статистики не создан.") }
        } else saveDiagnostics(file)
    }

    private suspend fun saveDiagnostics(file: DiagnosticFile) {
        pendingDiagnostic = file
        mutableState.update { it.copy(pendingSave = true, pendingRunId = file.sessionId.takeIf { file.kind == "RUN" }) }
        withContext(kotlinx.coroutines.NonCancellable) {
            storage.diagnostic(file.name, withContext(workerDispatcher) { file.encode() })
        }
        pendingDiagnostic = null
        val label = when {
            file.kind == "RUN" -> "Заезд и статистика сохранены."
            file.stopReason == "ADAPTER_LOST" -> "Связь прервана. Полученная часть диагностики сохранена."
            else -> "Диагностика сохранена."
        }
        mutableState.update { it.copy(pendingSave = false, pendingRunId = null, notice = "$label Передать статистику на ПК можно в «Диагностике».") }
    }

    fun dismissMessage() { mutableState.update { it.copy(error = null, notice = null) } }

    private fun action(errorPrefix: String, work: suspend () -> Unit) {
        if (mutableState.value.busy || mutableState.value.loading || !mutableState.value.storageReady) return
        mutableState.update { it.copy(busy = true, error = null) }
        scope.launch {
            gate.withLock {
                try { work() }
                catch (e: Exception) {
                    if (e is CancellationException) throw e
                    mutableState.update { it.copy(error = "$errorPrefix. ${detail(e)}") }
                } finally { mutableState.update { it.copy(busy = false) } }
            }
        }
    }

    private fun publish(snapshot: RecorderSnapshot, definitions: List<ChannelDefinition>) {
        val readings = definitions.mapNotNull { channel ->
            val sample = snapshot.latestSamples[channel.id] ?: return@mapNotNull null
            val display = displayNumber(channel, sample.value)
            ReadingUi(channel.label,
                when {
                    sample.quality != SampleQuality.VALID -> "—"
                    sample.booleanValue != null -> if (sample.booleanValue == true) "Да" else "Нет"
                    sample.value != null -> display.first
                    else -> "—"
                }, if (sample.booleanValue != null) "" else display.second,
                sample.quality != SampleQuality.VALID)
        }
        mutableState.update { it.copy(recording = snapshot.isRecording, elapsedMillis = snapshot.elapsedMillis,
            adapterConnected = snapshot.adapterConnected, sampleCount = snapshot.sampleCount, readings = readings) }
    }

    private fun historyItem(session: RecordedSession): HistoryItem {
        val metadata = session.manifest.metadata
        val diagnostics = session.diagnostics
        val kind = session.manifest.sources.firstOrNull { it.id == ADAPTER && !it.testFixture }?.kind
        val adapterMode = AdapterMode.entries.firstOrNull { it.sourceKind == kind }
        val obdRates = session.channels.filter { !session.manifest.testFixture && it.sourceId == ADAPTER }.map {
            val count = diagnostics.countsByChannel[it.id] ?: 0
            val rate = if (diagnostics.durationMillis > 0) fixed(count * 1000.0 / diagnostics.durationMillis, 2) else "—"
            "${it.label} · $count отсч. · $rate Гц"
        }
        val title = if (metadata.venue.name == metadata.layout.name) metadata.venue.name
            else "${metadata.venue.name} · ${metadata.layout.name}"
        return HistoryItem(session.manifest.sessionId, title, metadata.vehicle.name, session.manifest.testFixture,
            platform.formatTimestamp(session.manifest.startedAtEpochMillis), session.diagnostics.durationMillis,
            session.manifest.scenario, session.manifest.status == SessionStatus.INTERRUPTED, session.samples.size,
            metadata.tyreModel, obdRates, adapterMode)
    }

    private suspend fun readSession(id: String): RecordedSession {
        requireSafeId(id)
        val text = requireNotNull(platform.readText(sessionFile(id))) { "Файл записи $id не найден" }
        return CoreJson.decodeSession(text).also { require(it.manifest.sessionId == id) { "Идентификатор записи не совпадает" } }
    }
    private suspend fun writeSession(session: RecordedSession) {
        val id = session.manifest.sessionId.also(::requireSafeId)
        val encoded = withContext(workerDispatcher) { CoreJson.encodeSession(session) }
        // Leave room for the index and the interruption event of a durable checkpoint.
        val reserve = if (session.manifest.status == SessionStatus.IN_PROGRESS) 2048L else 0L
        storage.record(sessionFile(id), encoded, reserve)
    }
    private suspend fun writeIndex(value: SessionIndex) = storage.record(INDEX_FILE, indexJson.encodeToString(value))
    private fun elapsedMillis() = (platform.monotonicMicros() - startedMonotonicMicros).coerceAtLeast(0L).let { (it + 999L) / 1_000L }
    fun close() { stopSensors(); scope.cancel() }

    private companion object {
        const val CATALOG_FILE = "profiles-v1.json"
        const val INDEX_FILE = "sessions-v1.json"
        fun sessionFile(id: String) = "session-$id.json"
        fun requireSafeId(id: String) { require(id.matches(Regex("[A-Za-z0-9_-]{1,100}"))) { "Недопустимый идентификатор" } }
        fun detail(error: Exception) = error.message?.take(240) ?: "Неизвестная ошибка"
        fun profileName(value: String): String = value.trim().also {
            require(it.length in 1..128 && it.none { char -> char.isISOControl() }) {
                "Введите название от 1 до 128 символов без переносов строк."
            }
        }
        // Presentation only; the recorder and archive retain the declared canonical units.
        fun displayNumber(channel: ChannelDefinition, raw: Double?): Pair<String, String> {
            if (raw == null) return "—" to ""
            val (value, unit) = when (channel.unit) {
                "m/s" -> raw * 3.6 to "км/ч"
                "m/s2" -> raw / 9.80665 to "g"
                "rad" -> raw * 180.0 / kotlin.math.PI to "°"
                "rad/s" -> if (channel.semanticId.startsWith("wheel."))
                    raw * 60.0 / (2.0 * kotlin.math.PI) to "об/мин"
                    else raw * 180.0 / kotlin.math.PI to "°/с"
                "rpm" -> raw to "об/мин"
                "hPa" -> raw to "гПа"
                "bar" -> raw to "бар"
                "deg" -> raw to "°"
                else -> raw to channel.unit
            }
            val decimals = if (channel.semanticId in listOf("position.latitude", "position.longitude")) 6 else 2
            return fixed(value, decimals) to unit
        }
        fun fixed(value: Double, decimals: Int): String {
            val scale = if (decimals == 6) 1_000_000L else 100L
            val scaled = kotlin.math.round(value * scale).toLong()
            val unsigned = kotlin.math.abs(scaled)
            val whole = unsigned / scale
            val tail = (unsigned % scale).toString().padStart(decimals, '0').trimEnd('0')
            val prefix = if (scaled < 0) "−" else ""
            return prefix + whole + if (tail.isEmpty()) "" else ".$tail"
        }
    }
}
