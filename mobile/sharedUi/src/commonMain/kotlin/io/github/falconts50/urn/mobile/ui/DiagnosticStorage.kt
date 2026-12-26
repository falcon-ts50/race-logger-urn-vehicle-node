package io.github.falconts50.urn.mobile.ui

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val MIB = 1_048_576L
private const val SETTINGS = "storage-v1.json"
internal const val BATCH_SIZE = 100
private const val TRANSFER = "diagnostic-transfer-v1.json"
// The longest allowed leaf is 130 ASCII chars. Keep enough room to share even at the limit.
private const val TRANSFER_RESERVE = 14_336L

@Serializable
internal data class StorageSettings(val limitMiB: Int = 256, val collect: Boolean = false, val overwrite: Boolean = false) {
    init { require(limitMiB in 1..65536) { "Укажите от 1 до 65 536 МиБ." } }
}

data class StorageUi(
    val limitMiB: Int = 256,
    val usedBytes: Long = 0,
    val diagnosticBytes: Long = 0,
    val diagnostics: Int = 0,
    val exportBytes: Long = 0,
    val collect: Boolean = false,
    val overwrite: Boolean = false,
    val transfer: List<String> = emptyList(),
    val overwritten: Int = 0,
    val maintenanceWarning: String? = null,
) {
    val nearLimit get() = maintenanceWarning != null || usedBytes >= limitMiB * MIB * 4 / 5
}

private val DataFiles.total get() = records.values.sum() + exports.values.sum() + diagnostics.values.sum()
private val DataFiles.stats get() = diagnostics.filterKeys(diagnosticFileName::matches)
private fun Map<String, Long>.oldestFirst() = keys.sortedWith(
    compareBy<String> { it.substringAfter("diag-").substringBefore('-').toLongOrNull() ?: Long.MAX_VALUE }.thenBy { it }
)

/** Called under AppController's gate. Only closed OBD files are eligible for automatic eviction. */
internal class DiagnosticStorage(private val platform: AppPlatform, private val changed: (StorageUi) -> Unit) {
    private val json = Json { encodeDefaults = true }
    private var settings = StorageSettings()
    private var transfer = emptyList<String>()
    private var overwritten = 0
    private var lastUi = StorageUi()

    suspend fun load() {
        settings = platform.readText(SETTINGS)?.let { json.decodeFromString<StorageSettings>(it) } ?: StorageSettings()
        transfer = platform.readText(TRANSFER)?.let { json.decodeFromString<List<String>>(it) }.orEmpty()
        require(transfer.size <= BATCH_SIZE && transfer.all(diagnosticFileName::matches) &&
            transfer.size == transfer.distinct().size) { "Повреждён список файлов передачи." }
        refresh()
    }

    suspend fun refresh(): DataFiles {
        val files = platform.dataFiles()
        val stats = files.stats
        transfer = transfer.filter { it in stats }
        lastUi = StorageUi(settings.limitMiB, files.total, stats.values.sum(), stats.size,
            files.exports.filterKeys(runExportFileName::matches).values.sum(), settings.collect,
            settings.overwrite, transfer, overwritten)
        changed(lastUi)
        return files
    }

    // Plan the entire operation first. A file larger than the available budget cannot empty the queue.
    private fun plan(files: DataFiles, delta: Long, policy: StorageSettings = settings,
                     addingStat: Boolean = false): List<String> {
        val transferSpace = if (addingStat || files.diagnostics.isNotEmpty())
            (TRANSFER_RESERVE - (files.records[TRANSFER] ?: 0L)).coerceAtLeast(0L) else 0L
        var excess = files.total + delta + transferSpace - policy.limitMiB * MIB
        if (excess <= 0) return emptyList()
        if (policy.overwrite) {
            val victims = mutableListOf<String>()
            for (file in files.stats.oldestFirst()) {
                if (file in transfer) continue
                victims.add(file)
                excess -= files.diagnostics.getValue(file)
                if (excess <= 0) return victims
            }
        }
        error("Недостаточно места в лимите. Передайте статистику на ПК, очистите ZIP или увеличьте лимит в «Диагностике».")
    }

