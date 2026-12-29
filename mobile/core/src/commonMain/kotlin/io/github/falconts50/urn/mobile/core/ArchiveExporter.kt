package io.github.falconts50.urn.mobile.core

import kotlinx.serialization.encodeToString

/** Portable exchange archive, independent of platform-specific files and share sheets. */
object ArchiveExporter {
    fun export(session: RecordedSession): ByteArray = StoredZip.encode(entries(session))

    fun entries(session: RecordedSession): Map<String, ByteArray> = buildEntries(session.withoutIosUptime())

    private fun buildEntries(session: RecordedSession): Map<String, ByteArray> {
        require(session.manifest.status != SessionStatus.IN_PROGRESS) { "Finalize or recover the session before exporting" }
        session.validate()
        val entries = linkedMapOf<String, ByteArray>()
        fun text(name: String, contents: String) { entries[name] = contents.encodeToByteArray() }
        text("manifest.json", CoreJson.format.encodeToString(session.manifest))
        text("channels.json", CoreJson.format.encodeToString(session.channels))
        for ((stream, filename) in listOf(StreamKind.MOTION to "motion.csv", StreamKind.LOCATION to "location.csv", StreamKind.VEHICLE to "vehicle.csv")) {
            val ids = session.channels.filter { it.stream == stream }.map { it.id }.toSet()
            if (stream == StreamKind.VEHICLE && ids.isEmpty()) continue
            text(filename, buildString {
                append("time_us,source_time_us,received_time_us,clock_id,channel_id,source_id,number_value,boolean_value,quality\n")
                session.samples.filter { it.channelId in ids }.forEach { sample ->
                    append(csv(listOf(sample.timeUs.toString(), sample.sourceTimeUs.toString(), sample.receivedTimeUs.toString(),
                        sample.clockId, sample.channelId, sample.sourceId, sample.value?.toString().orEmpty(),
                        sample.booleanValue?.toString().orEmpty(), sample.quality.name)))
                    append('\n')
                }
            })
        }
        text("events.csv", buildString {
            append("time_us,kind,source_id,state,detail\n")
            session.events.forEach {
                append(csv(listOf(it.timeUs.toString(), it.kind, it.sourceId.orEmpty(), it.state?.name.orEmpty(), it.detail.orEmpty())))
                append('\n')
            }
        })
        text("diagnostics.json", CoreJson.format.encodeToString(session.diagnostics))
        val provenance = if (session.manifest.testFixture) """
            TEST FIXTURE: the session includes synthetic observations, not a validated physical run.
            M0 demo sessions access no physical sensors or automotive adapters.
            Generated WGS84 positions are centred on 0,0 and do not describe the selected venue.
            In M0 the duration and timestamps describe a deterministic synthetic timeline.
            Metadata names are user-selected snapshots; they do not make samples real measurements.
        """.trimIndent() else """
            Device capture: consult each source and channel descriptor for provenance and quality.
            Source availability and sample quality must be considered separately.
        """.trimIndent()
        val context = buildString {
            if (session.manifest.sources.any { it.kind == "OBD_BLE" || it.kind == "OBD_MFI" }) {
                appendLine("Mode 01 OBD timestamps use the phone clock at reply completion. ECU observation time is unknown.")
                appendLine("OBD nominal rates are polling targets. Actual counts include valid responses only.")
            }
            if (session.manifest.sources.any { it.kind == "PHONE_ENVIRONMENT" }) {
                appendLine("Phone environmental sensors measure conditions at the phone, potentially inside a cabin.")
            }
            if (session.manifest.sources.any { it.kind == "WEATHER_MODEL" }) {
                appendLine("Weather data by Open-Meteo (https://open-meteo.com/), CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/).")
                appendLine("Selected model fields at rounded coordinates. Source time is model Unix time, run time is receipt.")
            }
        }
        text("README.txt", provenance + "\n" + context + "\n" + """
            Race Logger URN mobile archive, schema 1
            Text: UTF-8. CSV: comma-separated, dot decimal separator, quoted fields where needed.
            Normalized and receipt timestamps: microseconds from session start. Source timestamps
            belong to the named source clock. M0 synthetic clocks deliberately coincide.
            Each row is one typed observation. Empty numeric/boolean columns indicate the other type,
            not a missing value. Missing observations have no rows. No interpolation or zero fill.
            M0 fixture rates: motion 10 Hz, position 1 Hz, vehicle 5 Hz when connected; these do not
            predict device or adapter performance. M0 fixture adapter gap: [20 s, 30 s).
            Acceleration: m/s2; speed: m/s; angular speed: rad/s; steering wheel angle: rad;
            engine speed: rpm; accelerator pedal: percent; brake PRESSURE: bar; position: degrees.
            Fixture vehicle axes: x forward, y left, z up. The fixture knows its own axes;
            this is not a physically tested phone calibration algorithm. Other sources declare frames.
            ABS/ESC intervention channels are distinct from enabled/disabled mode channels.
            manifest.json contains car/venue/layout snapshots, platform, source list, completion state.
            channels.json describes semantic identities, units, nominal rates and capability evidence.
            events.csv records source changes and stop reasons; diagnostics.json records actual counts.
            An INTERRUPTED archive preserves only the last durable checkpoint. Its unsaved tail is unknown.
            checksums.sha256 lists SHA-256 for every other entry; ZIP entries also have CRC-32.
            Desktop import requires the URN mobile schema reader; this is not a legacy game CSV.
        """.trimIndent() + "\n")
        text("checksums.sha256", entries.entries.joinToString("\n", postfix = "\n") { (name, bytes) -> "${Sha256.hex(bytes)}  $name" })
        return entries
    }

