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
    }
}
