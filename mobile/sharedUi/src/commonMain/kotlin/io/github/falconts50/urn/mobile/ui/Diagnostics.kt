package io.github.falconts50.urn.mobile.ui

import io.github.falconts50.urn.mobile.core.RecordedSession
import io.github.falconts50.urn.mobile.core.SampleQuality
import io.github.falconts50.urn.mobile.core.VehicleProfile
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class ObdReading(val timeUs: Long, val channel: String, val value: Double)

/** Separate from the race ZIP contract. GPS and route metadata have no representation here. */
@Serializable
internal data class DiagnosticFile(
    val sessionId: String,
    val vehicleId: String,
    val vehicleName: String,
    val startedAtEpochMillis: Long,
    val platform: String,
    val mode: String,
    val kind: String,
    val durationMillis: Long,
    val stopReason: String,
    val samples: List<ObdReading>,
    val rpmMisses: Int? = null,
    val format: String = "urn-vehicle-diagnostics",
    val schemaVersion: Int = 1,
    val testFixture: Boolean = false,
) {
    val name get() = "diag-$startedAtEpochMillis-$sessionId.json"
    fun encode(): String = json.encodeToString(this)

    companion object {
        private val json = Json { encodeDefaults = true; explicitNulls = false }
        fun fromRun(run: RecordedSession): DiagnosticFile? {
            val manifest = run.manifest
            if (manifest.testFixture || manifest.scenario != null) return null
            val adapter = manifest.sources.singleOrNull { it.id == ADAPTER && !it.testFixture } ?: return null
            val mode = AdapterMode.entries.singleOrNull { it.sourceKind == adapter.kind } ?: return null
            val allowed = ObdPid.entries.associate { it.channel.id to it.channel.semanticId }
            val values = run.samples.mapNotNull { sample ->
                if (sample.sourceId != ADAPTER || sample.quality != SampleQuality.VALID) return@mapNotNull null
                val channel = allowed[sample.channelId] ?: return@mapNotNull null
                ObdReading(sample.receivedTimeUs, channel, sample.value ?: return@mapNotNull null)
            }.sortedBy { it.timeUs }
            if (values.isEmpty()) return null
            val car = manifest.metadata.vehicle
            return DiagnosticFile(manifest.sessionId, car.id, car.name, manifest.startedAtEpochMillis,
                manifest.platform.name, mode.name, "RUN", run.diagnostics.durationMillis,
                run.diagnostics.stopReason ?: manifest.status.name, values)
        }
    }
}

internal class DiagnosticCapture(
    private val id: String,
    private val car: VehicleProfile,
    private val epoch: Long,
    val startUs: Long,
    private val platform: String,
    private val mode: AdapterMode,
) {
    private val samples = mutableListOf<ObdReading>()
    val count get() = samples.size
    val latest = linkedMapOf<ObdPid, ObdReading>()
    fun add(pid: ObdPid, receipt: Long, value: Double) {
        val t = receipt - startUs
        if (t !in 0L..60_000_000L || t < (samples.lastOrNull()?.timeUs ?: 0L) || !value.isFinite()) return
        samples += ObdReading(t, pid.channel.semanticId, value)
        latest[pid] = samples.last()
    }

    fun finish(elapsed: Long, reason: String, misses: Int): DiagnosticFile? {
        val last = samples.lastOrNull() ?: return null
        return DiagnosticFile(id, car.id, car.name, epoch, platform, mode.name, "DIAGNOSTIC",
            maxOf((last.timeUs + 999) / 1000, elapsed.coerceIn(0, 60_000)), reason, samples.toList(), misses)
    }
}
