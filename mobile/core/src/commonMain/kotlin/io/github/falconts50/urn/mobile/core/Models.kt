package io.github.falconts50.urn.mobile.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName

private fun validId(value: String) {
    require(value.isNotBlank() && value.length <= 128) { "Identifier must contain 1–128 characters" }
    require(value.none { it.isISOControl() }) { "Identifier contains control characters" }
}

private fun validName(value: String) {
    require(value.isNotBlank() && value.length <= 128) { "Name must contain 1–128 characters" }
    require(value.none { it.isISOControl() }) { "Name contains control characters" }
}

@Serializable
enum class RecorderPlatform { IOS, ANDROID }

@Serializable
enum class RouteKind { CIRCUIT, RALLY, OPEN_ROUTE }

@Serializable
enum class DemoScenario { PHONE_ONLY, PARTIAL_ADAPTER, EXTENDED_ADAPTER }

@Serializable
data class VehicleProfile(val id: String, val name: String) {
    init { validId(id); validName(name) }
}

@Serializable
data class VenueProfile(
    val id: String,
    val name: String,
    val latitude: Double? = null,
    val longitude: Double? = null,
) {
    init {
        validId(id); validName(name)
        require((latitude == null) == (longitude == null)) { "Coordinates must be supplied together" }
        require(latitude == null || latitude.isFinite() && latitude in -90.0..90.0)
        require(longitude == null || longitude.isFinite() && longitude in -180.0..180.0)
    }
}

@Serializable
data class LayoutProfile(
    val id: String,
    val venueId: String,
    val name: String,
    val routeKind: RouteKind = RouteKind.CIRCUIT,
) {
    init { validId(id); validId(venueId); validName(name) }
}

@Serializable
data class SessionMetadata(
    val vehicle: VehicleProfile,
    val venue: VenueProfile,
    val layout: LayoutProfile,
    val tyreModel: String? = null,
) {
    init {
        require(layout.venueId == venue.id) { "Layout belongs to another venue" }
        tyreModel?.let(::validName)
    }
}

@Serializable
data class ProfileCatalog(
    val vehicles: List<VehicleProfile> = emptyList(),
    val venues: List<VenueProfile> = emptyList(),
    val layouts: List<LayoutProfile> = emptyList(),
    val selectedVehicleId: String? = null,
    val selectedVenueId: String? = null,
    val lastLayoutByVenue: Map<String, String> = emptyMap(),
    val schemaVersion: Int = 1,
    val tyreModelByVehicle: Map<String, String> = emptyMap(),
) {
    init {
        require(tyreModelByVehicle.keys.all { id -> vehicles.any { it.id == id } })
        tyreModelByVehicle.values.forEach(::validName)
        require(schemaVersion == 1) { "Unsupported profile schema: $schemaVersion" }
        require(vehicles.map { it.id }.distinct().size == vehicles.size) { "Duplicate vehicle IDs" }
        require(venues.map { it.id }.distinct().size == venues.size) { "Duplicate venue IDs" }
        require(layouts.map { it.id }.distinct().size == layouts.size) { "Duplicate layout IDs" }
        val venueIds = venues.map { it.id }.toSet()
        require(layouts.all { it.venueId in venueIds }) { "Layout has an unknown venue" }
        require(selectedVehicleId == null || vehicles.any { it.id == selectedVehicleId })
        require(selectedVenueId == null || selectedVenueId in venueIds)
        require(lastLayoutByVenue.all { (venue, layout) -> layouts.any { it.id == layout && it.venueId == venue } })
    }

    fun selectedMetadata(): SessionMetadata? {
        val vehicle = vehicles.find { it.id == selectedVehicleId } ?: return null
        val venue = venues.find { it.id == selectedVenueId } ?: return null
        val layout = layouts.find { it.id == lastLayoutByVenue[venue.id] && it.venueId == venue.id } ?: return null
        return SessionMetadata(vehicle, venue, layout, tyreModelByVehicle[vehicle.id])
    }
}

@Serializable
enum class StreamKind { MOTION, LOCATION, VEHICLE }

@Serializable
enum class ValueKind { NUMBER, BOOLEAN }

@Serializable
enum class SampleQuality { VALID, INVALID, STALE, NEEDS_CALIBRATION }

@Serializable
enum class SessionStatus { IN_PROGRESS, COMPLETED, INTERRUPTED }

@Serializable
enum class AcquisitionState { RECEIVING, DISCONNECTED, STOPPED }

const val SESSION_ELAPSED_CLOCK = "session-elapsed"

@Serializable
data class SourceDescriptor(
    val id: String,
    val kind: String,
    val label: String,
    val clockId: String = "synthetic-session-clock",
    val testFixture: Boolean = true,
    val decoderVersion: String = "urn-demo-1",
)

@Serializable
data class ChannelDefinition(
    val id: String,
    val sourceId: String,
    val semanticId: String,
    val label: String,
    val unit: String,
    val stream: StreamKind,
    val valueKind: ValueKind = ValueKind.NUMBER,
    val capability: String = "SUPPORTED",
    val capabilityEvidence: String = "SYNTHETIC_GENERATOR",
    val coordinateFrame: String? = null,
    val nominalRateHz: Double,
) {
    init {
        validId(id); validId(sourceId); validId(semanticId)
        require(nominalRateHz.isFinite() && nominalRateHz > 0)
    }
}

