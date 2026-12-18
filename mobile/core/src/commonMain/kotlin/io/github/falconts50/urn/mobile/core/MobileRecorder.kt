package io.github.falconts50.urn.mobile.core

/** The phone owns the lifetime, checkpoint, history and export for every input configuration. */
interface MobileRecorder {
    val channels: List<ChannelDefinition>
    fun advanceTo(elapsedMillis: Long): RecorderSnapshot
    fun snapshot(): RecorderSnapshot
    fun finish(elapsedMillis: Long): RecordedSession
    fun recordedSession(): RecordedSession
}
