@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.falconts50.urn.mobile.ui

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeDirectory
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSLocale
import platform.Foundation.NSNumber
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionDataDelegateProtocol
import platform.Foundation.NSURLSessionDataTask
import platform.Foundation.NSURLSessionTask
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController
import platform.darwin.NSObject
import platform.posix.memcpy
import kotlin.coroutines.resume

class IosAppPlatform(
    override val sensors: PhoneSensors,
    override val ble: AdapterTransport,
    override val mfi: AdapterTransport,
    private val presenter: () -> UIViewController?,
) : AppPlatform {
    override val platformName: String = "IOS"
    override val mfiSigningWarning: String? = NSBundle.mainBundle.bundleIdentifier?.let { actual ->
        if (actual == "io.github.falconts50.urn.mobile") null
        else "После подписи Bundle ID — $actual. Для MFi у Vgate зарегистрирован io.github.falconts50.urn.mobile."
    }
    private val storageMutex = Mutex()
    private val documents: String =
        NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).first() as String

    override fun newId(): String = NSUUID().UUIDString.lowercase()
    override fun epochMillis(): Long = (NSDate().timeIntervalSince1970 * 1_000.0).toLong()
    override fun monotonicMicros(): Long = (NSProcessInfo.processInfo.systemUptime * 1_000_000.0).toLong()
    override fun formatTimestamp(epochMillis: Long): String = NSDateFormatter().apply {
        locale = NSLocale(localeIdentifier = "ru_RU")
        dateFormat = "dd.MM.yyyy HH:mm"
    }.stringFromDate(NSDate.dateWithTimeIntervalSince1970(epochMillis / 1_000.0))

    override suspend fun fetchWeather(url: String): String? {
        if (!url.startsWith("https://api.open-meteo.com/v1/forecast?")) return null
        val endpoint = NSURL.URLWithString(url) ?: return null
        return suspendCancellableCoroutine { continuation ->
            val configuration = NSURLSessionConfiguration.ephemeralSessionConfiguration().apply {
                URLCache = null
            }
            // NSURLSession serializes these callbacks on its own queue. Refuse redirects
            // and enforce the body limit while receiving data, before decoding UTF-8.
            val delegate = object : NSObject(), NSURLSessionDataDelegateProtocol {
                private val bytes = ByteArray(64 * 1024)
                private var size = 0
                private var overflow = false

                override fun URLSession(
                    session: NSURLSession,
                    task: NSURLSessionTask,
                    willPerformHTTPRedirection: NSHTTPURLResponse,
                    newRequest: NSURLRequest,
                    completionHandler: (NSURLRequest?) -> Unit,
                ) = completionHandler(null)

                override fun URLSession(session: NSURLSession, dataTask: NSURLSessionDataTask, didReceiveData: NSData) {
                    if (overflow || didReceiveData.length == 0uL) return
                    if (didReceiveData.length > (bytes.size - size).toULong()) {
                        overflow = true
                        dataTask.cancel()
                        return
                    }
                    bytes.usePinned { memcpy(it.addressOf(size), didReceiveData.bytes, didReceiveData.length) }
                    size += didReceiveData.length.toInt()
                }

                override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) {
                    val status = (task.response as? NSHTTPURLResponse)?.statusCode
                    val body = if (didCompleteWithError == null && status == 200L && !overflow && size > 0) {
                        runCatching { bytes.decodeToString(endIndex = size, throwOnInvalidSequence = true) }.getOrNull()
                    } else null
                    continuation.resume(body)
                }
            }
            val session = NSURLSession.sessionWithConfiguration(configuration, delegate, null)
            val task = session.dataTaskWithURL(endpoint)
            continuation.invokeOnCancellation { task.cancel() }
            task.resume()
            session.finishTasksAndInvalidate()
        }
    }

    override suspend fun readText(name: String): String? = withContext(Dispatchers.Default) {
        storageMutex.withLock {
            val path = safePath("records", name)
            if (!NSFileManager.defaultManager.fileExistsAtPath(path)) return@withLock null
            val data = NSData.dataWithContentsOfFile(path)
                ?: error("Не удалось прочитать файл записи")
            data.toByteArray().decodeToString(throwOnInvalidSequence = true)
        }
    }

    override suspend fun writeText(name: String, contents: String) = withContext(Dispatchers.Default) {
        storageMutex.withLock {
            writeAtomically(safePath("records", name), contents.encodeToByteArray())
        }
    }

    override suspend fun shareArchive(fileName: String, bytes: ByteArray): String {
        require(fileName.endsWith(".zip")) { "Архив должен иметь расширение .zip" }
        val path = withContext(Dispatchers.Default) {
            storageMutex.withLock {
                safePath("exports", fileName).also { writeAtomically(it, bytes) }
            }
        }
        presentFiles(listOf(path))
        return "Открыто меню «Поделиться». Копия архива доступна в «Файлы» → Race Logger URN → exports."
    }

    override suspend fun dataFiles(): DataFiles = withContext(Dispatchers.Default) {
        storageMutex.withLock {
            DataFiles(fileSizes("records"), fileSizes("exports"), fileSizes("diagnostics"))
        }
    }

    override suspend fun writeDiagnostic(name: String, contents: String) = withContext(Dispatchers.Default) {
        require(diagnosticFileName.matches(name)) { "Некорректное имя файла диагностики" }
        storageMutex.withLock {
            writeAtomically(safePath("diagnostics", name), contents.encodeToByteArray())
        }
    }

    override suspend fun deleteDiagnostic(name: String) = remove("diagnostics", name, diagnosticFileName)
    override suspend fun deleteExport(name: String) = remove("exports", name, runExportFileName)
    override suspend fun deleteRecord(name: String) = remove("records", name, runRecordFileName)

    private suspend fun remove(directory: String, name: String, pattern: Regex) = withContext(Dispatchers.Default) {
        storageMutex.withLock {
            val path = existingPath(directory, name, pattern)
            check(NSFileManager.defaultManager.removeItemAtPath(path, error = null)) {
                "Не удалось удалить файл: $name"
            }
        }
    }

    override suspend fun shareDiagnostics(names: List<String>): String {
        require(names.isNotEmpty()) { "Нет файлов для передачи" }
        val paths = withContext(Dispatchers.Default) {
            storageMutex.withLock {
                names.distinct().map { existingPath("diagnostics", it, diagnosticFileName) }
            }
        }
        presentFiles(paths)
        return "Открыто меню «Поделиться». Проверьте получение файлов на компьютере перед удалением."
    }

    private suspend fun presentFiles(paths: List<String>) = withContext(Dispatchers.Main) {
        var host = presenter() ?: error("Не удалось открыть меню обмена")
        while (host.presentedViewController != null) host = host.presentedViewController!!
        val sheet = UIActivityViewController(
            activityItems = paths.map { NSURL.fileURLWithPath(it) },
            applicationActivities = null,
        )
        // iPad requires a popover anchor; the same path also works on iPhone.
        sheet.popoverPresentationController?.sourceView = host.view
        sheet.popoverPresentationController?.sourceRect = host.view.bounds
        host.presentViewController(sheet, animated = true, completion = null)
    }

    private fun fileSizes(directory: String): Map<String, Long> = buildMap {
        val folder = ensureDirectory(directory)
        val manager = NSFileManager.defaultManager
        val entries = manager.contentsOfDirectoryAtPath(folder, error = null)
            ?: error("Не удалось прочитать каталог $directory")
        for (entry in entries) {
            val name = entry as? String ?: error("Не удалось прочитать имя файла")
            val attrs = manager.attributesOfItemAtPath("$folder/$name", error = null)
                ?: error("Не удалось прочитать сведения о файле: $name")
            if (attrs[NSFileType] == NSFileTypeRegular) {
                val size = (attrs[NSFileSize] as? NSNumber)?.longLongValue
                    ?: error("Не удалось определить размер файла: $name")
                put(name, size)
            }
        }
    }

    private fun existingPath(directory: String, name: String, pattern: Regex): String {
        require(pattern.matches(name)) { "Некорректное имя файла" }
        val path = safePath(directory, name)
        val attrs = NSFileManager.defaultManager.attributesOfItemAtPath(path, error = null)
        check(attrs?.get(NSFileType) == NSFileTypeRegular) { "Файл недоступен: $name" }
        return path
    }

    private fun ensureDirectory(directory: String): String {
        val folder = "$documents/$directory"
        val manager = NSFileManager.defaultManager
        val created = manager.createDirectoryAtPath(
            path = folder,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
        check(created) { "Не удалось создать каталог записей" }
        val attrs = manager.attributesOfItemAtPath(folder, error = null)
        check(attrs?.get(NSFileType) == NSFileTypeDirectory) { "Недоступен каталог $directory" }
        return folder
    }

    private fun safePath(directory: String, name: String): String {
        require(storageLeafName.matches(name) || (directory == "diagnostics" && diagnosticFileName.matches(name))) {
            "Некорректное имя файла"
        }
        return "${ensureDirectory(directory)}/$name"
    }

    private fun writeAtomically(path: String, bytes: ByteArray) {
        val data = if (bytes.isEmpty()) NSData() else bytes.usePinned {
            NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong())
        }
        check(data.writeToFile(path, atomically = true)) { "Не удалось сохранить файл записи" }
    }

    private fun NSData.toByteArray(): ByteArray {
        check(length <= Int.MAX_VALUE.toULong()) { "Файл слишком велик" }
        return ByteArray(length.toInt()).also { result ->
            if (result.isNotEmpty()) result.usePinned { memcpy(it.addressOf(0), bytes, length) }
        }
    }
}
