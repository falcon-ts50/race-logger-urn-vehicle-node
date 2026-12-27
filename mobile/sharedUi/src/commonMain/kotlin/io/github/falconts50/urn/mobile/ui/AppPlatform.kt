package io.github.falconts50.urn.mobile.ui

/** File sizes in bytes, including profiles, indices and any non-evictable files. */
data class DataFiles(
    val records: Map<String, Long> = emptyMap(),
    val exports: Map<String, Long> = emptyMap(),
    val diagnostics: Map<String, Long> = emptyMap(),
)

// Count all files, but only ever share or remove files owned by the relevant operation.
internal val diagnosticFileName = Regex("diag-[0-9]{1,19}-[A-Za-z0-9_-]{1,100}[.]json")
internal val runRecordFileName = Regex("session-[A-Za-z0-9_-]{1,100}[.]json")
internal val runExportFileName = Regex("urn-(phone|test)-[A-Za-z0-9_-]{1,100}[.]zip")
internal val storageLeafName = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")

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

    suspend fun dataFiles(): DataFiles = DataFiles()
    suspend fun writeDiagnostic(name: String, contents: String): Unit = error("Хранилище диагностики недоступно")
    suspend fun deleteDiagnostic(name: String): Unit = error("Удаление диагностики недоступно")
    suspend fun deleteRecord(name: String): Unit = error("Удаление записи недоступно")
    suspend fun deleteExport(name: String): Unit = error("Удаление архива недоступно")

    /** Shares original files. Opening or dismissing the share sheet never confirms delivery. */
    suspend fun shareDiagnostics(names: List<String>): String = error("Передача диагностики недоступна")
}
