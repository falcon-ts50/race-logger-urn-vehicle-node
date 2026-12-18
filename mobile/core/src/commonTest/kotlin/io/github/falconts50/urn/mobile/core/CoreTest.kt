package io.github.falconts50.urn.mobile.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun testMetadata(): SessionMetadata = SessionMetadata(
    VehicleProfile("vehicle-1", "Тестовая машина, «URN»"),
    VenueProfile("venue-1", "Тестовый автодром"),
    LayoutProfile("layout-1", "venue-1", "Основная конфигурация"),
)

internal fun demo(scenario: DemoScenario = DemoScenario.PHONE_ONLY, maxSamples: Int = 100_000): DemoRecorder =
    DemoRecorder("fixture-${scenario.name.lowercase()}", 1_797_510_000_000L, RecorderPlatform.IOS, testMetadata(), scenario, maxSamples = maxSamples)

class CoreTest {
    @Test
    fun profileNamesAndRelationshipsAreRequired() {
        assertFailsWith<IllegalArgumentException> { VehicleProfile("car", " ") }
        assertFailsWith<IllegalArgumentException> { VehicleProfile("car", "x".repeat(129)) }
        assertFailsWith<IllegalArgumentException> { VenueProfile("venue", "Venue", 60.0, null) }
        assertFailsWith<IllegalArgumentException> { VenueProfile("venue", "Venue", Double.NaN, 30.0) }
        assertFailsWith<IllegalArgumentException> {
            SessionMetadata(VehicleProfile("car", "Car"), VenueProfile("v", "Venue"), LayoutProfile("l", "another", "Layout"))
        }
        assertFailsWith<IllegalArgumentException> { ProfileCatalog(vehicles = listOf(VehicleProfile("car", "A"), VehicleProfile("car", "B"))) }
    }

    @Test
    fun catalogPreservesSelectionPerVenueAndUnicode() {
        val metadata = testMetadata()
        val secondVenue = VenueProfile("venue-2", "Второй автодром")
        val secondLayout = LayoutProfile("layout-2", secondVenue.id, "Зимняя")
        val catalog = ProfileCatalog(listOf(metadata.vehicle), listOf(metadata.venue, secondVenue),
            listOf(metadata.layout, secondLayout), metadata.vehicle.id, metadata.venue.id,
            mapOf(metadata.venue.id to metadata.layout.id, secondVenue.id to secondLayout.id))
        assertEquals(catalog, CoreJson.decodeCatalog(CoreJson.encodeCatalog(catalog)))
        assertEquals(metadata, catalog.selectedMetadata())
        assertEquals(secondLayout, catalog.copy(selectedVenueId = secondVenue.id).selectedMetadata()?.layout)
        assertNull(ProfileCatalog().selectedMetadata())
        assertFailsWith<IllegalArgumentException> { catalog.copy(lastLayoutByVenue = mapOf(metadata.venue.id to secondLayout.id)) }
    }

    @Test
    fun tyreModelIsASnapshotInEveryArchive() {
        for (scenario in DemoScenario.entries) {
            val original = testMetadata().copy(tyreModel = "Pilot Sport 5")
            val session = DemoRecorder("tyres", 10, RecorderPlatform.ANDROID, original, scenario).finish(300)
            val restored = CoreJson.decodeSession(CoreJson.encodeSession(session))
            val json = ArchiveExporter.entries(restored).getValue("manifest.json").decodeToString()
            val manifest = CoreJson.format.decodeFromString<SessionManifest>(json)
            assertEquals("Pilot Sport 5", manifest.metadata.tyreModel)
        }
        assertNull(CoreJson.decodeCatalog("{}").selectedMetadata())
        assertFailsWith<IllegalArgumentException> { testMetadata().copy(tyreModel = "a\nb") }
    }

    @Test
    fun metadataSnapshotSurvivesProfileEdits() {
        val original = testMetadata()
        val recorder = DemoRecorder("snapshot-test", 10, RecorderPlatform.ANDROID, original, DemoScenario.PHONE_ONLY)
        val changed = original.copy(vehicle = original.vehicle.copy(name = "Новое имя"))
        val recorded = recorder.finish(300)
        assertEquals("Новое имя", changed.vehicle.name)
        assertEquals(original.vehicle.name, recorded.manifest.metadata.vehicle.name)
        assertEquals(recorded, CoreJson.decodeSession(CoreJson.encodeSession(recorded)))
    }

    @Test
    fun missingVehicleChannelsRemainAbsent() {
        val phone = demo().finish(1000)
        assertTrue(phone.channels.none { it.stream == StreamKind.VEHICLE })
        assertFalse("vehicle.csv" in ArchiveExporter.entries(phone))
        val partial = demo(DemoScenario.PARTIAL_ADAPTER).finish(1000)
        assertEquals(setOf("vehicle.speed", "engine.rpm"), partial.channels.filter { it.stream == StreamKind.VEHICLE }.map { it.semanticId }.toSet())
        assertTrue(partial.channels.none { it.semanticId.contains("pedal") || it.semanticId.contains("wheel") })
    }

