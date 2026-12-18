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
            controller.selectScenario(DemoScenario.PARTIAL_ADAPTER)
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
        controller.addVehicle("Audi A5"); runCurrent()
        controller.addVenue("Игора Драйв"); runCurrent()
        controller.addLayout("Основная трасса"); runCurrent()
        assertNotNull(controller.state.value.catalog.selectedMetadata())
    }

    private class MemoryPlatform : AppPlatform {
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
