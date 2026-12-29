package io.github.falconts50.urn.mobile.ui

import io.github.falconts50.urn.mobile.core.*

/** Implementations deliver native observations on the main thread. Location is opt-in per run. */
interface PhoneSensors {
    /** Available local sensors: pressure=1, ambient temperature=2, relative humidity=4. */
    fun environment(): Int = 0
    fun start(location: Boolean, sink: PhoneSink): Boolean
    fun stop()
}

/** Primitive callback surface for Swift and Android. A stopped sink never feeds another run. */
class PhoneSink internal constructor(
    private val capture: PhoneCapture,
    private val nowUs: () -> Long,
    private val notify: (String) -> Unit,
    private val onBackground: () -> Unit,
    private var onFirstFix: ((Double, Double) -> Unit)? = null,
) {
    internal var active = true
    fun pressure(timeUs: Long, hPa: Double) {
        if (active) capture.environment(AirSignal.PRESSURE, timeUs, nowUs(), hPa)
    }
    fun ambientTemperature(timeUs: Long, celsius: Double) {
        if (active) capture.environment(AirSignal.TEMPERATURE, timeUs, nowUs(), celsius)
    }
    fun humidity(timeUs: Long, percent: Double) {
        if (active) capture.environment(AirSignal.HUMIDITY, timeUs, nowUs(), percent)
    }
    fun acceleration(timeUs: Long, x: Double, y: Double, z: Double) {
        if (active) capture.vector("accelerometer", timeUs, nowUs(), x, y, z)
    }
    fun rotation(timeUs: Long, x: Double, y: Double, z: Double) {
        if (active) capture.vector("gyroscope", timeUs, nowUs(), x, y, z)
    }
    fun position(timeUs: Long, latitude: Double, longitude: Double, accuracy: Double, speed: Double) {
        if (active && capture.location(timeUs, nowUs(), latitude, longitude, accuracy, speed)) {
            val action = onFirstFix
            onFirstFix = null
            action?.invoke(latitude, longitude)
        }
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
    private val pids: List<ObdPid> = emptyList(),
    environmentMask: Int = 0,
    private val withWeather: Boolean = false,
    adapterMode: AdapterMode? = null,
) : MobileRecorder {
    private val localAir = AirSignal.entries.filter { it.bit and environmentMask != 0 }
    private val monotonic = if (platform == RecorderPlatform.IOS) SESSION_ELAPSED_CLOCK else "elapsed-realtime"
    private val locationClock = if (platform == RecorderPlatform.IOS) "unix-epoch" else monotonic
    private val sources = buildList {
        add(SourceDescriptor("motion", "PHONE_MOTION", "Датчики телефона", monotonic, false, "native-1"))
        if (withLocation) add(SourceDescriptor("location", "PHONE_LOCATION", "Геопозиция", locationClock, false, "native-1"))
        if (pids.isNotEmpty()) {
            val mode = requireNotNull(adapterMode)
            add(SourceDescriptor(ADAPTER, mode.sourceKind, "vLinker MS · ${mode.label}", monotonic, false, "vlinker-ms-1"))
        }
        if (localAir.isNotEmpty()) add(SourceDescriptor(PHONE_AIR, "PHONE_ENVIRONMENT", "У телефона", monotonic, false, "native-1"))
        if (withWeather) add(SourceDescriptor(WEATHER, "WEATHER_MODEL", "Open-Meteo", "unix-epoch", false, "current-1"))
    }
    override val channels = buildList {
        addAll(pids.map { it.channel })
        addAll(localAir.map { it.phone })
        if (withWeather) addAll(AirSignal.entries.map { it.weather })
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
    private val missing = mutableSetOf<ObdPid>()
    private var adapterLost = false

    fun environment(signal: AirSignal, rawUs: Long, receipt: Long, value: Double) {
        if (signal !in localAir || !signal.valid(value)) return
        val id = signal.phone.id
        append(PHONE_AIR, id, rawUs, receipt, mapOf(id to value))
    }

    fun weather(snapshot: WeatherSnapshot?, receipt: Long) {
        if (!withWeather || !withLocation || receipt < startUs) return
        val t = receipt - startUs
        val elapsed = (t + 999) / 1000
        if (snapshot == null) {
            recorder.recordEvent(RecordingEvent(t, "WEATHER_UNAVAILABLE", WEATHER), elapsed)
            return
        }
        recorder.recordEvent(RecordingEvent(t, "SOURCE_STATE", WEATHER, AcquisitionState.RECEIVING), elapsed)
        recorder.appendSamples(snapshot.values.map { (id, value) ->
            TelemetrySample(id, WEATHER, t, value, sourceTimeUs = snapshot.epochUs, receivedTimeUs = t, clockId = "unix-epoch")
        }, elapsed)
    }

    fun vehicle(pid: ObdPid, receipt: Long, value: Double?) {
        if (pid !in pids || adapterLost || receipt < startUs) return
        val t = receipt - startUs
        if (value == null) {
            if (missing.add(pid)) recorder.recordEvent(
                RecordingEvent(t, "OBD_GAP", ADAPTER, detail = pid.request), (t + 999) / 1000)
            return
        }
        if (missing.remove(pid)) recorder.recordEvent(
            RecordingEvent(t, "OBD_RESUMED", ADAPTER, detail = pid.request), (t + 999) / 1000)
        // Mode 01 supplies no ECU timestamp. Use completion of the reply on the phone clock.
        val id = pid.channel.id
        append(ADAPTER, id, receipt, receipt, mapOf(id to value))
    }

    fun adapterLost(receipt: Long) {
        if (pids.isEmpty() || adapterLost) return
        adapterLost = true
        val t = (receipt - startUs).coerceAtLeast(0)
        recorder.recordEvent(RecordingEvent(t, "SOURCE_STATE", ADAPTER, AcquisitionState.DISCONNECTED), (t + 999) / 1000)
    }

    private fun append(source: String, key: String, rawUs: Long, receipt: Long, values: Map<String, Double>): Boolean {
        val origin = if (source == "location" && platform == RecorderPlatform.IOS) epochMillis * 1000 else startUs
        if (rawUs < origin || receipt < startUs || values.values.any { !it.isFinite() }) return false
        val t = rawUs - origin
        val received = receipt - startUs
        // Discard cached pre-start fixes, late duplicate callbacks and clock jumps. Never invent catch-up ticks.
        if (t <= (last[key] ?: -1L) || t > received || t > 60_000_000L) return false
        // A delayed fix from before a loss must not reopen that source.
        if (source == "location" && t < (locationLostAtUs ?: 0L)) return false
        last[key] = t
        val elapsed = (received + 999) / 1000
        if (connected.add(source)) {
            // State and samples share the observation timeline. Receipt can be later than the first fix.
            recorder.recordEvent(RecordingEvent(t, "SOURCE_STATE", source, AcquisitionState.RECEIVING), elapsed)
        }
        // Keep only elapsed intervals for iOS uptime-based observations, including OBD replies.
        val clock = if (source == "location") locationClock else monotonic
        val sourceTime = if (clock == SESSION_ELAPSED_CLOCK) t else rawUs
        return recorder.appendSamples(values.map { (id, value) ->
            TelemetrySample(id, source, t, value, sourceTimeUs = sourceTime, receivedTimeUs = received, clockId = clock)
        }, elapsed)
    }

    fun vector(sensor: String, rawUs: Long, receipt: Long, x: Double, y: Double, z: Double) {
        val id = "phone.$sensor"
        append("motion", id, rawUs, receipt, mapOf("$id.x" to x, "$id.y" to y, "$id.z" to z))
    }

    fun location(rawUs: Long, receipt: Long, latitude: Double, longitude: Double, accuracy: Double, speed: Double): Boolean {
        if (!withLocation || latitude !in -90.0..90.0 || longitude !in -180.0..180.0 || accuracy < 0) return false
        val accepted = append("location", "location", rawUs, receipt, buildMap {
            put("position.latitude", latitude)
            put("position.longitude", longitude)
            put("position.horizontalAccuracy", accuracy)
            if (speed.isFinite() && speed >= 0) put("position.speed", speed)
        })
        if (accepted) locationLostAtUs = null
        return accepted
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
        val latest = if (pids.isEmpty()) s.latestSamples else s.latestSamples.mapValues { (id, value) ->
            val pid = pids.find { it.channel.id == id }
            if (pid != null && (pid in missing ||
                s.elapsedMillis * 1000 - value.receivedTimeUs > maxOf(1_000_000L, pid.periodMs * 2000)))
                value.copy(quality = SampleQuality.STALE) else value
        }
        return RecorderSnapshot(s.elapsedMillis, s.isRecording, null, latest, s.sampleCount, s.eventCount, s.stopReason)
    }
    override fun finish(elapsedMillis: Long): RecordedSession = recorder.finish(elapsedMillis)
    override fun recordedSession(): RecordedSession = recorder.recordedSession()
}
