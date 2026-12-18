package io.github.falconts50.urn.mobile.ui

import io.github.falconts50.urn.mobile.core.*

/** Implementations deliver native observations on the main thread. Location is opt-in per run. */
interface PhoneSensors {
    fun start(location: Boolean, sink: PhoneSink): Boolean
    fun stop()
}

/** Primitive callback surface for Swift and Android. A stopped sink never feeds another run. */
class PhoneSink internal constructor(
    private val capture: PhoneCapture,
    private val nowUs: () -> Long,
    private val notify: (String) -> Unit,
    private val onBackground: () -> Unit,
) {
    internal var active = true
    fun acceleration(timeUs: Long, x: Double, y: Double, z: Double) {
        if (active) capture.vector("accelerometer", timeUs, nowUs(), x, y, z)
    }
    fun rotation(timeUs: Long, x: Double, y: Double, z: Double) {
        if (active) capture.vector("gyroscope", timeUs, nowUs(), x, y, z)
    }
    fun position(timeUs: Long, latitude: Double, longitude: Double, accuracy: Double, speed: Double) {
        if (active) capture.location(timeUs, nowUs(), latitude, longitude, accuracy, speed)
    }
    fun locationUnavailable() {
        if (active) {
            capture.locationUnavailable(nowUs())
            notify("Геопозиция недоступна. Запись движения продолжается.")
        }
    }
    fun background() {
        if (active) onBackground()
    }
}

/** Short foreground captures. The phone clock drives duration even if no fix is available. */
internal class PhoneCapture(
    sessionId: String,
    private val epochMillis: Long,
    private val startUs: Long,
    private val platform: RecorderPlatform,
    metadata: SessionMetadata,
    private val withLocation: Boolean,
) : MobileRecorder {
    private val monotonic = if (platform == RecorderPlatform.IOS) "system-uptime" else "elapsed-realtime"
    private val locationClock = if (platform == RecorderPlatform.IOS) "unix-epoch" else monotonic
    private val sources = buildList {
        add(SourceDescriptor("motion", "PHONE_MOTION", "Датчики телефона", monotonic, false, "native-1"))
        if (withLocation) add(SourceDescriptor("location", "PHONE_LOCATION", "Геопозиция", locationClock, false, "native-1"))
    }
    override val channels = buildList {
        for (sensor in listOf("accelerometer", "gyroscope")) {
            for (axis in listOf("x", "y", "z")) {
                val id = "phone.$sensor.$axis"
                val accel = sensor == "accelerometer"
                val label = if (accel) "Акселерометр" else "Гироскоп"
                add(ChannelDefinition(id, "motion", id, "$label ${axis.uppercase()}", if (accel) "m/s2" else "rad/s",
                    StreamKind.MOTION, capabilityEvidence = "DEVICE_API", coordinateFrame = "DEVICE_NATIVE", nominalRateHz = 20.0))
            }
        }
        if (withLocation) {
            fun coordinate(name: String, label: String, unit: String) {
                val id = "position.$name"
                add(ChannelDefinition(id, "location", id, label, unit, StreamKind.LOCATION,
                    capabilityEvidence = "DEVICE_API", coordinateFrame = if (unit == "deg") "WGS84" else null,
                    nominalRateHz = 1.0))
            }
            coordinate("latitude", "Широта", "deg")
            coordinate("longitude", "Долгота", "deg")
            coordinate("horizontalAccuracy", "Точность по горизонтали", "m")
            coordinate("speed", "Скорость по геопозиции", "m/s")
        }
    }
    private val recorder = TelemetryRecorder(SessionManifest(sessionId, epochMillis, platform, metadata,
        null, sources, testFixture = false, clockId = monotonic), channels)
    private val last = mutableMapOf<String, Long>()
    private val connected = mutableSetOf<String>()
    private var locationLostAtUs: Long? = null

    private fun append(source: String, key: String, rawUs: Long, receipt: Long, values: Map<String, Double>) {
        val origin = if (source == "location" && platform == RecorderPlatform.IOS) epochMillis * 1000 else startUs
        if (rawUs < origin || receipt < startUs || values.values.any { !it.isFinite() }) return
        val t = rawUs - origin
        val received = receipt - startUs
        // Discard cached pre-start fixes, late duplicate callbacks and clock jumps. Never invent catch-up ticks.
        if (t <= (last[key] ?: -1L) || t > received || t > 60_000_000L) return
        // A delayed fix from before a loss must not reopen that source.
        if (source == "location" && t < (locationLostAtUs ?: 0L)) return
        last[key] = t
        val elapsed = (received + 999) / 1000
        if (connected.add(source)) {
            // State and samples share the observation timeline. Receipt can be later than the first fix.
            recorder.recordEvent(RecordingEvent(t, "SOURCE_STATE", source, AcquisitionState.RECEIVING), elapsed)
        }
        recorder.appendSamples(values.map { (id, value) ->
            TelemetrySample(id, source, t, value, sourceTimeUs = rawUs, receivedTimeUs = received,
                clockId = if (source == "location") locationClock else monotonic)
        }, elapsed)
    }

    fun vector(sensor: String, rawUs: Long, receipt: Long, x: Double, y: Double, z: Double) {
        val id = "phone.$sensor"
        append("motion", id, rawUs, receipt, mapOf("$id.x" to x, "$id.y" to y, "$id.z" to z))
    }

    fun location(rawUs: Long, receipt: Long, latitude: Double, longitude: Double, accuracy: Double, speed: Double) {
        if (!withLocation || latitude !in -90.0..90.0 || longitude !in -180.0..180.0 || accuracy < 0) return
        append("location", "location", rawUs, receipt, buildMap {
            put("position.latitude", latitude)
            put("position.longitude", longitude)
            put("position.horizontalAccuracy", accuracy)
            if (speed.isFinite() && speed >= 0) put("position.speed", speed)
        })
        if ("location" in connected) locationLostAtUs = null
    }

    fun locationUnavailable(receipt: Long) {
        if (!withLocation || locationLostAtUs != null) return
        connected.remove("location")
        val t = (receipt - startUs).coerceAtLeast(0)
        locationLostAtUs = t
        recorder.recordEvent(RecordingEvent(t, "SOURCE_STATE", "location", AcquisitionState.DISCONNECTED), (t + 999) / 1000)
    }

    override fun advanceTo(elapsedMillis: Long): RecorderSnapshot {
        recorder.advanceTo(elapsedMillis)
        return snapshot()
    }
    override fun snapshot(): RecorderSnapshot {
        val s = recorder.snapshot()
        return RecorderSnapshot(s.elapsedMillis, s.isRecording, null, s.latestSamples, s.sampleCount, s.eventCount, s.stopReason)
    }
    override fun finish(elapsedMillis: Long): RecordedSession = recorder.finish(elapsedMillis)
    override fun recordedSession(): RecordedSession = recorder.recordedSession()
}
