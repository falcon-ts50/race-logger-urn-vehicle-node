package io.github.falconts50.urn.mobile.core

import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ArchiveInteropTest {
    @Test
    fun zipIsReadableByJdkAndAllChecksumsMatchIndependentDigest() {
        val session = demo(DemoScenario.EXTENDED_ADAPTER).finish(60_000)
        val expected = ArchiveExporter.entries(session)
        val seen = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(ArchiveExporter.export(session))).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                seen[entry.name] = zip.readBytes()
                zip.closeEntry() // JDK validates STORE size and CRC when the entry is consumed.
            }
        }
        assertEquals(expected.keys, seen.keys)
        expected.forEach { (name, bytes) -> assertContentEquals(bytes, seen.getValue(name)) }
        val checksums = seen.getValue("checksums.sha256").decodeToString().trim().lines()
        assertEquals(seen.size - 1, checksums.size)
        for (line in checksums) {
            val name = line.substring(66)
            val digest = MessageDigest.getInstance("SHA-256").digest(seen.getValue(name)).joinToString("") { "%02x".format(it) }
            assertEquals(digest, line.take(64))
        }
    }

    @Test
    fun writePortableFixturesForIndependentValidator() {
        val directory = File("build/fixtures").also { it.mkdirs() }
        for ((scenario, name) in listOf(DemoScenario.PHONE_ONLY to "phone", DemoScenario.PARTIAL_ADAPTER to "partial", DemoScenario.EXTENDED_ADAPTER to "extended")) {
            val session = demo(scenario).finish(60_000)
            File(directory, "$name.zip").writeBytes(ArchiveExporter.export(session))
            File(directory, "$name.session.json").writeText(CoreJson.encodeSession(session))
        }
        val metadata = testMetadata()
        val catalog = ProfileCatalog(listOf(metadata.vehicle), listOf(metadata.venue), listOf(metadata.layout),
            metadata.vehicle.id, metadata.venue.id, mapOf(metadata.venue.id to metadata.layout.id))
        File(directory, "catalog.json").writeText(CoreJson.encodeCatalog(catalog))
        assertNotNull(catalog.selectedMetadata())
        assertTrue(File(directory, "extended.zip").length() > 0)
    }
}
