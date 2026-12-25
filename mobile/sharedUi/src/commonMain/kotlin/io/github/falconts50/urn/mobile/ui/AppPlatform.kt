package io.github.falconts50.urn.mobile.ui

/** OS operations. All names are opaque, app-owned leaf names, never user paths. */
interface AppPlatform {
    /** Must be IOS or ANDROID; used in the portable capture manifest. */
    val platformName: String
    val sensors: PhoneSensors? get() = null
    val ble: AdapterTransport? get() = null
    val mfi: AdapterTransport? get() = null
    val mfiSigningWarning: String? get() = null
    suspend fun fetchWeather(url: String): String? = null
    fun newId(): String
    fun epochMillis(): Long
    fun monotonicMicros(): Long
    fun formatTimestamp(epochMillis: Long): String

    /** null means absent. Read/parse/permission failures must not look like an empty store. */
    suspend fun readText(name: String): String?

    /** Atomically replaces one file, or throws without reporting a successful save. */
    suspend fun writeText(name: String, contents: String)

    /** Opens the OS sharing UI. Its result describes handoff, not delivery to a recipient. */
    suspend fun shareArchive(fileName: String, bytes: ByteArray): String
}
