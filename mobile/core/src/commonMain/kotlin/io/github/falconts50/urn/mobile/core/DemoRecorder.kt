package io.github.falconts50.urn.mobile.core

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Deterministic fixtures only. No value in this source is a phone or vehicle measurement. */
class DemoSource(val scenario: DemoScenario) {
    val sources: List<SourceDescriptor> = buildList {
        add(SourceDescriptor("phone-motion", "SYNTHETIC_MOTION", "Тестовые датчики движения"))
        add(SourceDescriptor("phone-location", "SYNTHETIC_LOCATION", "Тестовая геопозиция"))
        if (hasAdapter) add(SourceDescriptor("vehicle-adapter", "SYNTHETIC_ADAPTER",
            if (scenario == DemoScenario.PARTIAL_ADAPTER) "Тестовый OBD-адаптер" else "Тестовый модуль URN CAN FD"))
    }

    val hasAdapter: Boolean get() = scenario != DemoScenario.PHONE_ONLY

    val channels: List<ChannelDefinition> = buildList {
        fun channel(id: String, source: String, semantic: String, label: String, unit: String,
                    stream: StreamKind, rate: Double, frame: String? = null, kind: ValueKind = ValueKind.NUMBER) {
            add(ChannelDefinition(id, source, semantic, label, unit, stream, kind,
                coordinateFrame = frame, nominalRateHz = rate))
        }
        val vehicleFrame = "VEHICLE_X_FORWARD_Y_LEFT_Z_UP"
        channel("phone.acceleration.longitudinal", "phone-motion", "vehicle.acceleration.longitudinal",
            "Продольное ускорение", "m/s2", StreamKind.MOTION, 10.0, vehicleFrame)
        channel("phone.acceleration.lateral", "phone-motion", "vehicle.acceleration.lateral",
            "Поперечное ускорение", "m/s2", StreamKind.MOTION, 10.0, vehicleFrame)
        channel("phone.yawRate", "phone-motion", "vehicle.angularVelocity.z", "Угловая скорость",
            "rad/s", StreamKind.MOTION, 10.0, vehicleFrame)
        channel("phone.latitude", "phone-location", "position.latitude", "Широта", "deg", StreamKind.LOCATION, 1.0, "WGS84")
        channel("phone.longitude", "phone-location", "position.longitude", "Долгота", "deg", StreamKind.LOCATION, 1.0, "WGS84")
        channel("phone.position.speed", "phone-location", "position.speed", "Скорость по геопозиции", "m/s", StreamKind.LOCATION, 1.0)
        if (hasAdapter) {
            channel("adapter.vehicle.speed", "vehicle-adapter", "vehicle.speed", "Скорость ЭБУ", "m/s", StreamKind.VEHICLE, 5.0)
            channel("adapter.engine.rpm", "vehicle-adapter", "engine.rpm", "Обороты двигателя", "rpm", StreamKind.VEHICLE, 5.0)
        }
        if (scenario == DemoScenario.EXTENDED_ADAPTER) {
            channel("adapter.accelerator.pedal", "vehicle-adapter", "accelerator.pedal.position", "Педаль газа", "%", StreamKind.VEHICLE, 5.0)
            channel("adapter.brake.pressure", "vehicle-adapter", "brake.pressure", "Давление тормоза", "bar", StreamKind.VEHICLE, 5.0)
            channel("adapter.steering.wheel", "vehicle-adapter", "steering.wheel.angle", "Угол руля", "rad", StreamKind.VEHICLE, 5.0)
            for ((wheel, label) in listOf("frontLeft" to "Переднее левое", "frontRight" to "Переднее правое", "rearLeft" to "Заднее левое", "rearRight" to "Заднее правое")) {
                channel("adapter.wheel.$wheel", "vehicle-adapter", "wheel.$wheel.angularSpeed", "$label колесо", "rad/s", StreamKind.VEHICLE, 5.0)
            }
            channel("adapter.abs.intervening", "vehicle-adapter", "abs.intervening", "Вмешательство ABS", "boolean", StreamKind.VEHICLE, 5.0, kind = ValueKind.BOOLEAN)
            channel("adapter.esc.intervening", "vehicle-adapter", "esc.intervening", "Вмешательство ESP", "boolean", StreamKind.VEHICLE, 5.0, kind = ValueKind.BOOLEAN)
        }
    }

    fun adapterConnected(timeMillis: Long): Boolean? =
        if (!hasAdapter) null else timeMillis !in 20_000L until 30_000L

