package io.github.falconts50.urn.mobile.ui

import io.github.falconts50.urn.mobile.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class AppControllerTest {
    @Test
    fun profilesAndPerVenueSelectionsSurviveRestart() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val platform = MemoryPlatform()
        var controller = AppController(platform, StandardTestDispatcher(testScheduler))
        try {
            runCurrent()
            seed(controller)
            val carId = controller.state.value.catalog.selectedVehicleId!!
            controller.saveTyreModel(carId, "  Pilot Sport 5  "); runCurrent()
            val first = controller.state.value.catalog.selectedMetadata()!!
            assertEquals("Pilot Sport 5", first.tyreModel)
            controller.addVehicle("Other car"); runCurrent()
            assertNull(controller.state.value.catalog.selectedMetadata()!!.tyreModel)
            controller.selectVehicle(carId); runCurrent()
            controller.addVenue("Второй автодром"); runCurrent()
            controller.addLayout("Короткая"); runCurrent()
            controller.selectVenue(first.venue.id); runCurrent()
            assertEquals(first.layout.id, controller.state.value.catalog.selectedMetadata()!!.layout.id)
            controller.close()
            controller = AppController(platform, StandardTestDispatcher(testScheduler))
            runCurrent()
            assertEquals(first, controller.state.value.catalog.selectedMetadata())
            assertEquals(2, controller.state.value.catalog.venues.size)
            assertEquals(2, controller.state.value.catalog.layouts.size)
        } finally { controller.close(); Dispatchers.resetMain() }
    }

    @Test
    fun missingMetadataCannotStartOrPublishSessionPointer() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val platform = MemoryPlatform()
        val controller = AppController(platform, StandardTestDispatcher(testScheduler))
        try {
            runCurrent()
            controller.start(); runCurrent()
            assertFalse(controller.state.value.recording)
            assertNotNull(controller.state.value.error)
            assertNull(platform.files["sessions-v1.json"])
            assertTrue(platform.files.isEmpty())
        } finally { controller.close(); Dispatchers.resetMain() }
    }

    @Test
    fun failedInitialCheckpointOrIndexNeverReportsStarted() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            for (failIndex in listOf(false, true)) {
                val platform = MemoryPlatform()
                val controller = AppController(platform, StandardTestDispatcher(testScheduler))
                try {
                    runCurrent(); seed(controller)
                    platform.failWrites = { name -> if (failIndex) name == "sessions-v1.json" else name.startsWith("session-") }
                    controller.start(); runCurrent()
                    assertFalse(controller.state.value.recording)
                    assertNotNull(controller.state.value.error)
                    assertNull(platform.files["sessions-v1.json"])
                    if (!failIndex) assertTrue(platform.files.keys.none { it.startsWith("session-") })
                } finally { controller.close() }
            }
        } finally { Dispatchers.resetMain() }
    }

    @Test
    fun failedProfileWriteDoesNotReplacePersistedOrVisibleCatalog() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val platform = MemoryPlatform()
        val controller = AppController(platform, StandardTestDispatcher(testScheduler))
        try {
            runCurrent(); seed(controller)
            val before = controller.state.value.catalog
            val fileBefore = platform.files["profiles-v1.json"]
            platform.failWrites = { it == "profiles-v1.json" }
            controller.addVehicle("Не сохранённая машина"); runCurrent()
            assertEquals(before, controller.state.value.catalog)
            assertEquals(fileBefore, platform.files["profiles-v1.json"])
            assertNotNull(controller.state.value.error)
        } finally { controller.close(); Dispatchers.resetMain() }
    }

    @Test
    fun interruptedCaptureRecoversLastDurableCheckpoint() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val platform = MemoryPlatform()
        var controller = AppController(platform, StandardTestDispatcher(testScheduler))
        try {
            runCurrent(); seed(controller)
            val vehicle = controller.state.value.catalog.selectedVehicleId!!
            controller.saveTyreModel(vehicle, "Blizzak Ice"); runCurrent()
            controller.start(); runCurrent()
            assertTrue(controller.state.value.recording)
            platform.micros = 5_000_000L
            advanceTimeBy(100L); runCurrent()
            val checkpoint = platform.files.entries.single { it.key.startsWith("session-") }.value
            val checkpointSession = CoreJson.decodeSession(checkpoint)
            assertEquals(SessionStatus.IN_PROGRESS, checkpointSession.manifest.status)
            assertEquals(5_000L, checkpointSession.diagnostics.durationMillis)
            controller.close()
            controller = AppController(platform, StandardTestDispatcher(testScheduler))
            runCurrent()
            val recovered = controller.state.value.history.single()
            assertEquals(checkpointSession.manifest.sessionId, recovered.id)
            assertEquals(5_000L, recovered.durationMillis)
            assertTrue(recovered.interrupted)
            assertEquals("Blizzak Ice", recovered.tyreModel)
            controller.saveTyreModel(vehicle, ""); runCurrent()
            assertNull(controller.state.value.catalog.selectedMetadata()!!.tyreModel)
            assertEquals("Blizzak Ice", controller.state.value.history.single().tyreModel)
            assertFalse(controller.state.value.recording)
            assertTrue(controller.state.value.storageReady)
            val persisted = CoreJson.decodeSession(platform.files["session-${recovered.id}.json"]!!)
            assertEquals(SessionStatus.INTERRUPTED, persisted.manifest.status)
            controller.share(recovered.id); runCurrent()
            assertTrue(platform.lastArchive!!.size > 100)
            assertContentEquals(byteArrayOf(0x50, 0x4b, 0x03, 0x04), platform.lastArchive!!.take(4).toByteArray())
        } finally { controller.close(); Dispatchers.resetMain() }
    }

    @Test
    fun finalIndexFailureCanRetryWithoutDuplicateOrNewIdentity() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val platform = MemoryPlatform()
        val controller = AppController(platform, StandardTestDispatcher(testScheduler))
        try {
            runCurrent(); seed(controller)
            controller.start(); runCurrent()
            val checkpoint = platform.files.entries.single { it.key.startsWith("session-") }
            val id = CoreJson.decodeSession(checkpoint.value).manifest.sessionId
            platform.micros = 2_000_000L
            platform.failWrites = { it == "sessions-v1.json" }
            controller.stop(); runCurrent()
            assertFalse(controller.state.value.recording)
            assertTrue(controller.state.value.pendingSave)
            assertTrue(controller.state.value.history.isEmpty())
            assertNotNull(controller.state.value.error)
            // Data was committed before the failed index update.
            assertEquals(SessionStatus.COMPLETED,
                CoreJson.decodeSession(platform.files["session-$id.json"]!!).manifest.status)
            platform.failWrites = { false }
            controller.retrySave(); runCurrent()
            assertFalse(controller.state.value.pendingSave)
            assertEquals(id, controller.state.value.history.single().id)
            val entries = Json.parseToJsonElement(platform.files["sessions-v1.json"]!!)
                .jsonObject.getValue("sessionIds").jsonArray
            assertEquals(listOf(id), entries.map { it.jsonPrimitive.content })
            controller.retrySave(); runCurrent()
            assertEquals(1, controller.state.value.history.size)
        } finally { controller.close(); Dispatchers.resetMain() }
    }

    @Test
    fun adapterDisconnectKeepsPhoneCaptureAndDoesNotShowOldValuesAsCurrent() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val platform = MemoryPlatform()
        val controller = AppController(platform, StandardTestDispatcher(testScheduler))
        try {
            runCurrent(); seed(controller)
            controller.selectInput(DemoScenario.PARTIAL_ADAPTER)
            controller.start(); runCurrent()
            platform.micros = 21_000_000L
            advanceTimeBy(100L); runCurrent()
            val state = controller.state.value
            assertTrue(state.recording)
            assertEquals(false, state.adapterConnected)
            assertTrue(state.readings.any { it.stale })
            assertTrue(state.readings.any { !it.stale })
            assertTrue(state.readings.filter { it.stale }.all { it.value == "—" })
            platform.micros = 31_000_000L
            advanceTimeBy(100L); runCurrent()
            assertEquals(true, controller.state.value.adapterConnected)
            assertTrue(controller.state.value.readings.none { it.stale })
        } finally { controller.close(); Dispatchers.resetMain() }
    }

    @Test
    fun checkpointWriteFailureStopsAsInterruptedAndCanRetrySameSession() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val platform = MemoryPlatform()
        val controller = AppController(platform, StandardTestDispatcher(testScheduler))
        try {
            runCurrent(); seed(controller)
            controller.start(); runCurrent()
            val initial = platform.files.entries.single { it.key.startsWith("session-") }
            val id = CoreJson.decodeSession(initial.value).manifest.sessionId
            platform.failWrites = { it.startsWith("session-") }
            platform.micros = 5_000_000L
            advanceTimeBy(100L); runCurrent()
            assertFalse(controller.state.value.recording)
            assertTrue(controller.state.value.pendingSave)
            assertNotNull(controller.state.value.error)
            assertTrue(controller.state.value.history.isEmpty())
            platform.failWrites = { false }
            controller.retrySave(); runCurrent()
            val item = controller.state.value.history.single()
            assertEquals(id, item.id)
            assertTrue(item.interrupted)
            val session = CoreJson.decodeSession(platform.files["session-$id.json"]!!)
            assertEquals(SessionStatus.INTERRUPTED, session.manifest.status)
            assertEquals("INTERRUPTED", session.diagnostics.stopReason)
        } finally { controller.close(); Dispatchers.resetMain() }
    }

    @Test
    fun humanDisplayUnitsDoNotRewriteCanonicalMeasurements() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val platform = MemoryPlatform()
        val controller = AppController(platform, StandardTestDispatcher(testScheduler))
        try {
            runCurrent(); seed(controller)
            controller.start(); runCurrent()
            val speedDisplay = controller.state.value.readings.single { it.label == "Скорость по геопозиции" }
            assertEquals("км/ч", speedDisplay.unit)
            assertEquals("64.8", speedDisplay.value)
            val session = CoreJson.decodeSession(platform.files.entries.single { it.key.startsWith("session-") }.value)
            val speedDefinition = session.channels.single { it.semanticId == "position.speed" }
            assertEquals("m/s", speedDefinition.unit)
            assertEquals(18.0, session.samples.single { it.channelId == speedDefinition.id }.value)
        } finally { controller.close(); Dispatchers.resetMain() }
    }

    @Test
    fun unreadableSavedDataIsNotSilentlyReset() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val platform = MemoryPlatform()
        platform.files["profiles-v1.json"] = "{invalid JSON"
        val controller = AppController(platform, StandardTestDispatcher(testScheduler))
        try {
            runCurrent()
            assertFalse(controller.state.value.loading)
            assertFalse(controller.state.value.storageReady)
            assertNotNull(controller.state.value.error)
            controller.addVehicle("Новая машина"); runCurrent()
            assertEquals("{invalid JSON", platform.files["profiles-v1.json"])
            assertEquals(0, platform.successfulWrites)
        } finally { controller.close(); Dispatchers.resetMain() }
    }

    private fun TestScope.seed(controller: AppController) {
        controller.addVehicle("Трековая машина"); runCurrent()
        controller.addVenue("Игора Драйв"); runCurrent()
        controller.addLayout("Основная трасса"); runCurrent()
        assertNotNull(controller.state.value.catalog.selectedMetadata())
    }

    @Test
    fun phoneOwnsRealSessionAndRetainsItAcrossRestartWithoutAnAdapter() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val device = FakeSensors()
        val platform = MemoryPlatform(device)
        val worker = StandardTestDispatcher(testScheduler)
        var app = AppController(platform, worker)
        try {
            runCurrent(); seed(app)
            assertTrue(app.state.value.device)
            val vehicle = assertNotNull(app.state.value.catalog.selectedVehicleId)
            app.saveTyreModel(vehicle, "Track 01"); runCurrent()
            app.close()
            app = AppController(platform, worker); runCurrent()
            app.start(); runCurrent()
            assertFalse(device.location)
            val sink = assertNotNull(device.sink)
            platform.micros = 102_501
            sink.acceleration(100_000, 1.0, 0.0, 9.81)
            sink.rotation(101_000, 0.0, 0.2, 0.4)
            sink.position(90_000, 1.0, 2.0, 4.0, -1.0)
            platform.micros = 1_100_000
            advanceTimeBy(110); runCurrent()
            assertEquals(6, app.state.value.sampleCount)
            sink.background(); runCurrent()
            assertNull(device.sink)
            val item = app.state.value.history.single()
            assertFalse(item.testFixture)
            assertFalse(item.interrupted)
            assertEquals("Track 01", item.tyreModel)
            val session = CoreJson.decodeSession(platform.files.getValue("session-${item.id}.json"))
            assertNull(session.manifest.scenario)
            assertFalse(session.manifest.testFixture)
            assertTrue(session.manifest.sources.none { it.testFixture })
            assertEquals(102_501L, session.samples.first().receivedTimeUs)
            assertEquals(100_000L, session.samples.first().timeUs)
            val entries = ArchiveExporter.entries(session)
            assertFalse(entries.containsKey("vehicle.csv"))
            val manifest = CoreJson.format.decodeFromString<SessionManifest>(entries.getValue("manifest.json").decodeToString())
            assertEquals("Track 01", manifest.metadata.tyreModel)
            app.saveTyreModel(vehicle, "Track 02"); runCurrent()
            assertFalse(session.channels.any { it.stream == StreamKind.LOCATION })
            assertTrue(entries.getValue("README.txt").decodeToString().startsWith("Device capture:"))
            app.close()
            app = AppController(platform, worker); runCurrent()
            assertEquals(item, app.state.value.history.single())
            app.share(item.id); runCurrent()
            assertNotNull(platform.lastArchive)
            app.selectInput(DemoScenario.EXTENDED_ADAPTER)
            app.start(); runCurrent()
            assertNull(device.sink)
            sink.acceleration(1_100_000, 10.0, 10.0, 10.0)
            app.stop(); runCurrent()
            assertTrue(app.state.value.history.first().testFixture)
            assertEquals(2, app.state.value.history.size)
        } finally { app.close(); Dispatchers.resetMain() }
    }

    @Test
    fun optionalLocationDoesNotStopMotionOrPersistConsent() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val sensors = FakeSensors()
        val platform = MemoryPlatform(sensors)
        val app = AppController(platform, StandardTestDispatcher(testScheduler))
        try {
            runCurrent(); seed(app)
            app.includeLocation(true)
            platform.micros = 9_000_000L
            app.start(); runCurrent()
            assertTrue(sensors.location)
            val sink = assertNotNull(sensors.sink)
            platform.micros += 100_000L
            sink.locationUnavailable()
            sink.acceleration(9_099_000, 1.0, 2.0, 3.0)
            sink.position(1L, 10.0, 11.0, 5.0, 1.0)
            sink.position(9_050_000, 10.0, 11.0, 5.0, 1.0) // delayed fix predating the outage
            platform.micros += 100_000L
            sink.position(9_199_000, 10.0, 11.0, 5.0, -1.0)
            sink.position(9_199_000, 10.0, 11.0, 5.0, 1.0)
            app.stop(); runCurrent()
            val id = app.state.value.history.single().id
            val session = CoreJson.decodeSession(platform.files.getValue("session-$id.json"))
            assertEquals(6, session.samples.size)
            val fix = session.samples.first { it.channelId == "position.latitude" }
            assertEquals(199_000L, fix.timeUs)
            assertEquals(200_000L, fix.receivedTimeUs)
            assertEquals(fix.timeUs, session.events.single {
                it.sourceId == "location" && it.state == AcquisitionState.RECEIVING
            }.timeUs)
            assertTrue(session.samples.none { it.channelId == "position.speed" })
            assertTrue(session.events.any { it.state == AcquisitionState.DISCONNECTED })
            app.start(); runCurrent()
            assertFalse(sensors.location)
        } finally { app.close(); Dispatchers.resetMain() }
    }

    @Test
    fun iosLocationHasSeparateEpochClockAndMotionKeepsItsOwnTime() {
        val epoch = 1_797_508_800_000L
        val venue = VenueProfile("venue", "Venue")
        val metadata = SessionMetadata(VehicleProfile("car", "Car"), venue, LayoutProfile("layout", venue.id, "Layout"))
        val capture = PhoneCapture("id", epoch, 55_000_000, RecorderPlatform.IOS, metadata, true)
        capture.location(epoch * 1000 - 200, 55_010_000, 5.0, 10.0, 4.0, 2.0)
        capture.vector("gyroscope", 55_012_345, 55_020_000, 0.1, 0.2, 0.3)
        capture.location(epoch * 1000 + 30_000, 55_035_000, 5.0, 10.0, 4.0, 2.0)
        val result = capture.finish(50)
        result.validate()
        assertEquals(7, result.samples.size)
        assertEquals("system-uptime", result.samples.first().clockId)
        assertEquals(12_345L, result.samples.first().timeUs)
        assertEquals("unix-epoch", result.samples.last().clockId)
        assertEquals(epoch * 1000 + 30_000, result.samples.last().sourceTimeUs)
        assertEquals(30_000L, result.samples.last().timeUs)
        assertEquals(35_000L, result.samples.last().receivedTimeUs)
    }

    private class FakeSensors : PhoneSensors {
        var sink: PhoneSink? = null
        var location = false
        override fun start(location: Boolean, sink: PhoneSink): Boolean {
            this.location = location
            this.sink = sink
            return true
        }
        override fun stop() { sink = null }
    }

    private class MemoryPlatform(override val sensors: PhoneSensors? = null) : AppPlatform {
        override val platformName = "ANDROID"
        val files = mutableMapOf<String, String>()
        var failWrites: (String) -> Boolean = { false }
        var micros = 0L
        var successfulWrites = 0
        var lastArchive: ByteArray? = null
        private var nextId = 0
        override fun newId() = "test-${++nextId}"
        override fun epochMillis() = 1_797_508_800_000L + micros / 1_000L
        override fun monotonicMicros() = micros
        override fun formatTimestamp(epochMillis: Long) = "test $epochMillis"
        override suspend fun readText(name: String) = files[name]
        override suspend fun writeText(name: String, contents: String) {
            check(!failWrites(name)) { "Test storage failure" }
            files[name] = contents
            successfulWrites++
        }
        override suspend fun shareArchive(fileName: String, bytes: ByteArray): String {
            lastArchive = bytes
            return "Меню обмена открыто"
        }
    }
}
