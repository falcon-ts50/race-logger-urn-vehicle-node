package io.github.falconts50.urn.mobile.ui

import io.github.falconts50.urn.mobile.core.ChannelDefinition
import io.github.falconts50.urn.mobile.core.StreamKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Main-thread transport. ready() means that both directions are open. stop() is silent. */
interface AdapterTransport {
    fun scan(sink: AdapterSink)
    fun connect(id: String)
    fun write(value: String): Boolean
    fun stop()
}

/** A distinct callback object per scan keeps late native notifications out of later runs. */
class AdapterSink internal constructor(private val client: VLinker) {
    internal var active = true
    fun found(id: String, name: String): Boolean = active && client.found(id, name)
    fun lost(id: String) { if (active) client.lost(id) }
    fun ready() { if (active) client.ready() }
    fun received(value: String) { if (active) client.received(value) }
    fun failed(message: String) { if (active) client.fail(message) }
}

enum class AdapterMode(val label: String, val sourceKind: String) {
    BLE("BLE", "OBD_BLE"),
    MFI("MFi", "OBD_MFI"),
}

enum class AdapterPhase { IDLE, SCANNING, CONNECTING, PROBING, READY, RECORDING, FAILED }

data class AdapterStatus(
    val phase: AdapterPhase = AdapterPhase.IDLE,
    val mode: AdapterMode? = null,
    val devices: Map<String, String> = emptyMap(),
    val message: String = "",
) {
    val canStart: Boolean get() = phase == AdapterPhase.IDLE || phase == AdapterPhase.READY
}

internal const val ADAPTER = "vehicle-adapter"
private const val PERIOD_MS = 100L
private const val DIAGNOSTIC_RPM_PERIOD_US = 5_000L
private const val RPM_PER_CONTEXT_REQUEST = 4
private const val MAX_CONSECUTIVE_MISSES = 20

/** Only standard read requests are allowed. Values leave the decoder in archive units. */
internal enum class ObdPid(val request: String, semantic: String, label: String, unit: String, private val digits: Int,
                           val periodMs: Long = PERIOD_MS) {
    RPM("010C", "engine.rpm", "Обороты двигателя", "rpm", 4),
    SPEED("010D", "vehicle.speed", "Скорость ЭБУ", "m/s", 2),
    AMBIENT("0146", "environment.temperature", "Наружная температура · ЭБУ", "°C", 2, 5_000L),
    BARO("0133", "environment.pressure", "Атмосферное давление · ЭБУ", "hPa", 2, 5_000L),
    VOLTAGE("0142", "ecu.voltage", "Напряжение ЭБУ", "V", 4, 250L),
    COOLANT("0105", "engine.coolantTemperature", "Температура ОЖ", "°C", 2, 5_000L),
    OIL("015C", "engine.oilTemperature", "Температура масла", "°C", 2, 5_000L);

    val channel = ChannelDefinition("adapter.$semantic", ADAPTER, semantic, label, unit, StreamKind.VEHICLE,
        capabilityEvidence = "OBD_RESPONSE_$request", nominalRateHz = 1000.0 / periodMs)

    fun decode(lines: List<String>): Double? {
        // With headers off, differing responses from multiple ECUs cannot be attributed safely.
        val line = lines.distinct().singleOrNull() ?: return null
        if (line.length != 4 + digits || !line.startsWith("41" + request.takeLast(2))) return null
        val bytes = line.drop(4)
        if (!bytes.all { it in '0'..'9' || it in 'A'..'F' }) return null
        val raw = bytes.toInt(16)
        return when (this) {
            RPM -> raw / 4.0
            SPEED -> raw / 3.6
            AMBIENT, COOLANT, OIL -> raw - 40.0
            BARO -> if (raw > 0) raw * 10.0 else null
            VOLTAGE -> raw / 1000.0
        }
    }
}