    fun samplesAt(timeMillis: Long): List<TelemetrySample> {
        require(timeMillis >= 0 && timeMillis % 100L == 0L)
        val seconds = timeMillis / 1000.0
        val omega = 2.0 * PI / 20.0
        val speed = 18.0 + 6.0 * sin(omega * seconds)
        val longitudinal = 6.0 * omega * cos(omega * seconds)
        val radius = 100.0
        val theta = 18.0 * seconds / radius + 6.0 / (radius * omega) * (1.0 - cos(omega * seconds))
        return buildList {
            fun number(channel: String, source: String, value: Double) {
                add(TelemetrySample(channel, source, timeMillis * 1000L, value = value))
            }
            number("phone.acceleration.longitudinal", "phone-motion", longitudinal)
            number("phone.acceleration.lateral", "phone-motion", speed * speed / radius)
            number("phone.yawRate", "phone-motion", speed / radius)
            if (timeMillis % 1000L == 0L) {
                // Deliberately centred on 0,0. These coordinates do not identify the user's venue.
                number("phone.latitude", "phone-location", radius * sin(theta) / 111_320.0)
                number("phone.longitude", "phone-location", radius * cos(theta) / 111_320.0)
                number("phone.position.speed", "phone-location", speed)
            }
            if (adapterConnected(timeMillis) == true && timeMillis % 200L == 0L) {
                number("adapter.vehicle.speed", "vehicle-adapter", speed)
                number("adapter.engine.rpm", "vehicle-adapter", 1200.0 + speed * 140.0)
                if (scenario == DemoScenario.EXTENDED_ADAPTER) {
                    number("adapter.accelerator.pedal", "vehicle-adapter", max(0.0, longitudinal) / (6.0 * omega) * 80.0)
                    number("adapter.brake.pressure", "vehicle-adapter", max(0.0, -longitudinal) * 25.0)
                    number("adapter.steering.wheel", "vehicle-adapter", atan(2.7 / radius) * 15.0)
                    for (wheel in listOf("frontLeft", "frontRight", "rearLeft", "rearRight")) {
                        val radiusRatio = if (wheel.endsWith("Left")) 0.992 else 1.008
                        number("adapter.wheel.$wheel", "vehicle-adapter", speed * radiusRatio / 0.33)
                    }
                    add(TelemetrySample("adapter.abs.intervening", "vehicle-adapter", timeMillis * 1000,
                        booleanValue = timeMillis in 9_000L until 10_000L || timeMillis in 49_000L until 50_000L))
                    add(TelemetrySample("adapter.esc.intervening", "vehicle-adapter", timeMillis * 1000,
                        booleanValue = timeMillis in 35_000L until 36_000L))
                }
            }
        }
    }

    fun eventsAt(timeMillis: Long): List<RecordingEvent> = when {
        !hasAdapter -> emptyList()
        timeMillis == 20_000L -> listOf(RecordingEvent(timeMillis * 1000, "SOURCE_STATE", "vehicle-adapter", AcquisitionState.DISCONNECTED, "Synthetic adapter dropout"))
        timeMillis == 30_000L -> listOf(RecordingEvent(timeMillis * 1000, "SOURCE_STATE", "vehicle-adapter", AcquisitionState.RECEIVING, "Synthetic adapter reconnected; same session clock"))
        else -> emptyList()
    }
}

/** M0 fixture scheduler; real drivers feed TelemetryRecorder without this catch-up generator. */
class DemoRecorder(
    sessionId: String,
    startedAtEpochMillis: Long,
    platform: RecorderPlatform,
    metadata: SessionMetadata,
    scenario: DemoScenario,
    private val maxDurationMillis: Long = 60_000,
    maxSamples: Int = 100_000,
) : MobileRecorder {
    private val source = DemoSource(scenario)
    override val channels: List<ChannelDefinition> = source.channels
    private val recorder = TelemetryRecorder(
        SessionManifest(sessionId, startedAtEpochMillis, platform, metadata, scenario, source.sources),
        channels, maxDurationMillis, maxSamples,
    )
    private var nextTickMillis = 0L
    private var lastRequestedMillis = 0L

    init {
        require(maxDurationMillis in 100..60_000) { "M0 duration limit must be 100–60000 ms" }
        require(maxSamples in 1..100_000) { "M0 sample limit must be 1–100000" }
        source.sources.forEach { recorder.recordEvent(RecordingEvent(0, "SOURCE_STATE", it.id, AcquisitionState.RECEIVING), 0) }
    }

    override fun advanceTo(elapsedMillis: Long): RecorderSnapshot {
        require(elapsedMillis >= 0)
        if (!recorder.snapshot().isRecording) return snapshot()
        if (elapsedMillis < lastRequestedMillis) {
            recorder.advanceTo(elapsedMillis)
            return snapshot()
        }
        lastRequestedMillis = elapsedMillis
        val target = minOf(elapsedMillis, maxDurationMillis)
        while (nextTickMillis <= target && recorder.snapshot().isRecording) {
            source.eventsAt(nextTickMillis).forEach { recorder.recordEvent(it, nextTickMillis) }
            if (!recorder.appendSamples(source.samplesAt(nextTickMillis), nextTickMillis)) break
            nextTickMillis += 100
        }
        if (recorder.snapshot().isRecording) recorder.advanceTo(target)
        return snapshot()
    }

    override fun snapshot(): RecorderSnapshot {
        val current = recorder.snapshot()
        return RecorderSnapshot(current.elapsedMillis, current.isRecording,
            source.adapterConnected(current.elapsedMillis), current.latestSamples,
            current.sampleCount, current.eventCount, current.stopReason)
    }

    override fun finish(elapsedMillis: Long): RecordedSession {
        advanceTo(elapsedMillis)
        if (recorder.snapshot().isRecording) recorder.finish(elapsedMillis)
        return recordedSession()
    }

    override fun recordedSession(): RecordedSession = recorder.recordedSession()
}
