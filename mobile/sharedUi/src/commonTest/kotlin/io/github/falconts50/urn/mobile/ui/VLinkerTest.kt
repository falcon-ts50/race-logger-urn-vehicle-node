package io.github.falconts50.urn.mobile.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kotlin.test.*

internal class TestTransport : AdapterTransport {
    lateinit var sink: AdapterSink
    var selected: String? = null
    var stops = 0
    var writable = true
    val commands = mutableListOf<String>()
    override fun scan(sink: AdapterSink) { this.sink = sink }
    override fun connect(id: String) { selected = id }
    override fun write(value: String): Boolean {
        assertTrue(value.endsWith("\r"))
        commands += value.dropLast(1)
        return writable
    }
    override fun stop() { stops++ }
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun TestScope.probe(ble: TestTransport, rpm: String = "41 0C 0F A0", speed: String = "41 0D 00",
                             temp: String = "NO DATA", pressure: String = "NO DATA") {
    ble.sink.ready()
    runCurrent()
    val replies = listOf("ATD", "ATE0", "ATL0", "ATS0", "ATH0", "ATM0", "ATCAF1", "ATTPA6").map { it to "OK" } +
        listOf("010C" to rpm, "010D" to speed, "0146" to temp, "0133" to pressure)
    for ((command, reply) in replies) {
        assertEquals(command, ble.commands.last())
        val count = ble.commands.size
        val prefix = if (command == "010C") "SEARCHING...\r" else ""
        ble.sink.received("$command\r\n$prefix" + reply.take(1))
        runCurrent()
        assertEquals(count, ble.commands.size)
        ble.sink.received(reply.drop(1) + "\r>")
        runCurrent()
    }
    assertEquals(replies.map { it.first }, ble.commands)
}

@OptIn(ExperimentalCoroutinesApi::class)
class VLinkerTest {
    @Test
    fun onlyAvailableModesCanScanAndSwitchingDiscardsEarlierCallbacks() = runTest {
        val ble = TestTransport()
        val mfi = TestTransport()
        var state = AdapterStatus()
        val bleOnly = VLinker(mapOf(AdapterMode.BLE to ble), this, { 0L }) { state = it }
        assertEquals(setOf(AdapterMode.BLE), bleOnly.modes)
        bleOnly.scan(AdapterMode.MFI)
        assertEquals(AdapterPhase.IDLE, state.phase)

        val link = VLinker(mapOf(AdapterMode.BLE to ble, AdapterMode.MFI to mfi), this, { 0L }) { state = it }
        link.scan(AdapterMode.BLE)
        ble.sink.found("A", "vLinker MS")
        link.connect("A")
        link.scan(AdapterMode.MFI)
        assertEquals(1, ble.stops)
        assertTrue(state.devices.isEmpty())
        assertFalse(mfi.sink.found("B", "vLinker MC+"))
        assertTrue(mfi.sink.found("A", "vLinker MS"))
        mfi.sink.lost("A")
        link.connect("A")
        assertNull(mfi.selected)
        assertTrue(mfi.sink.found("A", "vLinker MS"))
        ble.sink.lost("A")
        link.connect("A")
        ble.sink.ready()
        ble.sink.failed("old radio")
        runCurrent()
        assertTrue(mfi.commands.isEmpty())
        assertEquals(AdapterPhase.CONNECTING, state.phase)
        probe(mfi)
        assertEquals(AdapterMode.MFI, state.mode)
        assertEquals(AdapterPhase.READY, state.phase)
        assertTrue(ble.commands.isEmpty())
        link.stop()
        assertEquals(1, mfi.stops)
    }

    @Test
    fun silentMfiSessionStopsAtFirstCommandAndDoesNotFallBackToBle() = runTest {
        val mfi = TestTransport()
        val ble = TestTransport()
        var state = AdapterStatus()
        val link = VLinker(mapOf(AdapterMode.MFI to mfi, AdapterMode.BLE to ble), this, { 0L }) { state = it }
        link.scan(AdapterMode.MFI)
        mfi.sink.found("1", "vLinker MS")
        link.connect("1")
        mfi.sink.ready()
        advanceTimeBy(3_001)
        mfi.sink.received("OK\r>")
        runCurrent()
        assertEquals(listOf("ATD"), mfi.commands)
        assertEquals(1, mfi.stops)
        assertEquals(AdapterPhase.FAILED, state.phase)
        assertEquals(AdapterMode.MFI, state.mode)
        assertTrue(state.message.contains("ATD") && state.message.contains("MFi"))
        assertFalse(state.canStart)
        assertTrue(ble.commands.isEmpty())
    }

