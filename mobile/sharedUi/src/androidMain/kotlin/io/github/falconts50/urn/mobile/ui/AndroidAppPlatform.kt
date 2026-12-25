package io.github.falconts50.urn.mobile.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.AtomicFile
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Local, private storage. Sharing grants access to one exported archive, not all recordings. */
class AndroidAppPlatform(
    private val context: Context,
    override val sensors: PhoneSensors,
    override val ble: AdapterTransport,
) : AppPlatform {
    override val platformName: String = "ANDROID"
    private val storageMutex = Mutex()
    private val records = File(context.filesDir, "records")
    private val exports = File(context.filesDir, "exports")

    override fun newId(): String = UUID.randomUUID().toString()
    override fun epochMillis(): Long = System.currentTimeMillis()
    override fun monotonicMicros(): Long = SystemClock.elapsedRealtimeNanos() / 1_000L
    override fun formatTimestamp(epochMillis: Long): String =
        DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
            .format(Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()))

    override suspend fun fetchWeather(url: String): String? = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://api.open-meteo.com/v1/forecast?")) return@withContext null
        try {
            val request = URL(url).openConnection() as HttpsURLConnection
            try {
                request.instanceFollowRedirects = false
                request.useCaches = false
                request.connectTimeout = 3_000
                request.readTimeout = 3_000
                if (request.responseCode != HttpsURLConnection.HTTP_OK) return@withContext null
                // Bound the actual response even when Content-Length is absent or compressed.
                val bytes = ByteArray(64 * 1024 + 1)
                var size = 0
                request.inputStream.use { input ->
                    while (size < bytes.size) {
                        ensureActive()
                        val count = input.read(bytes, size, bytes.size - size)
                        if (count < 0) break
                        size += count
                    }
                }
                if (size in 1 until bytes.size) bytes.decodeToString(0, size, throwOnInvalidSequence = true) else null
            } finally {
                request.disconnect()
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    override suspend fun readText(name: String): String? = withContext(Dispatchers.IO) {
        storageMutex.withLock {
            val file = safeFile(records, name)
            val atomic = AtomicFile(file)
            if (!file.exists() && !File(file.path + ".bak").exists()) null
            else atomic.openRead().use { it.readBytes().decodeToString(throwOnInvalidSequence = true) }
        }
    }

    override suspend fun writeText(name: String, contents: String) = withContext(Dispatchers.IO) {
        storageMutex.withLock {
            writeAtomically(safeFile(records, name), contents.toByteArray(Charsets.UTF_8))
        }
    }

    override suspend fun shareArchive(fileName: String, bytes: ByteArray): String {
        require(fileName.endsWith(".zip")) { "Архив должен иметь расширение .zip" }
        val archive = withContext(Dispatchers.IO) {
            storageMutex.withLock {
                safeFile(exports, fileName).also { writeAtomically(it, bytes) }
            }
        }
        withContext(Dispatchers.Main) {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", archive)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("Заезд Race Logger URN", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(send, "Передать архив заезда"))
        }
        return "Открыто меню «Поделиться». Архив также сохранён внутри приложения."
    }

    private fun safeFile(directory: File, name: String): File {
        require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}"))) {
            "Некорректное имя файла"
        }
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Не удалось создать каталог записей")
        }
        return File(directory, name)
    }

    private fun writeAtomically(file: File, bytes: ByteArray) {
        val atomic = AtomicFile(file)
        val output = atomic.startWrite()
        try {
            output.write(bytes)
            atomic.finishWrite(output)
        } catch (error: Throwable) {
            atomic.failWrite(output)
            throw error
        }
    }
}