    // The short-lived atomic replacement and the previous version can coexist during a write.
    // Never delete the only copy of older statistics if writing the replacement failed.
    private suspend fun commit(victims: List<String>, write: suspend () -> Unit) {
        write()
        // The atomic write is now durable. A maintenance failure must never be treated
        // as a failed write by the session index, recovery logic or the retry queue.
        try {
            for (name in victims) {
                platform.deleteDiagnostic(name)
                overwritten++
            }
            refresh()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            lastUi = lastUi.copy(limitMiB = settings.limitMiB, collect = settings.collect,
                overwrite = settings.overwrite, overwritten = overwritten,
                maintenanceWarning = "Данные записаны. Не удалось завершить очистку или пересчитать размер. " +
                    "Лимит может быть превышен. Проверьте свободное место.")
            changed(lastUi)
        }
    }

    suspend fun configure(next: StorageSettings) {
        val encoded = json.encodeToString(next)
        val files = refresh()
        val victims = plan(files, encoded.encodeToByteArray().size - (files.records[SETTINGS] ?: 0L), next)
        commit(victims) {
            platform.writeText(SETTINGS, encoded)
            settings = next
        }
    }

    suspend fun record(name: String, data: String, reserve: Long = 0) {
        val files = platform.dataFiles()
        val growth = data.encodeToByteArray().size - (files.records[name] ?: 0L)
        val victims = if (growth <= 0 && reserve == 0L) emptyList() else plan(files, growth + reserve)
        commit(victims) { platform.writeText(name, data) }
    }

    suspend fun diagnostic(name: String, data: String) {
        val files = platform.dataFiles()
        check(name !in files.diagnostics) { "Файл диагностики уже существует." }
        val victims = plan(files, data.encodeToByteArray().size.toLong(), addingStat = true)
        commit(victims) { platform.writeDiagnostic(name, data) }
    }

    suspend fun export(name: String, data: ByteArray): String {
        val files = platform.dataFiles()
        // The native share sheet may fail after the ZIP has been written. Never evict
        // statistics on behalf of a temporary export.
        val growth = data.size - (files.exports[name] ?: 0L)
        if (growth > 0) plan(files, growth, settings.copy(overwrite = false))
        return try { platform.shareArchive(name, data) } finally { refresh() }
    }

    private suspend fun saveSelection(names: List<String>) {
        platform.writeText(TRANSFER, json.encodeToString(names))
        transfer = names
        refresh()
    }

    suspend fun share(page: Int = 0): String {
        val files = refresh()
        require(page in 0..files.stats.size / BATCH_SIZE)
        val repeated = transfer.isNotEmpty()
        val batch = transfer.ifEmpty { files.stats.oldestFirst().drop(page * BATCH_SIZE).take(BATCH_SIZE) }
        check(batch.isNotEmpty()) { "Нет статистики для передачи." }
        // Persist before handing control to another app. A restart cannot silently
        // release this selection to the automatic oldest-first cleanup.
        if (!repeated) saveSelection(batch)
        return try {
            platform.shareDiagnostics(batch)
        } catch (e: Exception) {
            if (!repeated && e !is CancellationException) cancelTransfer()
            throw e
        }
    }

    suspend fun cancelTransfer() = saveSelection(emptyList())

    suspend fun confirmTransfer() {
        refresh()
        check(transfer.isNotEmpty()) { "Сначала передайте статистику на ПК." }
        try {
            for (file in transfer) platform.deleteDiagnostic(file)
        } finally {
            refresh()
            if (transfer.isEmpty()) saveSelection(emptyList())
        }
    }

    suspend fun clearExports() {
        val names = platform.dataFiles().exports.keys.filter(runExportFileName::matches)
        try {
            for (name in names) platform.deleteExport(name)
        } finally { refresh() }
    }
}
