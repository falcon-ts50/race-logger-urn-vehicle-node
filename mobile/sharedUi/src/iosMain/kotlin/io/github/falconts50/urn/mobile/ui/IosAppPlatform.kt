@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.falconts50.urn.mobile.ui

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSLocale
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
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
import platform.posix.memcpy

class IosAppPlatform(override val sensors: PhoneSensors, private val presenter: () -> UIViewController?) : AppPlatform {
    override val platformName: String = "IOS"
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
        withContext(Dispatchers.Main) {
            var host = presenter() ?: error("Не удалось открыть меню обмена")
            while (host.presentedViewController != null) host = host.presentedViewController!!
            val sheet = UIActivityViewController(
                activityItems = listOf(NSURL.fileURLWithPath(path)),
                applicationActivities = null,
            )
            // iPad requires a popover anchor; the same path also works on iPhone.
            sheet.popoverPresentationController?.sourceView = host.view
            sheet.popoverPresentationController?.sourceRect = host.view.bounds
            host.presentViewController(sheet, animated = true, completion = null)
        }
        return "Открыто меню «Поделиться». Копия архива доступна в «Файлы» → Race Logger URN → exports."
    }

    private fun safePath(directory: String, name: String): String {
        require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}"))) {
            "Некорректное имя файла"
        }
        val folder = "$documents/$directory"
        val created = NSFileManager.defaultManager.createDirectoryAtPath(
            path = folder,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
        check(created) { "Не удалось создать каталог записей" }
        return "$folder/$name"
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
