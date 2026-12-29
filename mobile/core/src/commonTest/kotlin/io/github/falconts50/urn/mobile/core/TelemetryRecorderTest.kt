package io.github.falconts50.urn.mobile.core

import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TelemetryRecorderTest {
    private val source = SourceDescriptor("device", "DEVICE", "Device source", "device-clock", false, "test-driver-1")
    private val channel = ChannelDefinition("speed", "device", "vehicle.speed", "Speed", "m/s", StreamKind.VEHICLE,
        capabilityEvidence = "DRIVER_OBSERVATION", nominalRateHz = 10.0)

    private fun recorder(): TelemetryRecorder {
        val manifest = SessionManifest("generic-device-session", 1000, RecorderPlatform.ANDROID, testMetadata(),
            null, listOf(source), testFixture = false)
        return TelemetryRecorder(manifest, listOf(channel)).also {
            it.recordEvent(RecordingEvent(0, "SOURCE_STATE", source.id, AcquisitionState.RECEIVING), 0)
        }
    }

    @Test
    fun acceptsDeviceObservationsWithoutAnyDemoSource() {
        val recorder = recorder()
        val sample = TelemetrySample("speed", "device", 10_000, value = 42.0, sourceTimeUs = 9_000_000,
            receivedTimeUs = 12_000, clockId = "device-clock")
        assertTrue(recorder.appendSamples(listOf(sample), 12))
        val session = recorder.finish(20)
        assertFalse(session.manifest.testFixture)
        assertEquals(null, session.manifest.scenario)
        assertEquals(listOf(sample), session.samples)
        session.validate()
        assertTrue(ArchiveExporter.entries(session).getValue("README.txt").decodeToString().startsWith("Device capture:"))
    }

    @Test
    fun recoveredIosUptimeIsRebasedForExportWithoutChangingTheOriginal() {
        val clock = "system-uptime"
        val manifest = SessionManifest("old-ios", 1000, RecorderPlatform.IOS, testMetadata(), null,
            listOf(source.copy(clockId = clock)), testFixture = false, clockId = clock)
        val recorder = TelemetryRecorder(manifest, listOf(channel))
        recorder.recordEvent(RecordingEvent(0, "SOURCE_STATE", source.id, AcquisitionState.RECEIVING), 0)
        val old = TelemetrySample("speed", "device", 10_000, value = 42.0, sourceTimeUs = 9_000_000,
            receivedTimeUs = 12_000, clockId = clock)
        assertTrue(recorder.appendSamples(listOf(old), 12))
        val checkpoint = CoreJson.format.encodeToString(recorder.recordedSession())
        val recovered = CoreJson.decodeSession(checkpoint).markInterrupted()
        val entries = ArchiveExporter.entries(recovered)
        val exported = CoreJson.format.decodeFromString<SessionManifest>(entries.getValue("manifest.json").decodeToString())
        assertEquals("session-elapsed", exported.clockId)
        assertEquals(exported.clockId, exported.sources.single().clockId)
        assertTrue(entries.getValue("vehicle.csv").decodeToString().contains("10000,10000,12000,session-elapsed,speed,device,"))
        val saved = CoreJson.decodeSession(CoreJson.encodeSession(recovered))
        assertEquals(exported, saved.manifest)
        assertEquals(old.copy(sourceTimeUs = old.timeUs, clockId = exported.clockId), saved.samples.single())
        assertEquals(old, recovered.samples.single())
        assertEquals(clock, recovered.manifest.sources.single().clockId)
    }

    @Test
    fun incompatibleChannelSourceAndTypeAreRejectedAtomically() {
        val recorder = recorder()
        val bad = TelemetrySample("speed", "device", 1000, booleanValue = true, clockId = "device-clock")
        assertFalse(recorder.appendSamples(listOf(bad), 1))
        val session = recorder.recordedSession()
        assertTrue(session.samples.isEmpty())
        assertEquals(1, session.diagnostics.rejectedSamples)
        assertEquals("INVALID_SAMPLE", session.diagnostics.stopReason)
        assertEquals(SessionStatus.INTERRUPTED, session.manifest.status)
        session.validate()
    }

    @Test
    fun perChannelTimeRegressionCannotCreateCorruptArchive() {
        val recorder = recorder()
        val first = TelemetrySample("speed", "device", 2000, value = 1.0, clockId = "device-clock")
        val second = TelemetrySample("speed", "device", 1000, value = 2.0, clockId = "device-clock")
        assertFalse(recorder.appendSamples(listOf(first, second), 2))
        assertTrue(recorder.recordedSession().samples.isEmpty())
        recorder.recordedSession().validate()
    }

    @Test
    fun disconnectedSourceCannotAddFreshMeasurements() {
        val recorder = recorder()
        recorder.recordEvent(RecordingEvent(1000, "SOURCE_STATE", source.id, AcquisitionState.DISCONNECTED), 1)
        assertFalse(recorder.appendSamples(listOf(TelemetrySample("speed", "device", 2000, value = 1.0, clockId = "device-clock")), 2))
        assertEquals("INVALID_SAMPLE", recorder.recordedSession().diagnostics.stopReason)
    }
}