    @Test
    fun onlyObservedPidsAreAdvertisedAndNoProbeIsRecorded() = runTest {
        val ble = TestTransport()
        var state = AdapterStatus()
        val link = VLinker(mapOf(AdapterMode.BLE to ble), this, { currentTime * 1000 }) { state = it }
        link.scan(AdapterMode.BLE)
        assertFalse(ble.sink.found("A", "vLinker MC+"))
        assertTrue(ble.sink.found("B", "VLINKER MS-B"))
        assertTrue(ble.sink.found("B", "vLinker MS"))
        assertTrue(ble.sink.found("C", "vLinker-MS"))
        assertEquals(2, state.devices.size)
        link.connect("A")
        assertNull(ble.selected)
        link.connect("C")
        assertEquals("C", ble.selected)
        assertTrue(ble.commands.isEmpty())
        probe(ble, speed = "41 0D 01\r41 0D 02", pressure = "41 33 65")
        assertEquals(AdapterPhase.READY, state.phase)
        assertEquals(listOf(ObdPid.RPM, ObdPid.BARO), link.supported)
        link.stop()
        assertTrue(link.supported.isEmpty())
    }

    @Test
    fun timeoutsReleaseTheTransportAndFenceStaleCallbacks() = runTest {
        val ble = TestTransport()
        var state = AdapterStatus()
        val link = VLinker(mapOf(AdapterMode.BLE to ble), this, { currentTime * 1000 }) { state = it }
        link.scan(AdapterMode.BLE)
        advanceTimeBy(30_001)
        assertEquals(AdapterPhase.FAILED, state.phase)
        link.scan(AdapterMode.BLE)
        ble.sink.found("B", "vLinker MS")
        link.connect("B")
        advanceTimeBy(15_001)
        assertEquals(AdapterPhase.FAILED, state.phase)
        link.scan(AdapterMode.BLE)
        ble.sink.found("B", "vLinker MS")
        link.connect("B")
        val old = ble.sink
        old.ready()
        runCurrent()
        old.received("OK")
        advanceTimeBy(3_001)
        assertEquals(3, ble.stops)
        link.scan(AdapterMode.BLE)
        old.received(">")
        old.ready()
        old.failed("late")
        assertFalse(old.found("C", "vLinker MS"))
        assertEquals(listOf("ATD"), ble.commands)
        assertEquals(AdapterPhase.SCANNING, state.phase)
        link.stop()
    }

    @Test
    fun invalidInitOrWriteOrNoPidsCannotStartCapture() = runTest {
        for (error in listOf("?", "x".repeat(1025), "OK\r>OK\r>", "write", "noPids")) {
            val ble = TestTransport()
            var state = AdapterStatus()
            val link = VLinker(mapOf(AdapterMode.BLE to ble), this, { currentTime * 1000 }) { state = it }
            link.scan(AdapterMode.BLE)
            ble.sink.found("B", "vLinker MS")
            link.connect("B")
            if (error == "noPids") {
                probe(ble, rpm = "NO DATA", speed = "UNABLE TO CONNECT")
            } else {
                ble.writable = error != "write"
                ble.sink.ready()
                runCurrent()
                ble.sink.received(error + ">")
                runCurrent()
                assertEquals(listOf("ATD"), ble.commands)
            }
            assertEquals(AdapterPhase.FAILED, state.phase)
            assertFalse(state.canStart)
            assertEquals(1, ble.stops)
        }
    }

    @Test
    fun validatesModePidLengthAndUnits() {
        for (bad in listOf("410D0A", "410C00", "410C-001", "410C0000FF", "7F0112", "7E804410C1234")) {
            assertNull(ObdPid.RPM.decode(listOf(bad)))
        }
        assertEquals(0.0, ObdPid.SPEED.decode(listOf("410D00")))
        assertEquals(1000.25, ObdPid.RPM.decode(listOf("410C0FA1")))
        assertEquals(20.0, ObdPid.SPEED.decode(listOf("410D48", "410D48")))
        assertEquals(-12.0, ObdPid.AMBIENT.decode(listOf("41461C")))
        assertEquals(1010.0, ObdPid.BARO.decode(listOf("413365")))
        assertNull(ObdPid.BARO.decode(listOf("410B65")))
        assertNull(ObdPid.AMBIENT.decode(listOf("410F33")))
        assertEquals(12.345, ObdPid.VOLTAGE.decode(listOf("41423039")))
        assertEquals(85.0, ObdPid.COOLANT.decode(listOf("41057D")))
        assertEquals(80.0, ObdPid.OIL.decode(listOf("415C78")))
        assertNull(ObdPid.VOLTAGE.decode(listOf("414230")))
        assertNull(ObdPid.COOLANT.decode(listOf("41057D", "41057E")))
    }

    private fun TestScope.connected(
        radio: TestTransport,
        mode: AdapterMode = AdapterMode.BLE,
        rpm: String = "410C0000",
        time: () -> Long = { currentTime * 1_000 },
        changed: (AdapterStatus) -> Unit = {},
    ): VLinker {
        val link = VLinker(mapOf(mode to radio), this, time, changed)
        link.scan(mode)
        radio.sink.found("A", "vLinker MS")
        link.connect("A")
        probe(radio, rpm = rpm, temp = "414614", pressure = "413365")
        radio.commands.clear()
        return link
    }