    private fun csv(fields: List<String>): String = fields.joinToString(",") { field ->
        if (field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"${field.replace("\"", "\"\"")}\"" else field
    }
}

/** Minimal ZIP32 writer: UTF-8 filenames, STORE entries, stable DOS timestamps (1980-01-01). */
internal object StoredZip {
    fun encode(entries: Map<String, ByteArray>): ByteArray {
        require(entries.size <= 65_535)
        val output = ByteSink()
        data class Entry(val name: ByteArray, val size: Int, val crc: Int, val offset: Int)
        val directory = mutableListOf<Entry>()
        for ((name, data) in entries) {
            require(name.isNotEmpty() && !name.startsWith('/') && name.split('/').none { it == ".." })
            val filename = name.encodeToByteArray()
            require(filename.size <= 65_535)
            val entry = Entry(filename, data.size, Crc32.calculate(data), output.size)
            directory += entry
            output.u32(0x04034b50); output.u16(20); output.u16(0x0800); output.u16(0)
            output.u16(0); output.u16(33); output.u32(entry.crc)
            output.u32(data.size); output.u32(data.size); output.u16(filename.size); output.u16(0)
            output.bytes(filename); output.bytes(data)
        }
        val start = output.size
        for (entry in directory) {
            output.u32(0x02014b50); output.u16(20); output.u16(20); output.u16(0x0800); output.u16(0)
            output.u16(0); output.u16(33); output.u32(entry.crc); output.u32(entry.size); output.u32(entry.size)
            output.u16(entry.name.size); output.u16(0); output.u16(0); output.u16(0); output.u16(0)
            output.u32(0); output.u32(entry.offset); output.bytes(entry.name)
        }
        val directorySize = output.size - start
        output.u32(0x06054b50); output.u16(0); output.u16(0); output.u16(directory.size); output.u16(directory.size)
        output.u32(directorySize); output.u32(start); output.u16(0)
        return output.result()
    }
}

private class ByteSink {
    private var buffer = ByteArray(4096)
    var size = 0
        private set

    fun u16(value: Int) { byte(value); byte(value ushr 8) }
    fun u32(value: Int) { u16(value); u16(value ushr 16) }
    private fun byte(value: Int) {
        reserve(1)
        buffer[size++] = value.toByte()
    }
    fun bytes(value: ByteArray) {
        reserve(value.size)
        value.copyInto(buffer, size)
        size += value.size
    }
    private fun reserve(count: Int) {
        require(count <= Int.MAX_VALUE - size) { "Archive exceeds ZIP32 writer capacity" }
        val required = size + count
        if (required > buffer.size) buffer = buffer.copyOf(maxOf(required, (buffer.size.toLong() * 2).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()))
    }
    fun result(): ByteArray = buffer.copyOf(size)
}

