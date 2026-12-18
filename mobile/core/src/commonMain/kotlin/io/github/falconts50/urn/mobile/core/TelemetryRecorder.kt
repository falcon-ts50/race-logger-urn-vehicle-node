package io.github.falconts50.urn.mobile.core

/**
 * Source-independent, bounded recorder. A session owner serializes calls; UI rendering is not
 * involved. Sources supply observations and state events. This class never generates samples,
 * interpolates gaps or replaces missing values with zeroes.
 */
class TelemetryRecorder(
    manifest: SessionManifest,
    channels: List<ChannelDefinition>,
    private val maxDurationMillis: Long = 60_000,
    private val maxSamples: Int = 100_000,
) {
    private var manifest = manifest.copy(sources = manifest.sources.toList())
    val channels = channels.toList()
    private val definitions = this.channels.associateBy { it.id }
    private val sources = manifest.sources.associateBy { it.id }
    private val states = sources.keys.associateWith { AcquisitionState.DISCONNECTED }.toMutableMap()
    private val samples = mutableListOf<TelemetrySample>()
    private val events = mutableListOf(RecordingEvent(0, "SESSION_STARTED",
        detail = if (manifest.testFixture) "Synthetic fixture; no physical measurements" else "Source-provided observations"))
    private val latest = linkedMapOf<String, TelemetrySample>()
    private var elapsedMillis = 0L
    private var stopReason: String? = null
    private var rejectedSamples = 0

    init {
        require(manifest.status == SessionStatus.IN_PROGRESS)
        require(maxDurationMillis in 1..Long.MAX_VALUE / 1000)
        require(maxSamples > 0)
        require(definitions.size == channels.size) { "Duplicate channel IDs" }
        require(channels.all { it.sourceId in sources }) { "Unknown channel source" }
        require(manifest.testFixture == manifest.sources.any { it.testFixture }) { "Synthetic sources must be marked in the session" }
    }

    /** A batch is accepted in full or rejected in full, with an explicit interrupted stop. */
    fun appendSamples(batch: List<TelemetrySample>, observedElapsedMillis: Long): Boolean {
        if (!moveTime(observedElapsedMillis)) return false
        val error = validateBatch(batch)
        if (error != null) {
            rejectedSamples += batch.size
            events += RecordingEvent(elapsedMillis * 1000, "SAMPLES_REJECTED", detail = error)
            complete("INVALID_SAMPLE", SessionStatus.INTERRUPTED)
            return false
        }
        if (samples.size.toLong() + batch.size > maxSamples) {
            rejectedSamples += batch.size
            events += RecordingEvent(elapsedMillis * 1000, "CAPACITY_REACHED", detail = "Rejected ${batch.size} samples; sample limit $maxSamples")
            complete("SAMPLE_LIMIT", SessionStatus.INTERRUPTED)
            return false
        }
        samples += batch
        batch.forEach { latest[it.channelId] = it }
        return true
    }

    fun recordEvent(event: RecordingEvent, observedElapsedMillis: Long): Boolean {
        if (!moveTime(observedElapsedMillis)) return false
        require(event.timeUs in 0..elapsedMillis * 1000) { "Event is outside the session timeline" }
        require(event.sourceId == null || event.sourceId in sources) { "Unknown event source" }
        if (event.state != null) {
            val source = requireNotNull(event.sourceId) { "Source state needs source ID" }
            // Delayed state events cannot rewrite a newer state silently.
            val previousTime = events.lastOrNull { it.sourceId == source && it.state != null }?.timeUs ?: 0
            require(event.timeUs >= previousTime) { "Source state time moved backwards" }
            states[source] = event.state
            if (event.state == AcquisitionState.DISCONNECTED) {
                latest.entries.filter { it.value.sourceId == source && it.value.quality == SampleQuality.VALID }
                    .forEach { (id, sample) -> latest[id] = sample.copy(quality = SampleQuality.STALE) }
            }
        }
        events += event
        return true
    }

    /** Advances the recorder's receipt clock, not the clock of any measurement source. */
    fun advanceTo(observedElapsedMillis: Long): TelemetrySnapshot {
        if (moveTime(observedElapsedMillis) && elapsedMillis == maxDurationMillis)
            complete("DURATION_LIMIT", SessionStatus.COMPLETED)
        return snapshot()
    }

    fun snapshot(): TelemetrySnapshot = TelemetrySnapshot(
        elapsedMillis, manifest.status == SessionStatus.IN_PROGRESS, states.toMap(),
        latest.toMap(), samples.size, events.size, stopReason,
    )

    fun finish(observedElapsedMillis: Long): RecordedSession {
        if (moveTime(observedElapsedMillis)) complete("USER_STOP", SessionStatus.COMPLETED)
        return recordedSession()
    }

    fun recordedSession(): RecordedSession = RecordedSession(
        manifest, channels.toList(), samples.toList(), events.toList(),
        RecordingDiagnostics(elapsedMillis, samples.size, events.size,
            samples.groupingBy { it.channelId }.eachCount(), stopReason, rejectedSamples,
            recordingLimitSamples = maxSamples, recordingLimitMillis = maxDurationMillis),
    )

    private fun validateBatch(batch: List<TelemetrySample>): String? {
        val lastTimes = latest.mapValues { it.value.timeUs }.toMutableMap()
        for (sample in batch) {
            val channel = definitions[sample.channelId] ?: return "Unknown channel ${sample.channelId}"
            if (channel.sourceId != sample.sourceId) return "Source/channel mismatch"
            if (states[sample.sourceId] != AcquisitionState.RECEIVING) return "Source is not receiving"
            if ((channel.valueKind == ValueKind.NUMBER) != (sample.value != null)) return "Value kind mismatch"
            if (sample.clockId != sources.getValue(sample.sourceId).clockId) return "Unknown source clock"
            if (sample.timeUs > elapsedMillis * 1000 || sample.receivedTimeUs > elapsedMillis * 1000) return "Observation is in the future"
            if (sample.timeUs < (lastTimes[sample.channelId] ?: 0)) return "Channel time moved backwards"
            lastTimes[sample.channelId] = sample.timeUs
        }
        return null
    }

    private fun moveTime(observedElapsedMillis: Long): Boolean {
        require(observedElapsedMillis >= 0)
        if (manifest.status != SessionStatus.IN_PROGRESS) return false
        if (observedElapsedMillis < elapsedMillis) {
            complete("CLOCK_ROLLBACK", SessionStatus.INTERRUPTED)
            return false
        }
        if (observedElapsedMillis > maxDurationMillis) {
            elapsedMillis = maxDurationMillis
            complete("DURATION_LIMIT", SessionStatus.COMPLETED)
            return false
        }
        elapsedMillis = observedElapsedMillis
        return true
    }

    private fun complete(reason: String, status: SessionStatus) {
        stopReason = reason
        manifest = manifest.copy(status = status)
        sources.keys.forEach {
            states[it] = AcquisitionState.STOPPED
            events += RecordingEvent(elapsedMillis * 1000, "SOURCE_STATE", it, AcquisitionState.STOPPED)
        }
        events += RecordingEvent(elapsedMillis * 1000, "SESSION_STOPPED", detail = reason)
    }
}
