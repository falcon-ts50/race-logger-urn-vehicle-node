package io.github.falconts50.urn.mobile.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticStorageTest {
    private class Disk : AppPlatform {
        override val platformName = "IOS"
        var next = 0
        override fun newId() = "test-${++next}"
        override fun epochMillis() = 100L
        override fun monotonicMicros() = 1_000L
        override fun formatTimestamp(epochMillis: Long) = "date"
        val files = mutableMapOf<String, String>()
        val stats = mutableMapOf<String, Long>()
        val zip = mutableMapOf<String, Long>()
        var failWrite = false
        var failShare = false
        var sent = emptyList<String>()
        var failListAfterWrite = false
        private var failNextList = false
        override suspend fun dataFiles(): DataFiles {
            if (failNextList) {
                failNextList = false
                error("Cannot list directory")
            }
            return DataFiles(files.mapValues { it.value.encodeToByteArray().size.toLong() }, zip.toMap(), stats.toMap())
        }
        override suspend fun readText(name: String) = files[name]
        override suspend fun writeText(name: String, contents: String) {
            files[name] = contents
            failNextList = failListAfterWrite
        }
        override suspend fun deleteRecord(name: String) { files.remove(name) }
        override suspend fun deleteExport(name: String) { zip.remove(name) }
        override suspend fun deleteDiagnostic(name: String) { requireNotNull(stats.remove(name)) }
        override suspend fun writeDiagnostic(name: String, contents: String) {
            check(!failWrite)
            stats[name] = contents.encodeToByteArray().size.toLong()
        }
        override suspend fun shareDiagnostics(names: List<String>): String {
            check(!failShare)
            sent = names
            return "shared"
        }
        override suspend fun shareArchive(fileName: String, bytes: ByteArray): String {
            zip[fileName] = bytes.size.toLong()
            return "shared"
        }
    }

    private val disk = Disk()
    private var ui = StorageUi()
    private val storage = DiagnosticStorage(disk) { ui = it }

    @Test fun freshOrIncompatibleSettingsNeverEnableDiagnostics() = runTest {
        disk.files["storage-v1.json"] = """{"limitMiB":256,"collect":true,"overwrite":true}"""
        for (invalid in listOf(null, "{}", """{"limitGb":21,"collect":true,"overwrite":true}""")) {
            if (invalid != null) disk.files["storage-v2.json"] = invalid
            storage.load()
            assertNull(ui.limitGb)
            assertFalse(ui.collect)
            assertFalse(ui.overwrite)
            assertFailsWith<IllegalStateException> { storage.diagnostic("diag-1-a.json", "data") }
            assertTrue(disk.stats.isEmpty())
        }
        // Regular saves and exports continue without ever opening Diagnostics.
        disk.zip["urn-phone-1.zip"] = 3 * GB
        storage.record("session-a.json", "run")
        storage.export("urn-phone-2.zip", ByteArray(150))
        assertFalse(ui.nearLimit)
        assertFailsWith<IllegalStateException> { storage.configure(StorageSettings(2)) }
        assertNull(ui.limitGb)
        assertEquals(2, disk.zip.size)
        storage.configure(StorageSettings(4))
        assertEquals(4, ui.limitGb)
    }

    @Test fun acceptedLimitsUseDecimalGigabytesAndSurviveRestart() = runTest {
        for (bad in listOf(-1, 0, 1, 21, 256, Int.MAX_VALUE)) {
            assertFailsWith<IllegalArgumentException> { StorageSettings(bad) }
        }
        for (limit in listOf(2, 7, 20)) {
            disk.zip.clear()
            storage.configure(StorageSettings(limit))
            DiagnosticStorage(disk) { ui = it }.load()
            assertEquals(limit, ui.limitGb)
            val configBytes = ui.usedBytes
            val budget = 1_000_000_000L * limit
            disk.zip["urn-phone-1.zip"] = budget * 4 / 5 - configBytes - 1
            storage.refresh()
            assertFalse(ui.nearLimit)
            disk.zip["urn-phone-1.zip"] = budget * 4 / 5 - configBytes
            storage.refresh()
            assertTrue(ui.nearLimit)
            disk.zip["urn-phone-1.zip"] = budget - configBytes
            storage.refresh()
            assertEquals(budget, ui.usedBytes)
            assertFailsWith<IllegalStateException> { storage.record("extra.json", "x") }
        }
    }

    @Test fun quotaCoversUtf8RecordsAndZipsAndCountsReplacementsOnce() = runTest {
        storage.configure(StorageSettings(2, collect = true))
        val settings = ui.usedBytes
        storage.record("profiles-v1.json", "тест")
        storage.record("profiles-v1.json", "я")
        storage.export("urn-phone-1.zip", ByteArray(100))
        storage.export("urn-phone-1.zip", ByteArray(200))
        assertEquals(settings + 2 + 200, ui.usedBytes)
        assertFalse(ui.nearLimit)
        disk.zip["urn-phone-1.zip"] = 2 * GB - 1_048_576
        storage.diagnostic("diag-1-a.json", "x".repeat(900_000))
        assertTrue(ui.nearLimit)
        assertFailsWith<IllegalStateException> { storage.export("urn-phone-2.zip", ByteArray(200_000)) }
        assertFailsWith<IllegalStateException> { storage.record("session-a.json", "x".repeat(200_000)) }
        assertEquals(1, disk.zip.size)
        val before = ui
        DiagnosticStorage(disk) { ui = it }.load()
        assertEquals(before, ui)
        assertEquals(2, ui.limitGb)
        assertTrue(ui.collect)
        assertFalse(ui.overwrite)
    }

    @Test fun loweringQuotaIsAllOrNothingAndEvictsOnlyOwnedStatisticsInChronologicalOrder() = runTest {
        storage.configure(StorageSettings(3))
        disk.zip["urn-test-1.zip"] = 2 * GB - 1_048_576
        disk.stats.putAll(mapOf("diag-100-z.json" to 600_000L, "diag-9-b.json" to 400_000L,
            "diag-10-a.json" to 300_000L, "other.json" to 2_000L))
        disk.zip["urn-test-2.zip"] = 150_000L
        storage.record("session-run.json", "keep")
        assertFailsWith<IllegalStateException> { storage.configure(StorageSettings(2)) }
        assertEquals(4, disk.stats.size)
        assertEquals(3, ui.limitGb)
        storage.configure(StorageSettings(2, overwrite = true))
        assertEquals(setOf("diag-100-z.json", "other.json"), disk.stats.keys)
        assertEquals(2, ui.overwritten)
        assertEquals(1, ui.diagnostics)
        assertEquals(600_000L, ui.diagnosticBytes)
        assertEquals("keep", disk.files["session-run.json"])
        assertEquals(2 * GB - 1_048_576 + 150_000, ui.exportBytes)
        assertTrue(ui.usedBytes <= 2 * GB)
        assertFailsWith<IllegalStateException> { storage.diagnostic("diag-101-z.json", "x".repeat(920_000)) }
        assertEquals(2, disk.stats.size)
    }

    @Test fun failedReplacementDoesNotEraseOldFilesAndQuotaCanBeRaisedForRetry() = runTest {
        storage.configure(StorageSettings(2, overwrite = true))
        disk.stats["diag-1-a.json"] = 2 * GB - 48_576L
        disk.failWrite = true
        assertFailsWith<IllegalStateException> { storage.diagnostic("diag-2-b.json", "x".repeat(100_000)) }
        assertEquals(setOf("diag-1-a.json"), disk.stats.keys)
        disk.failWrite = false
        storage.diagnostic("diag-2-b.json", "x".repeat(100_000))
        assertEquals(setOf("diag-2-b.json"), disk.stats.keys)
        assertEquals(1, ui.overwritten)
        storage.configure(StorageSettings(3))
        storage.diagnostic("diag-3-a.json", "x".repeat(1_000_000))
        assertEquals(2, ui.diagnostics)
    }

    @Test fun shareIsNotDeliveryAndConfirmationNeverDeletesNewData() = runTest {
        storage.configure(StorageSettings(2))
        repeat(102) { disk.stats["diag-$it-car.json"] = 15L }
        disk.stats["not-ours.json"] = 20L
        disk.failShare = true
        assertFailsWith<IllegalStateException> { storage.share() }
        assertTrue(ui.transfer.isEmpty())
        disk.failShare = false
        storage.share()
        assertEquals(100, ui.transfer.size)
        assertEquals("diag-0-car.json", disk.sent.first())
        assertEquals("diag-99-car.json", disk.sent.last())
        assertEquals(103, disk.stats.size)
        storage.cancelTransfer()
        assertFailsWith<IllegalStateException> { storage.confirmTransfer() }
        assertEquals(103, disk.stats.size)
        storage.share()
        storage.diagnostic("diag-200-new.json", "new")
        storage.confirmTransfer()
        assertEquals(setOf("diag-100-car.json", "diag-101-car.json", "diag-200-new.json", "not-ours.json"), disk.stats.keys)
        assertEquals(3, ui.diagnostics)
        assertTrue(ui.transfer.isEmpty())
    }

    @Test fun unconfirmedShareProtectedFromRotation() = runTest {
        storage.configure(StorageSettings(2, overwrite = true))
        disk.stats["diag-2-b.json"] = 2 * GB - 148_576L
        storage.share()
        assertFailsWith<IllegalStateException> { storage.diagnostic("diag-3-c.json", "x".repeat(250_000)) }
        assertEquals(1, ui.transfer.size)
        assertEquals(ui.transfer.toSet(), disk.stats.keys)
    }

    @Test fun selectedPageSurvivesRestartAndRetry() = runTest {
        storage.configure(StorageSettings(2, overwrite = true))
        repeat(103) { disk.stats["diag-$it-car.json"] = 100L }
        storage.share(1)
        val sent = disk.sent
        assertEquals((100..102).map { "diag-$it-car.json" }, sent)
        val restarted = DiagnosticStorage(disk) { ui = it }
        restarted.load()
        assertEquals(sent, ui.transfer)
        restarted.share()
        assertEquals(sent, disk.sent)
        restarted.confirmTransfer()
        assertEquals(100, disk.stats.size)
        assertTrue(sent.none { it in disk.stats })
        DiagnosticStorage(disk) { ui = it }.load()
        assertTrue(ui.transfer.isEmpty())
    }

    @Test fun directoryFailureAfterCommitDoesNotReportTheSessionAsLost() = runTest {
        disk.failListAfterWrite = true
        storage.record("sessions-v1.json", "committed")
        assertEquals("committed", disk.files["sessions-v1.json"])
        assertNotNull(ui.maintenanceWarning)
        storage.refresh()
        assertNull(ui.maintenanceWarning)
        assertEquals(9L, ui.usedBytes)
    }

    @Test fun explicitHistoryRemovalKeepsOtherRunsAndStatisticsAcrossRestart() = runTest {
        val worker = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(worker)
        var app = AppController(disk, worker)
        try {
            runCurrent()
            app.addVehicle("Test"); runCurrent()
            app.addVenue("Track"); runCurrent()
            app.addLayout("Layout"); runCurrent()
            repeat(2) { app.start(); runCurrent(); app.stop(); runCurrent() }
            val (latest, first) = app.state.value.history
            app.share(first.id); runCurrent()
            app.share(latest.id); runCurrent()
            disk.stats["diag-2-b.json"] = 120L
            app.deleteRun(first.id); runCurrent()
            assertEquals(setOf("urn-test-${latest.id}.zip"), disk.zip.keys)
            assertNull(disk.files["session-${first.id}.json"])
            app.clearExports(); runCurrent()
            assertTrue(disk.zip.isEmpty())
            app.close()
            app = AppController(disk, worker)
            runCurrent()
            assertEquals(latest, app.state.value.history.single())
            assertEquals(1, app.state.value.storage.diagnostics)
        } finally { app.close(); Dispatchers.resetMain() }
    }
}
