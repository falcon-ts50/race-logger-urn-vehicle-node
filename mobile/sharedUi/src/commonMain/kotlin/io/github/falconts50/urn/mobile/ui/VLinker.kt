package io.github.falconts50.urn.mobile.ui

import io.github.falconts50.urn.mobile.core.ChannelDefinition
import io.github.falconts50.urn.mobile.core.StreamKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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

/** Only standard read requests are allowed. Values leave the decoder in archive units. */
internal enum class ObdPid(val request: String, semantic: String, label: String, unit: String, private val digits: Int,
                           val periodMs: Long = PERIOD_MS) {
    RPM("010C", "engine.rpm", "Обороты двигателя", "rpm", 4),
    SPEED("010D", "vehicle.speed", "Скорость ЭБУ", "m/s", 2),
    AMBIENT("0146", "environment.temperature", "Наружная температура · ЭБУ", "°C", 2, 5_000L),
    BARO("0133", "environment.pressure", "Атмосферное давление · ЭБУ", "hPa", 2, 5_000L);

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
            AMBIENT -> raw - 40.0
            BARO -> if (raw > 0) raw * 10.0 else null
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
    private var pending: CompletableDeferred<String>? = null
    private val buffer = StringBuilder()
    private var capture: PhoneCapture? = null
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
                val lines = exchange(command) ?: return@launch
                if (lines != listOf("OK")) {
                    fail("vLinker MS отклонил команду $command.")
                    return@launch
                }
            }
            val verified = mutableListOf<ObdPid>()
            for (pid in ObdPid.entries) {
                val lines = exchange(pid.request, 15_000) ?: return@launch
                if (pid.decode(lines) != null) verified.add(pid)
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
                    val lines = exchange(pid.request) ?: return@launch
                    val value = pid.decode(lines)
                    owner.vehicle(pid, nowUs(), value)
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

    private suspend fun exchange(command: String, timeoutMs: Long = 3_000): List<String>? {
        val reply = CompletableDeferred<String>()
        pending = reply
        if (transport?.write(command + "\r") != true) {
            if (pending !== reply) return null // The native transport already signalled failure.
            fail("Не удалось передать запрос $command по ${status.mode?.label}.")
            return null
        }
        val raw = withTimeoutOrNull(timeoutMs) { reply.await() }
        pending = null
        if (raw == null) {
            // A late prompt cannot be safely matched to another request on this connection.
            val hint = if (command == "ATD" && status.mode == AdapterMode.MFI)
                "Канал MFi открыт, но адаптер не подтвердил первую команду. Закройте другие OBD-приложения."
                else "Проверьте питание адаптера и зажигание."
            fail("Нет ответа на $command. $hint")
            return null
        }
        return raw.lineSequence().map {
            it.uppercase().replace(" ", "").trim().removePrefix("SEARCHING...")
        }.filter { it.isNotEmpty() && it != command }.toList()
    }

    fun received(value: String) {
        val reply = pending ?: return
        if (buffer.length + value.length > 1024) return fail("Слишком длинный ответ vLinker MS.")
        buffer.append(value)
        val end = buffer.indexOf('>')
        if (end < 0) return
        if (buffer.substring(end + 1).isNotBlank()) return fail("Нарушена последовательность ответов vLinker MS.")
        val raw = buffer.substring(0, end)
        buffer.clear()
        pending = null
        reply.complete(raw)
    }

    fun fail(message: String) {
        capture?.adapterLost(nowUs())
        stop(AdapterStatus(AdapterPhase.FAILED, status.mode, message = message))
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
        supported = emptyList()
        transport?.stop()
        transport = null
        status = next
    }
}
