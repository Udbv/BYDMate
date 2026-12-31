package com.bydmate.app.data.backup

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private const val DOWNLOAD_BUFFER = 32 * 1024
private val ZIP_SIGNATURE = byteArrayOf('P'.code.toByte(), 'K'.code.toByte())

/** The file of this name and size already in [dir]; null when unknown or not there. */
internal fun downloaded(dir: File, name: String, size: Long?): File? =
    size?.let { downloadTarget(dir, name, it) }?.takeIf { it.isFile }

/**
 * Streams [transfer] into [target] by way of `<name>.part`. Throws [TelegramSinkException]; the
 * `.part` is gone afterwards whatever happened, a cancelled coroutine included.
 */
internal suspend fun fetchFile(transfer: Call, target: File, expected: Long?, onProgress: (Long, Long?) -> Unit) {
    coroutineScope {
        // A blocking read does not notice a cancelled coroutine; cancelling the call breaks it.
        val canceller = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                transfer.cancel()
            }
        }
        try {
            withContext(Dispatchers.IO) { save(transfer, target, expected, onProgress) }
        } catch (e: TelegramSinkException) {
            throw e
        } catch (e: IOException) {
            ensureActive()
            throw TelegramSinkException(TelegramError.NO_NETWORK, cause = e)
        } finally {
            canceller.cancel()
        }
    }
}

private fun CoroutineScope.save(transfer: Call, target: File, expected: Long?, onProgress: (Long, Long?) -> Unit) {
    val part = File(target.parentFile, target.name + ".part")
    try {
        transfer.execute().use { response -> writePart(response, part, expected, onProgress) }
        if (target.extension.equals("apk", ignoreCase = true) && !startsWithZipSignature(part)) {
            refuse(TelegramError.BAD_FILE)
        }
        disk {
            if (target.exists()) throw IOException("target appeared")
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        }
    } finally {
        part.delete()
    }
}

private fun CoroutineScope.writePart(
    response: Response,
    part: File,
    expected: Long?,
    onProgress: (Long, Long?) -> Unit,
) {
    if (!response.isSuccessful) refuse(TelegramError.HTTP, response.code)
    val input = response.body?.byteStream() ?: refuse(TelegramError.BAD_RESPONSE)
    val limit = expected ?: TelegramBackupSink.MAX_DOWNLOAD_BYTES
    var total = 0L
    disk {
        part.parentFile?.mkdirs()
        FileOutputStream(part)
    }.use { out ->
        val buffer = ByteArray(DOWNLOAD_BUFFER)
        var read = input.read(buffer)
        while (read >= 0) {
            ensureActive()
            total += read
            if (total > limit) refuse(TelegramError.BAD_RESPONSE)
            disk { out.write(buffer, 0, read) }
            onProgress(total, expected)
            read = input.read(buffer)
        }
        disk { out.fd.sync() }
    }
    if (expected != null && total != expected) refuse(TelegramError.BAD_RESPONSE)
}

private fun startsWithZipSignature(file: File): Boolean = disk {
    file.inputStream().use { input ->
        val head = ByteArray(ZIP_SIGNATURE.size)
        input.read(head) == head.size && head.contentEquals(ZIP_SIGNATURE)
    }
}

private fun refuse(error: TelegramError, httpCode: Int? = null): Nothing = throw TelegramSinkException(error, httpCode)

/** A disk step of a download: its failure is the storage's, not the network's. */
private inline fun <T> disk(block: () -> T): T = try {
    block()
} catch (e: IOException) {
    throw TelegramSinkException(TelegramError.SAVE_FAILED, cause = e)
}
