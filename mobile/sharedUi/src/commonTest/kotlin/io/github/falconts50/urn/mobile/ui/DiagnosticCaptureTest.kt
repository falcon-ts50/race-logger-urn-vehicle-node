package io.github.falconts50.urn.mobile.ui

import io.github.falconts50.urn.mobile.core.DemoScenario
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticCaptureTest {
    private class MemoryPlatform : AppPlatform, PhoneSensors {
        override val platformName = "ANDROID"
        override val sensors: PhoneSensors get() = this
        override val ble = TestTransport()
        val records = mutableMapOf<String, String>()
        val diagnostics = mutableMapOf<String, String>()
        var micros = 8_000_000L
        var phone: PhoneSink? = null
        var gpsRequested = false
        var failDiagnostic = false
        override suspend fun deleteRecord(name: String) { requireNotNull(records.remove(name)) }
        private var serial = 0

        override fun newId() = "capture-${++serial}"
        override fun epochMillis() = 1_798_000_000_000L + micros / 1_000
        override fun monotonicMicros() = micros
        override fun formatTimestamp(epochMillis: Long) = epochMillis.toString()
        override fun start(location: Boolean, sink: PhoneSink): Boolean {
            phone = sink
            gpsRequested = location
            return true
        }
        override fun stop() { phone = null }
        override suspend fun readText(name: String) = records[name]
        override suspend fun writeText(name: String, contents: String) { records[name] = contents }
        override suspend fun dataFiles() = DataFiles(
            records = records.mapValues { it.value.encodeToByteArray().size.toLong() },
            diagnostics = diagnostics.mapValues { it.value.encodeToByteArray().size.toLong() },
        )
        override suspend fun writeDiagnostic(name: String, contents: String) {
            assertTrue(diagnosticFileName.matches(name))
            check(!failDiagnostic) { "No space" }
            diagnostics[name] = contents
        }
        override suspend fun shareArchive(fileName: String, bytes: ByteArray): String = fail("Unexpected export")
        override suspend fun shareDiagnostics(names: List<String>): String = fail("Sharing requires user action")

        fun diagnostic(kind: String): JsonObject {
            val text = diagnostics.values.single()
            for (privateField in listOf("private-radio", "Private venue", "Private layout", "latitude", "longitude", "position.")) {
                assertFalse(text.contains(privateField), privateField)
            }
            val value = Json.parseToJsonElement(text).jsonObject
            assertEquals("urn-vehicle-diagnostics", value.getValue("format").jsonPrimitive.content)
            assertEquals(1, value.getValue("schemaVersion").jsonPrimitive.int)
            assertFalse(value.getValue("testFixture").jsonPrimitive.boolean)
            assertEquals("ANDROID", value.getValue("platform").jsonPrimitive.content)
            assertEquals("BLE", value.getValue("mode").jsonPrimitive.content)
            assertEquals(kind, value.getValue("kind").jsonPrimitive.content)
            assertTrue(value.getValue("sessionId").jsonPrimitive.content.isNotBlank())
            assertEquals("Машина", value.getValue("vehicleName").jsonPrimitive.content)
            assertTrue(value.getValue("stopReason").jsonPrimitive.content.isNotBlank())
            return value
        }
    }

    private fun TestScope.withController(block: TestScope.(AppController, MemoryPlatform) -> Unit) {
        val worker = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(worker)
        val platform = MemoryPlatform()
        val app = AppController(platform, worker)
        try {
            runCurrent()
            assertTrue(app.state.value.device)
            app.addVehicle("Машина")
            runCurrent()
            block(app, platform)
        } finally {
            app.close()
            Dispatchers.resetMain()
        }
    }

    private fun TestScope.connect(app: AppController, platform: MemoryPlatform, rpm: String = "410C0000") {
        val radio = platform.ble
        radio.commands.clear()
        app.scanAdapter(AdapterMode.BLE)
        assertTrue(radio.sink.found("private-radio", "vLinker MS"))
        app.connectAdapter("private-radio")
        probe(radio, rpm = rpm)
        assertEquals(AdapterPhase.READY, app.state.value.adapter.phase)
    }

    private fun TestScope.answer(platform: MemoryPlatform, command: String, value: String) {
        assertEquals(command, platform.ble.commands.last())
        platform.micros += 10_000
        platform.ble.sink.received("$value\r>")
        runCurrent()
    }

    @Test
    fun firstUseRequiresExplicitValidLimitEvenWithReadyAdapter() = runTest {
        withController { app, platform ->
            connect(app, platform)
            val commands = platform.ble.commands.toList()
            assertTrue(app.state.value.rpmAvailable)
            assertNull(app.state.value.storage.limitGb)
            app.startDiagnostics(); runCurrent()
            assertFalse(app.state.value.recording)
            assertContains(assertNotNull(app.state.value.error), "лимит")
            for (bad in listOf(1, 21)) {
                app.configureStorage(bad, true, true); runCurrent()
                assertNull(app.state.value.storage.limitGb)
                assertFalse(app.state.value.storage.collect)
                assertFalse(app.state.value.storage.overwrite)
            }
            assertEquals(commands, platform.ble.commands)
            assertTrue(platform.diagnostics.isEmpty())
            app.configureStorage(20, false, false); runCurrent()
            assertEquals(20, app.state.value.storage.limitGb)
            assertFalse(app.state.value.recording)
            app.startDiagnostics(); runCurrent()
            assertTrue(app.state.value.diagnosticRecording)
            app.stop(); runCurrent()
        }
    }

    @Test
    fun manualCaptureNeedsOnlyVehicleAndRealRpmWithoutLocationOrRun() = runTest {
        withController { app, platform ->
            app.configureStorage(2, false, false); runCurrent()
            assertNull(app.state.value.catalog.selectedMetadata())
            connect(app, platform)
            assertTrue(app.state.value.rpmAvailable)
            val startedAt = platform.epochMillis()
            app.startDiagnostics()
            runCurrent()
            assertTrue(app.state.value.recording)
            assertTrue(app.state.value.diagnosticRecording)
            assertFalse(platform.gpsRequested)
            answer(platform, "010C", "410C0000")
            advanceTimeBy(6)
            answer(platform, "010C", "410C0320")
            advanceTimeBy(6)
            answer(platform, "010C", "410C0FA0")
            app.stop()
            runCurrent()
            assertFalse(app.state.value.recording)
            assertFalse(app.state.value.diagnosticRecording)
            assertEquals(1, app.state.value.storage.diagnostics)
            assertTrue(app.state.value.history.isEmpty())
            assertTrue(platform.records.keys.none { runRecordFileName.matches(it) })
            val json = platform.diagnostic("DIAGNOSTIC")
            assertEquals(app.state.value.catalog.selectedVehicleId, json.getValue("vehicleId").jsonPrimitive.content)
            assertEquals(startedAt, json.getValue("startedAtEpochMillis").jsonPrimitive.long)
            assertEquals(30L, json.getValue("durationMillis").jsonPrimitive.long)
            val samples = json.getValue("samples").jsonArray.map { it.jsonObject }
            assertTrue(samples.all { it.getValue("channel").jsonPrimitive.content == "engine.rpm" })
            assertEquals(listOf(10_000L, 20_000L, 30_000L), samples.map { it.getValue("timeUs").jsonPrimitive.long })
            assertEquals(listOf(0.0, 200.0, 1000.0), samples.map { it.getValue("value").jsonPrimitive.double })
        }
    }

    @Test
    fun missingRpmOrLossBeforeFirstSampleCannotProduceFakeStatistics() = runTest {
        withController { app, platform ->
            app.configureStorage(5, false, false); runCurrent()
            connect(app, platform, rpm = "NO DATA")
            assertFalse(app.state.value.rpmAvailable)
            app.startDiagnostics()
            runCurrent()
            assertFalse(app.state.value.recording)
            connect(app, platform)
            app.startDiagnostics()
            runCurrent()
            assertTrue(app.state.value.diagnosticRecording)
            platform.ble.sink.failed("radio off")
            runCurrent()
            assertFalse(app.state.value.recording)
            assertTrue(platform.diagnostics.isEmpty())
        }
    }

    @Test
    fun adapterLossFinalizesOnlyTheReceivedTailOnce() = runTest {
        withController { app, platform ->
            app.configureStorage(5, false, false); runCurrent()
            connect(app, platform)
            app.startDiagnostics()
            runCurrent()
            answer(platform, "010C", "410C0320")
            advanceTimeBy(6)
            answer(platform, "010C", "NO DATA")
            val sink = platform.ble.sink
            sink.failed("radio off")
            sink.received("410C0000>")
            sink.failed("late")
            runCurrent()
            assertFalse(app.state.value.recording)
            assertFalse(app.state.value.diagnosticRecording)
            val json = platform.diagnostic("DIAGNOSTIC")
            assertEquals("ADAPTER_LOST", json.getValue("stopReason").jsonPrimitive.content)
            assertEquals(200.0, json.getValue("samples").jsonArray.single().jsonObject.getValue("value").jsonPrimitive.double)
            assertEquals(1, app.state.value.storage.diagnostics)
        }
    }

    @Test
    fun runWithPendingStatisticsCannotBeRemovedUntilRetrySucceeds() = runTest {
        withController { app, platform ->
            app.addVenue("Track"); runCurrent()
            app.addLayout("Layout"); runCurrent()
            app.configureStorage(2, true, false); runCurrent()
            app.start(); runCurrent()
            app.stop(); runCurrent()
            val old = app.state.value.history.single().id
            connect(app, platform)
            app.start(); runCurrent()
            answer(platform, "010C", "410C0FA0")
            platform.failDiagnostic = true
            app.stop(); runCurrent()
            val id = app.state.value.history.first().id
            assertEquals(id, app.state.value.pendingRunId)
            app.deleteRun(id); runCurrent()
            assertTrue("session-$id.json" in platform.records)
            assertNotNull(app.state.value.error)
            app.deleteRun(old); runCurrent()
            assertEquals(id, app.state.value.history.single().id)
            platform.failDiagnostic = false
            app.retrySave(); runCurrent()
            assertFalse(app.state.value.pendingSave)
            assertNull(app.state.value.pendingRunId)
            app.deleteRun(id); runCurrent()
            assertTrue(app.state.value.history.isEmpty())
            assertEquals(id, platform.diagnostic("RUN").getValue("sessionId").jsonPrimitive.content)
        }
    }

    @Test
    fun automaticCollectionRequiresOptInAndIsolatesRealVehicleSamples() = runTest {
        withController { app, platform ->
            app.addVenue("Private venue"); runCurrent()
            app.addLayout("Private layout"); runCurrent()
            connect(app, platform)
            app.start(); runCurrent()
            answer(platform, "010C", "410C0FA0")
            app.stop(); runCurrent()
            assertTrue(platform.diagnostics.isEmpty())

            app.configureStorage(20, true, false); runCurrent()
            app.start(); runCurrent()
            platform.micros += 10_000
            assertNotNull(platform.phone).acceleration(platform.micros, 1.0, 2.0, 3.0)
            app.stop(); runCurrent()
            assertTrue(platform.diagnostics.isEmpty())

            app.selectInput(DemoScenario.EXTENDED_ADAPTER)
            app.start(); runCurrent()
            platform.micros += 1_000_000
            app.stop(); runCurrent()
            assertTrue(app.state.value.history.first().testFixture)
            assertTrue(platform.diagnostics.isEmpty())

            app.selectInput(null)
            connect(app, platform)
            app.includeLocation(true)
            app.start(); runCurrent()
            assertTrue(platform.gpsRequested)
            answer(platform, "010C", "410C1F40")
            answer(platform, "010D", "410D48")
            val phone = assertNotNull(platform.phone)
            phone.position(platform.micros, 12.345, 67.890, 2.0, 3.0)
            phone.acceleration(platform.micros, 1.0, 2.0, 3.0)
            app.stop(); runCurrent()
            assertEquals(1, app.state.value.storage.diagnostics)
            val json = platform.diagnostic("RUN")
            val samples = json.getValue("samples").jsonArray.map { it.jsonObject }
            assertEquals(2, samples.size)
            assertEquals(mapOf("engine.rpm" to 2000.0, "vehicle.speed" to 20.0),
                samples.associate { it.getValue("channel").jsonPrimitive.content to it.getValue("value").jsonPrimitive.double })
            assertEquals(4, app.state.value.history.size)
        }
    }
}