@Serializable
data class TelemetrySample(
    val channelId: String,
    val sourceId: String,
    val timeUs: Long,
    val value: Double? = null,
    val booleanValue: Boolean? = null,
    val quality: SampleQuality = SampleQuality.VALID,
    val sourceTimeUs: Long = timeUs,
    val receivedTimeUs: Long = timeUs,
    val clockId: String = "synthetic-session-clock",
) {
    init {
        require(timeUs >= 0 && sourceTimeUs >= 0 && receivedTimeUs >= 0)
        require((value != null) != (booleanValue != null)) { "A sample must have exactly one typed value" }
        require(value == null || value.isFinite()) { "Non-finite measurement" }
    }
}

@Serializable
data class RecordingEvent(
    val timeUs: Long,
    val kind: String,
    val sourceId: String? = null,
    val state: AcquisitionState? = null,
    val detail: String? = null,
)

@Serializable
data class SessionManifest(
    val sessionId: String,
    val startedAtEpochMillis: Long,
    @SerialName("recorderPlatform") val platform: RecorderPlatform,
    val metadata: SessionMetadata,
    val scenario: DemoScenario?,
    val sources: List<SourceDescriptor>,
    val status: SessionStatus = SessionStatus.IN_PROGRESS,
    val schemaVersion: Int = 1,
    val format: String = "urn-mobile-telemetry",
    val captureKind: String = "REAL_VEHICLE",
    val testFixture: Boolean = true,
    val appVersion: String = "0.1.1",
    val clockId: String = "synthetic-session-clock",
    val timeUnit: String = "us",
) {
    init {
        validId(sessionId)
        require(startedAtEpochMillis >= 0)
        require(schemaVersion == 1 && format == "urn-mobile-telemetry")
        require(sources.map { it.id }.distinct().size == sources.size)
    }
}

@Serializable
data class RecordingDiagnostics(
    val durationMillis: Long,
    val sampleCount: Int,
    val eventCount: Int,
    val countsByChannel: Map<String, Int>,
    val stopReason: String? = null,
    val rejectedSamples: Int = 0,
    val lostSamples: Int = 0,
    val recordingLimitSamples: Int,
    val recordingLimitMillis: Long,
)

@Serializable
data class RecordedSession(
    val manifest: SessionManifest,
    val channels: List<ChannelDefinition>,
    val samples: List<TelemetrySample>,
    val events: List<RecordingEvent>,
    val diagnostics: RecordingDiagnostics,
) {
    fun validate() {
        require(channels.map { it.id }.distinct().size == channels.size)
        val sourceIds = manifest.sources.map { it.id }.toSet()
        require(channels.all { it.sourceId in sourceIds })
        val definitions = channels.associateBy { it.id }
        val lastTimes = mutableMapOf<String, Long>()
        samples.forEach { sample ->
            val channel = requireNotNull(definitions[sample.channelId]) { "Unknown channel ${sample.channelId}" }
            require(channel.sourceId == sample.sourceId) { "Source/channel mismatch" }
            require((channel.valueKind == ValueKind.NUMBER) == (sample.value != null)) { "Value kind mismatch" }
            require(sample.timeUs >= (lastTimes[sample.channelId] ?: 0)) { "Channel time moved backwards" }
            require(sample.timeUs <= diagnostics.durationMillis * 1000)
            lastTimes[sample.channelId] = sample.timeUs
        }
        require(diagnostics.sampleCount == samples.size)
        require(diagnostics.eventCount == events.size)
        require(diagnostics.countsByChannel == samples.groupingBy { it.channelId }.eachCount())
        require(events.all { it.timeUs >= 0 && it.timeUs <= diagnostics.durationMillis * 1000 })
        require(diagnostics.durationMillis in 0..diagnostics.recordingLimitMillis)
        require(samples.size <= diagnostics.recordingLimitSamples)
    }
}

/** Older iOS captures already have the exact session-relative observation time in timeUs. */
internal fun RecordedSession.withoutIosUptime(): RecordedSession {
    if (manifest.platform != RecorderPlatform.IOS) return this
    val legacy = "system-uptime"
    if (manifest.clockId != legacy && manifest.sources.none { it.clockId == legacy }) return this
    return copy(
        manifest = manifest.copy(
            clockId = if (manifest.clockId == legacy) SESSION_ELAPSED_CLOCK else manifest.clockId,
            sources = manifest.sources.map {
                if (it.clockId == legacy) it.copy(clockId = SESSION_ELAPSED_CLOCK) else it
            },
        ),
        samples = samples.map {
            if (it.clockId == legacy) it.copy(sourceTimeUs = it.timeUs, clockId = SESSION_ELAPSED_CLOCK) else it
        },
    )
}

fun RecordedSession.markInterrupted(): RecordedSession {
    if (manifest.status != SessionStatus.IN_PROGRESS) return this
    val updatedEvents = events + RecordingEvent(
        timeUs = diagnostics.durationMillis * 1000,
        kind = "SESSION_INTERRUPTED",
        detail = "Recovered the last durable checkpoint; the unsaved tail is unknown.",
    )
    return copy(
        manifest = manifest.copy(status = SessionStatus.INTERRUPTED),
        events = updatedEvents,
        diagnostics = diagnostics.copy(eventCount = updatedEvents.size, stopReason = "INTERRUPTED"),
    )
}

data class RecorderSnapshot(
    val elapsedMillis: Long,
    val isRecording: Boolean,
    val adapterConnected: Boolean?,
    val latestSamples: Map<String, TelemetrySample>,
    val sampleCount: Int,
    val eventCount: Int,
    val stopReason: String?,
)

data class TelemetrySnapshot(
    val elapsedMillis: Long,
    val isRecording: Boolean,
    val sourceStates: Map<String, AcquisitionState>,
    val latestSamples: Map<String, TelemetrySample>,
    val sampleCount: Int,
    val eventCount: Int,
    val stopReason: String?,
)