internal class VLinker(
    private val transports: Map<AdapterMode, AdapterTransport>,
    private val scope: CoroutineScope,
    private val nowUs: () -> Long,
    private val changed: (AdapterStatus) -> Unit,
) {
    val modes: Set<AdapterMode> get() = transports.keys
    private var transport: AdapterTransport? = null
    private var status = AdapterStatus()
        set(value) { field = value; changed(value) }
    private var sink: AdapterSink? = null
    private var job: Job? = null
    private data class Reply(val receivedUs: Long, val lines: List<String>)
    private class Request(val command: String) {
        val result = CompletableDeferred<Reply>()
    }

    private var pending: Request? = null
    private val buffer = StringBuilder()
    private var capture: PhoneCapture? = null
    private var diagnosticLost: (() -> Unit)? = null
    /** Invalid or missing RPM values in completed replies, not a count of lost ECU samples. */
    var diagnosticRpmMisses: Int = 0
        private set
    var supported = emptyList<ObdPid>()
        private set

    fun scan(mode: AdapterMode) {
        val selected = transports[mode] ?: return
        stop()
        transport = selected
        status = AdapterStatus(AdapterPhase.SCANNING, mode)
        val timeoutMessage = when (mode) {
            AdapterMode.BLE -> "Поиск завершён. Проверьте режим BLE адаптера и повторите поиск."
            AdapterMode.MFI -> "Проверьте режим MFi и подключите vLinker MS в настройках Bluetooth iPhone. Повторите поиск."
        }
        job = deadline(30_000, timeoutMessage)
        val callback = AdapterSink(this)
        sink = callback
        selected.scan(callback)
    }

    fun found(id: String, name: String): Boolean {
        if (status.phase != AdapterPhase.SCANNING || id.isBlank()) return false
        if (!name.filter { it.isLetterOrDigit() }.startsWith("vlinkerms", ignoreCase = true)) return false
        if (id !in status.devices) {
            if (status.devices.size >= 16) return false
            val label = name.filterNot { it.isISOControl() }.trim().take(40) + " · " + id.takeLast(5)
            status = status.copy(devices = status.devices + (id to label))
        }
        return true
    }

    fun lost(id: String) {
        if (status.phase == AdapterPhase.SCANNING && id in status.devices) {
            status = status.copy(devices = status.devices - id)
        }
    }

    fun connect(id: String) {
        if (status.phase != AdapterPhase.SCANNING || id !in status.devices) return
        job?.cancel()
        status = status.copy(phase = AdapterPhase.CONNECTING, devices = emptyMap())
        job = deadline(15_000, "Не удалось подключиться к vLinker MS за 15 секунд.")
        transport?.connect(id)
    }

    private fun deadline(ms: Long, reason: String) = scope.launch { delay(ms); fail(reason) }

    fun ready() {
        if (status.phase != AdapterPhase.CONNECTING) return
        job?.cancel()
        status = status.copy(phase = AdapterPhase.PROBING)
        job = scope.launch {
            // MIC3X2X DS 2.3.20 Appendix A. Try CAN first with auto-search, without saving a protocol.
            for (command in listOf("ATD", "ATE0", "ATL0", "ATS0", "ATH0", "ATM0", "ATCAF1", "ATTPA6")) {
                val reply = exchange(command) ?: return@launch
                if (reply.lines != listOf("OK")) {
                    fail("vLinker MS отклонил команду $command.")
                    return@launch
                }
            }
            val verified = mutableListOf<ObdPid>()
            // Don't probe optional diagnostic PIDs in the normal run workflow.
            for (pid in listOf(ObdPid.RPM, ObdPid.SPEED, ObdPid.AMBIENT, ObdPid.BARO)) {
                val reply = exchange(pid.request, 15_000) ?: return@launch
                if (pid.decode(reply.lines) != null) verified.add(pid)
            }
            if (verified.isEmpty()) {
                fail("Нет однозначного ответа ЭБУ по доступным параметрам. Проверьте зажигание.")
                return@launch
            }
            supported = verified
            status = status.copy(phase = AdapterPhase.READY, message = verified.joinToString(" · ") { it.channel.label })
        }
    }

    fun start(owner: PhoneCapture) {
        if (status.phase != AdapterPhase.READY) {
            // The link can drop while the controller is committing its first checkpoint.
            owner.adapterLost(nowUs())
            return
        }
        capture = owner
        status = status.copy(phase = AdapterPhase.RECORDING)
        job = scope.launch {
            var emptyCycles = 0
            val due = supported.associateWith { 0L }.toMutableMap()
            while (true) {
                val cycleStart = nowUs()
                var answered = false
                for (pid in supported) {
                    if (due.getValue(pid) > cycleStart) continue
                    // Keep equal-rate PIDs on the same cycle even when their replies take different times.
                    due[pid] = cycleStart + pid.periodMs * 1000
                    val reply = exchange(pid.request) ?: return@launch
                    val value = pid.decode(reply.lines)
                    owner.vehicle(pid, reply.receivedUs, value)
                    if (value != null) answered = true
                }
                emptyCycles = if (answered) 0 else emptyCycles + 1
                if (emptyCycles >= 3) {
                    fail("ЭБУ перестал возвращать данные.")
                    return@launch
                }
                // No backlog or catch-up burst if the round trip is slower than the target.
                delay(((due.values.min() - nowUs() + 999) / 1000).coerceAtLeast(1L))
            }
        }
    }

    /**
     * Foreground, one outstanding request at a time. Timestamps are monotonic phone
     * microseconds at prompt receipt. They are neither ECU timestamps nor crank angles.
     * The owner supplies the session deadline and calls stop() on backgrounding.
     */
    internal fun startDiagnostics(onValue: (ObdPid, Long, Double) -> Unit, onLost: () -> Unit) {
        check(status.phase == AdapterPhase.READY && ObdPid.RPM in supported) {
            "Подключите адаптер и проверьте доступность оборотов двигателя."
        }
        diagnosticRpmMisses = 0
        diagnosticLost = onLost
        status = status.copy(phase = AdapterPhase.RECORDING, message = "Диагностика · приоритет оборотов двигателя")
        // Assign before starting, even if an immediate transport write fails synchronously.
        job = scope.launch(start = CoroutineStart.LAZY) {
            val context = listOf(ObdPid.VOLTAGE, ObdPid.COOLANT, ObdPid.OIL) + supported.filterNot { it == ObdPid.RPM }
            val due = context.associateWith { 0L }.toMutableMap()
            var misses = 0
            var rpmCount = 0
            while (isActive) {
                val startUs = nowUs()
                val reply = exchange(ObdPid.RPM.request) ?: return@launch
                val rpm = ObdPid.RPM.decode(reply.lines)
                if (rpm == null) {
                    diagnosticRpmMisses++
                    // Allow brief ECU interruptions around cranking without creating zeroes.
                    if (++misses >= MAX_CONSECUTIVE_MISSES) {
                        fail("ЭБУ перестал возвращать обороты двигателя.")
                        return@launch
                    }
                    delay(100)
                    continue
                }
                misses = 0
                onValue(ObdPid.RPM, reply.receivedUs, rpm)
                if (!isActive) return@launch
                // Reserve the cranking window for RPM. At standstill or above cranking
                // speed, interleave at most one overdue context request per four RPMs.
                rpmCount++
                if ((rpm == 0.0 || rpm > 500.0) && rpmCount >= RPM_PER_CONTEXT_REQUEST) {
                    val next = due.minByOrNull { it.value }
                    if (next != null && next.value <= reply.receivedUs) {
                        rpmCount = 0
                        val pid = next.key
                        val extra = exchange(pid.request) ?: return@launch
                        val value = pid.decode(extra.lines)
                        if (value == null) {
                            due.remove(pid) // Don't repeatedly stall RPM for an unavailable channel.
                        } else {
                            val periodMs = if (pid == ObdPid.SPEED) 1_000L else pid.periodMs
                            due[pid] = extra.receivedUs + periodMs * 1_000L
                            onValue(pid, extra.receivedUs, value)
                        }
                    }
                }
                // Bound request rate, yield the main thread, never replay a backlog.
                delay(((startUs + DIAGNOSTIC_RPM_PERIOD_US - nowUs() + 999) / 1000).coerceAtLeast(1L))
            }
        }
        job?.start()
    }

    private suspend fun exchange(command: String, timeoutMs: Long = 3_000): Reply? {
        val request = Request(command)
        pending = request
        if (transport?.write(command + "\r") != true) {
            if (pending !== request) return null // The native transport already signalled failure.
            fail("Не удалось передать запрос $command по ${status.mode?.label}.")
            return null
        }
        val reply = withTimeoutOrNull(timeoutMs) { request.result.await() }
        pending = null
        if (reply == null) {
            // A late prompt cannot be safely matched to another request on this connection.
            val hint = if (command == "ATD" && status.mode == AdapterMode.MFI)
                "Канал MFi открыт, но адаптер не подтвердил первую команду. Закройте другие OBD-приложения."
                else "Проверьте питание адаптера и зажигание."
            fail("Нет ответа на $command. $hint")
            return null
        }
        return reply
    }

    fun received(value: String) {
        val request = pending ?: return
        if (buffer.length + value.length > 1024) return fail("Слишком длинный ответ vLinker MS.")
        buffer.append(value)
        val end = buffer.indexOf('>')
        if (end < 0) return
        if (buffer.substring(end + 1).isNotBlank()) return fail("Нарушена последовательность ответов vLinker MS.")
        val receivedUs = nowUs()
        val lines = buffer.substring(0, end).lineSequence().map {
            it.uppercase().replace(" ", "").trim().removePrefix("SEARCHING...")
        }.filter { it.isNotEmpty() && it != request.command }.toList()
        buffer.clear()
        pending = null
        request.result.complete(Reply(receivedUs, lines))
    }

    fun fail(message: String) {
        capture?.adapterLost(nowUs())
        val onLost = diagnosticLost
        stop(AdapterStatus(AdapterPhase.FAILED, status.mode, message = message))
        onLost?.invoke()
    }

    fun stop(next: AdapterStatus = AdapterStatus()) {
        val active = sink
        active?.active = false
        sink = null
        job?.cancel()
        job = null
        pending = null
        buffer.clear()
        capture = null
        diagnosticLost = null
        supported = emptyList()
        transport?.stop()
        transport = null
        status = next
    }
}