    @Test
    fun diagnosticsRequireVerifiedRpmAndAnIdleConnection() = runTest {
        val radio = TestTransport()
        val link = connected(radio, rpm = "NO DATA")
        assertFailsWith<IllegalStateException> { link.startDiagnostics({ _, _, _ -> fail() }, { fail() }) }
        assertTrue(radio.commands.isEmpty())
        link.stop()
        assertFailsWith<IllegalStateException> { link.startDiagnostics({ _, _, _ -> fail() }, { fail() }) }
    }

    @Test
    fun crankingUsesOnlyRpmAndTimestampsAtPromptReceipt() = runTest {
        val radio = TestTransport()
        var micros = 0L
        val link = connected(radio, AdapterMode.MFI, time = { micros })
        val times = mutableListOf<Long>()
        link.startDiagnostics({ pid, at, value ->
            assertEquals(ObdPid.RPM, pid)
            assertEquals(200.0, value)
            times += at
            if (times.size == 8) link.stop()
        }, { fail("Stop is silent") })
        assertFailsWith<IllegalStateException> { link.startDiagnostics({ _, _, _ -> fail() }, { fail() }) }
        runCurrent()
        repeat(8) { i ->
            radio.sink.received("41 0C 03 20\r")
            micros += 72
            radio.sink.received(">")
            micros += 28 // Dispatcher resumes later than receipt.
            runCurrent()
            advanceTimeBy(5)
            runCurrent()
            assertEquals(i + 1, times.size)
        }
        radio.sink.failed("old failure")
        radio.sink.received("410C0000>")
        advanceUntilIdle()
        assertEquals(List(8) { it * 100L + 72L }, times)
        assertEquals(List(8) { "010C" }, radio.commands)
        assertEquals(1, radio.stops)
    }

    @Test
    fun diagnosticsInterleaveContextSkipUnavailablePidsAndPreserveZeroRpm() = runTest {
        val radio = TestTransport()
        val link = connected(radio)
        val values = mutableListOf<Pair<ObdPid, Double>>()
        link.startDiagnostics({ pid, _, value -> values += pid to value }, { fail() })
        runCurrent()
        val extras = listOf("0142" to "41423039", "0105" to "41057D", "015C" to "NO DATA",
            "010D" to "410D48", "0146" to "414614", "0133" to "413365")
        for ((request, reply) in extras) {
            repeat(4) {
                assertEquals("010C", radio.commands.last())
                radio.sink.received("410C0000>")
                runCurrent()
                advanceTimeBy(5)
                runCurrent()
            }
            assertEquals(request, radio.commands.last())
            radio.sink.received("$reply>")
            runCurrent()
            advanceTimeBy(5)
            runCurrent()
        }
        assertEquals(24, values.count { it == (ObdPid.RPM to 0.0) })
        assertEquals(listOf(ObdPid.VOLTAGE to 12.345, ObdPid.COOLANT to 85.0, ObdPid.SPEED to 20.0,
            ObdPid.AMBIENT to -20.0, ObdPid.BARO to 1010.0), values.filter { it.first != ObdPid.RPM })
        assertEquals(0, link.diagnosticRpmMisses)
        link.stop()
        radio.sink.received("410C0FA0>")
        advanceTimeBy(3_001)
        assertEquals(29, values.size)
    }

    @Test
    fun diagnosticsRejectAmbiguousRepliesAndStopOnConsecutiveMisses() = runTest {
        val radio = TestTransport()
        var state = AdapterStatus()
        val link = connected(radio) { state = it }
        var losses = 0
        val values = mutableListOf<Double>()
        link.startDiagnostics({ _, _, value -> values += value }, {
            assertEquals(AdapterPhase.FAILED, state.phase)
            losses++
        })
        runCurrent()
        assertEquals(AdapterPhase.RECORDING, state.phase)
        radio.sink.received("410C0000\r410C0004>")
        advanceTimeBy(101)
        radio.sink.received("410C0320>")
        advanceTimeBy(6)
        repeat(20) {
            assertEquals(0, losses)
            radio.sink.received("NO DATA>")
            advanceTimeBy(101)
        }
        radio.sink.failed("late")
        advanceUntilIdle()
        assertEquals(21, link.diagnosticRpmMisses)
        assertEquals(listOf(200.0), values)
        assertEquals(1, losses)
        assertEquals(1, radio.stops)
    }

    @Test
    fun diagnosticTimeoutAndWriteFailureNotifyOnce() = runTest {
        for (writable in listOf(false, true)) {
            val radio = TestTransport()
            val link = connected(radio)
            radio.writable = writable
            var losses = 0
            link.startDiagnostics({ _, _, _ -> fail() }, { losses++ })
            advanceTimeBy(3_001)
            radio.sink.received("410C0FA0>")
            radio.sink.failed("late")
            runCurrent()
            assertEquals(1, radio.stops)
            assertEquals(1, losses)
            assertEquals(listOf("010C"), radio.commands)
        }
    }
}