    @Test
    fun adapterDisconnectCreatesGapButPhoneKeepsRecording() {
        val recorder = demo(DemoScenario.EXTENDED_ADAPTER)
        recorder.advanceTo(19_800)
        val duringGap = recorder.advanceTo(25_000)
        assertTrue(duringGap.isRecording)
        assertEquals(false, duringGap.adapterConnected)
        assertTrue(duringGap.latestSamples.values.filter { it.sourceId == "vehicle-adapter" }.all { it.quality == SampleQuality.STALE })
        assertTrue(duringGap.latestSamples.values.filter { it.sourceId != "vehicle-adapter" }.all { it.quality == SampleQuality.VALID })
        assertEquals(true, recorder.advanceTo(30_000).adapterConnected)
        val session = recorder.finish(40_000)
        assertEquals("fixture-extended_adapter", session.manifest.sessionId)
        assertTrue(session.samples.none { it.sourceId == "vehicle-adapter" && it.timeUs in 20_000_000L until 30_000_000L })
        assertTrue(session.samples.any { it.sourceId == "phone-motion" && it.timeUs in 20_000_000L until 30_000_000L })
        assertTrue(session.samples.any { it.sourceId == "vehicle-adapter" && it.timeUs == 30_000_000L })
        assertTrue(session.events.any { it.timeUs == 20_000_000L && it.state == AcquisitionState.DISCONNECTED })
        session.validate()
    }

    @Test
    fun catchUpSchedulingDoesNotChangeFixtureData() {
        val chunked = demo(DemoScenario.PARTIAL_ADAPTER)
        listOf(14L, 527L, 1017L, 3879L, 20_999L, 30_001L, 59_999L).forEach { chunked.advanceTo(it) }
        val oneShot = demo(DemoScenario.PARTIAL_ADAPTER)
        assertEquals(oneShot.finish(60_000), chunked.finish(60_000))
    }

    @Test
    fun durationLimitAndStopAreFinalAndIdempotent() {
        val recorder = demo()
        val snapshot = recorder.advanceTo(120_000)
        assertFalse(snapshot.isRecording)
        assertEquals(60_000L, snapshot.elapsedMillis)
        assertEquals("DURATION_LIMIT", snapshot.stopReason)
        val final = recorder.finish(120_000)
        assertEquals(SessionStatus.COMPLETED, final.manifest.status)
        assertEquals(final, recorder.finish(999_999))
        final.validate()
    }

    @Test
    fun capacityLimitIsVisibleAndDoesNotSavePartialBatch() {
        val recorder = demo(maxSamples = 5)
        val session = recorder.finish(1000)
        assertEquals(SessionStatus.INTERRUPTED, session.manifest.status)
        assertEquals("SAMPLE_LIMIT", session.diagnostics.stopReason)
        assertEquals(0, session.samples.size)
        assertEquals(6, session.diagnostics.rejectedSamples)
        assertTrue(session.events.any { it.kind == "CAPACITY_REACHED" })
        session.validate()
    }

    @Test
    fun receiptClockRollbackStopsWithoutReorderingSamples() {
        val recorder = demo()
        recorder.advanceTo(2000)
        val before = recorder.recordedSession().samples
        val after = recorder.advanceTo(1000)
        assertFalse(after.isRecording)
        assertEquals("CLOCK_ROLLBACK", after.stopReason)
        val session = recorder.recordedSession()
        assertEquals(before, session.samples)
        assertEquals(SessionStatus.INTERRUPTED, session.manifest.status)
        session.validate()
    }

    @Test
    fun checkpointNeedsExplicitRecoveryBeforeExport() {
        val recorder = demo()
        recorder.advanceTo(1500)
        val checkpoint = CoreJson.decodeSession(CoreJson.encodeSession(recorder.recordedSession()))
        assertFailsWith<IllegalArgumentException> { ArchiveExporter.export(checkpoint) }
        val recovered = checkpoint.markInterrupted()
        assertEquals(SessionStatus.INTERRUPTED, recovered.manifest.status)
        assertEquals(checkpoint.samples, recovered.samples)
        assertEquals("INTERRUPTED", recovered.diagnostics.stopReason)
        assertEquals(recovered, recovered.markInterrupted())
        assertNotNull(ArchiveExporter.entries(recovered)["manifest.json"])
        recovered.validate()
    }

    @Test
    fun commonHashesMatchPublishedCheckVectors() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Sha256.hex(byteArrayOf()))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.hex("abc".encodeToByteArray()))
        assertEquals("248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1", Sha256.hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray()))
        assertEquals(0xcbf43926.toInt(), Crc32.calculate("123456789".encodeToByteArray()))
    }
}