internal object Crc32 {
    fun calculate(bytes: ByteArray): Int {
        var crc = -1
        for (byte in bytes) {
            crc = crc xor (byte.toInt() and 255)
            repeat(8) { crc = (crc ushr 1) xor (if (crc and 1 != 0) 0xedb88320.toInt() else 0) }
        }
        return crc.inv()
    }
}

/** SHA-256 with 32-bit modular arithmetic, used for integrity, not authentication. */
internal object Sha256 {
    private val constants = intArrayOf(
        0x428a2f98, 0x71374491, 0xb5c0fbcf.toInt(), 0xe9b5dba5.toInt(), 0x3956c25b, 0x59f111f1, 0x923f82a4.toInt(), 0xab1c5ed5.toInt(),
        0xd807aa98.toInt(), 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe.toInt(), 0x9bdc06a7.toInt(), 0xc19bf174.toInt(),
        0xe49b69c1.toInt(), 0xefbe4786.toInt(), 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152.toInt(), 0xa831c66d.toInt(), 0xb00327c8.toInt(), 0xbf597fc7.toInt(), 0xc6e00bf3.toInt(), 0xd5a79147.toInt(), 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e.toInt(), 0x92722c85.toInt(),
        0xa2bfe8a1.toInt(), 0xa81a664b.toInt(), 0xc24b8b70.toInt(), 0xc76c51a3.toInt(), 0xd192e819.toInt(), 0xd6990624.toInt(), 0xf40e3585.toInt(), 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814.toInt(), 0x8cc70208.toInt(), 0x90befffa.toInt(), 0xa4506ceb.toInt(), 0xbef9a3f7.toInt(), 0xc67178f2.toInt(),
    )

    fun hex(input: ByteArray): String {
        val size = ((input.size.toLong() + 9 + 63) / 64) * 64
        require(size <= Int.MAX_VALUE)
        val padded = ByteArray(size.toInt())
        input.copyInto(padded)
        padded[input.size] = 0x80.toByte()
        val bitLength = input.size.toLong() * 8
        for (i in 0..7) padded[padded.lastIndex - i] = (bitLength ushr (8 * i)).toByte()
        val hash = intArrayOf(0x6a09e667, 0xbb67ae85.toInt(), 0x3c6ef372, 0xa54ff53a.toInt(), 0x510e527f, 0x9b05688c.toInt(), 0x1f83d9ab, 0x5be0cd19)
        val words = IntArray(64)
        var offset = 0
        while (offset < padded.size) {
            for (i in 0..15) {
                val start = offset + i * 4
                words[i] = ((padded[start].toInt() and 255) shl 24) or ((padded[start + 1].toInt() and 255) shl 16) or
                    ((padded[start + 2].toInt() and 255) shl 8) or (padded[start + 3].toInt() and 255)
            }
            for (i in 16..63) {
                val a = words[i - 15]
                val b = words[i - 2]
                words[i] = words[i - 16] + (rotate(a, 7) xor rotate(a, 18) xor (a ushr 3)) + words[i - 7] +
                    (rotate(b, 17) xor rotate(b, 19) xor (b ushr 10))
            }
            var a = hash[0]; var b = hash[1]; var c = hash[2]; var d = hash[3]
            var e = hash[4]; var f = hash[5]; var g = hash[6]; var h = hash[7]
            for (i in 0..63) {
                val t1 = h + (rotate(e, 6) xor rotate(e, 11) xor rotate(e, 25)) + ((e and f) xor (e.inv() and g)) + constants[i] + words[i]
                val t2 = (rotate(a, 2) xor rotate(a, 13) xor rotate(a, 22)) + ((a and b) xor (a and c) xor (b and c))
                h = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2
            }
            hash[0] += a; hash[1] += b; hash[2] += c; hash[3] += d
            hash[4] += e; hash[5] += f; hash[6] += g; hash[7] += h
            offset += 64
        }
        return buildString(64) {
            val digits = "0123456789abcdef"
            for (value in hash) for (shift in 7 downTo 0) append(digits[(value ushr (shift * 4)) and 15])
        }
    }

    private fun rotate(value: Int, distance: Int): Int = (value ushr distance) or (value shl (32 - distance))
}
