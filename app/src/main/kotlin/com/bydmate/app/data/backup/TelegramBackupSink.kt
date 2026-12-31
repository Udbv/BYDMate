package com.bydmate.app.data.backup

import android.util.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Why a Telegram Bot API call failed; the UI turns it into a localized text. */
enum class TelegramError {
    BAD_TOKEN, NO_NETWORK, NO_CHAT, TOO_LARGE, WEBHOOK, BAD_RESPONSE, HTTP,
    /** Over the Bot API download limit, [TelegramBackupSink.MAX_DOWNLOAD_BYTES]. */
    TOO_LARGE_DOWNLOAD,
    /** A file whose name is not accepted, or an `.apk` that is not a zip. */
    BAD_FILE,
    /** The file could not be written to the storage. */
    SAVE_FAILED,
}

/**
 * A failed Telegram Bot API call. [httpCode] is null when the request never got an HTTP answer.
 * [transient] = worth retrying later (no network, garbled answer, rate limit, server error); a bad
 * token or another 4xx answer will not heal by itself.
 */
class TelegramSinkException(val error: TelegramError, val httpCode: Int? = null, cause: Throwable? = null) :
    IOException("$error${httpCode?.let { " $it" }.orEmpty()}", cause) {
    val transient: Boolean
        get() = when (error) {
            TelegramError.NO_NETWORK, TelegramError.BAD_RESPONSE -> true
            TelegramError.HTTP -> httpCode == HTTP_TOO_MANY_REQUESTS || (httpCode ?: 0) >= HTTP_SERVER_ERROR
            else -> false
        }

    /** Stable key for settings and the dump: `BAD_TOKEN`, `HTTP:502`, … */
    val key: String get() = if (error == TelegramError.HTTP) "HTTP:$httpCode" else error.name

    private companion object {
        const val HTTP_TOO_MANY_REQUESTS = 429
        const val HTTP_SERVER_ERROR = 500
    }
}

/** The chat (private or group) the bot will send to, with a display name so the owner sees who gets the backups. */
data class TelegramChat(val id: Long, val name: String)

/** A document a person sent to the bound chat. [fileId] stays valid for this bot; [dateSec] is Unix time. */
data class TelegramFile(
    val fileId: String,
    val uniqueId: String,
    val name: String,
    /** Null when Telegram did not say. */
    val size: Long?,
    val dateSec: Long,
)

/** One getUpdates page reduced to what [TelegramBackupSink.recentDocuments] needs. */
private class DocumentPage(val files: List<TelegramFile>, val updates: Int, val lastUpdateId: Long)

private fun documentPage(updates: JSONArray, chatId: Long): DocumentPage {
    val files = mutableListOf<TelegramFile>()
    var lastId = 0L
    for (i in 0 until updates.length()) {
        val update = updates.getJSONObject(i)
        lastId = maxOf(lastId, update.getLong("update_id"))
        update.optJSONObject("message")?.let { personDocument(it, chatId) }?.let { files += it }
    }
    return DocumentPage(files, updates.length(), lastId)
}

/**
 * The document of [message] when a person sent it to chat [chatId]; the bot's own uploads and pin
 * notices (their document is nested in `pinned_message`) are not files to fetch.
 */
private fun personDocument(message: JSONObject, chatId: Long): TelegramFile? {
    val inChat = message.optJSONObject("chat")?.optLong("id") == chatId
    val fromPerson = message.optJSONObject("from")?.optBoolean("is_bot", true) == false
    val document = message.optJSONObject("document")
    if (!inChat || !fromPerson || document == null) return null
    val fileId = document.optString("file_id")
    if (fileId.isEmpty()) return null
    return TelegramFile(
        fileId = fileId,
        uniqueId = document.optString("file_unique_id").ifEmpty { fileId },
        name = document.optString("file_name"),
        size = document.optLong("file_size", -1L).takeIf { it >= 0 },
        dateSec = message.optLong("date"),
    )
}

private fun refused(error: TelegramError): Result<File> {
    Log.w("AutoBackup", "telegram download rc=refused $error")
    return Result.failure(TelegramSinkException(error))
}

/** A 2xx answer that is still not a success: `ok` false (mapped by its error_code) or no result. */
private fun apiFailure(json: JSONObject): TelegramSinkException? {
    val errorCode = json.optInt("error_code")
    return when {
        !json.optBoolean("ok") && errorCode > 0 -> httpFailure(errorCode, json.toString())
        !json.optBoolean("ok") || !json.has("result") -> TelegramSinkException(TelegramError.BAD_RESPONSE)
        else -> null
    }
}

private fun httpFailure(code: Int, text: String): TelegramSinkException {
    val description = runCatching { JSONObject(text).optString("description") }.getOrDefault("")
    val error = when {
        code == 401 || code == 404 -> TelegramError.BAD_TOKEN
        code == 400 && description.contains("chat not found", ignoreCase = true) -> TelegramError.NO_CHAT
        code == 413 -> TelegramError.TOO_LARGE
        code == 400 && description.contains("file is too big", ignoreCase = true) -> TelegramError.TOO_LARGE_DOWNLOAD
        code == 409 -> TelegramError.WEBHOOK
        else -> TelegramError.HTTP
    }
    return TelegramSinkException(error, code)
}

/** The stored bot binding (#237); [configured] = there is a chat to send to. */
data class TgBackupConfig(val token: String, val chatId: Long?, val botName: String, val chatName: String) {
    val configured: Boolean get() = token.isNotBlank() && chatId != null
}

/**
 * The code a message carries: the text itself, or the argument of `/start` or `/start@bot`.
 * A bot in a group with privacy mode on sees only commands, so there the code comes as `/start`.
 */
private fun linkCode(text: String): String {
    val trimmed = text.trim()
    val command = trimmed.substringBefore(' ')
    if (command != "/start" && !command.startsWith("/start@")) return trimmed
    return trimmed.substringAfter(' ', "").trim()
}

/** A group by its title; a private chat as "Имя @username", either part may be missing. */
private fun chatName(chat: JSONObject): String = chat.optString("title").takeIf { it.isNotEmpty() } ?: listOfNotNull(
    chat.optString("first_name").takeIf { it.isNotEmpty() },
    chat.optString("username").takeIf { it.isNotEmpty() }?.let { "@$it" },
).joinToString(" ")

private val INVALID_BOT_TOKEN_CHARS = setOf('/', '?', '#')

private fun isValidBotToken(token: String): Boolean =
    token.isNotBlank() && token.none { it.isWhitespace() || it.isISOControl() || it in INVALID_BOT_TOKEN_CHARS }

/**
 * Delivers backups to the user's own Telegram bot chat through the Bot API (#237).
 * The token never reaches the log: URLs are logged with the token masked. Calls are cancellable:
 * a cancelled coroutine (CoroutineWorker's 10 min limit on a slow modem) cancels the HTTP call.
 */
@Singleton
class TelegramBackupSink internal constructor(
    httpClient: OkHttpClient,
    private val baseUrl: String,
) {
    @Inject constructor(httpClient: OkHttpClient) : this(httpClient, DEFAULT_BASE_URL)

    companion object {
        private const val TAG = "AutoBackup"
        const val DEFAULT_BASE_URL = "https://api.telegram.org"
        /** Bot API upload limit for sendDocument. */
        const val MAX_UPLOAD_BYTES = 50L * 1024 * 1024
        /** Bot API limit for getFile: a bot cannot download a larger file. */
        const val MAX_DOWNLOAD_BYTES = 20L * 1024 * 1024
        /** A bound on the pages one [recentDocuments] reads, so a queue that never empties cannot loop. */
        private const val MAX_UPDATE_PAGES = 50
        /** Bot API upload limit for sendPhoto. */
        const val MAX_PHOTO_BYTES = 10L * 1024 * 1024
        private const val UPDATES_PAGE = 100
        /** `["message"]`, pre-encoded: other update kinds only crowd the page. */
        private const val ALLOWED_UPDATES = "%5B%22message%22%5D"
        /** Chats a bot can be linked to; a channel is not one of them. */
        private val LINK_CHAT_TYPES = setOf("private", "group", "supergroup")
        /** `link_preview_options` for a message whose links get no preview card. */
        const val NO_LINK_PREVIEW = """{"is_disabled":true}"""
        private val ZIP_MEDIA = "application/zip".toMediaType()
        private val TEXT_MEDIA = "text/plain".toMediaType()
        /** The FID dump is .txt, a trip log .log. */
        private val TEXT_EXTENSIONS = setOf("txt", "log")
        private val PNG_MEDIA = "image/png".toMediaType()
    }

    // Uploads of a multi-MB zip over a car modem need far more than the shared 15 s write timeout.
    private val client = httpClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** Bot username (without @) for the given token. */
    suspend fun getMe(token: String): Result<String> =
        call(token, "getMe", null) { it.getJSONObject("result").getString("username") }

    /**
     * The private chat or group (#307) that sent [code], newest match first; null when no chat sent
     * it. Any message counts, not only the chat's latest: in a group, service messages may follow
     * the code. Binding by a one-time code, not by "whoever wrote last", keeps a stranger who found
     * the bot from getting the backups. A negative offset reads the last page of the queue instead
     * of the oldest one.
     */
    suspend fun findLinkChat(token: String, code: String): Result<TelegramChat?> =
        call(token, "getUpdates?offset=-$UPDATES_PAGE&limit=$UPDATES_PAGE&allowed_updates=$ALLOWED_UPDATES", null) { json ->
            val updates = json.getJSONArray("result")
            (updates.length() - 1 downTo 0)
                .asSequence()
                .mapNotNull { updates.getJSONObject(it).optJSONObject("message") }
                .filter { it.optJSONObject("chat")?.optString("type") in LINK_CHAT_TYPES }
                .firstOrNull { linkCode(it.optString("text")) == code }
                ?.getJSONObject("chat")
                ?.let { TelegramChat(it.getLong("id"), chatName(it)) }
        }

    /**
     * Documents people sent to [chatId], oldest first, from the bot's update queue (kept 24 h).
     * Not from the pinned message: the bot pins dozens of its own files a day. A full page is
     * confirmed by asking for the next one, so [onPage] must store what it gets before returning.
     */
    suspend fun recentDocuments(
        token: String,
        chatId: Long,
        onPage: suspend (List<TelegramFile>) -> Unit = {},
    ): Result<List<TelegramFile>> {
        val found = mutableListOf<TelegramFile>()
        var offset: Long? = null
        var pages = 0
        do {
            val query = "limit=$UPDATES_PAGE&allowed_updates=$ALLOWED_UPDATES" + offset?.let { "&offset=$it" }.orEmpty()
            val page = call(token, "getUpdates?$query", null) { documentPage(it.getJSONArray("result"), chatId) }
                .getOrElse { return Result.failure(it) }
            if (page.files.isNotEmpty()) onPage(page.files)
            found += page.files
            offset = page.lastUpdateId + 1
        } while (page.updates >= UPDATES_PAGE && ++pages < MAX_UPDATE_PAGES)
        return Result.success(found)
    }

    /**
     * Saves [file] into [dir] and returns it. Written as `<name>.part`, checked against the size
     * Telegram gave, then moved into place; an existing file is never overwritten: the same name and
     * size is taken as already downloaded, another size gets `-1`, `-2`... [onProgress] gets the
     * bytes so far and the expected total. Cancelling stops the transfer and removes the `.part`.
     * Not DownloadManager: the URL carries the token.
     */
    suspend fun downloadDocument(
        token: String,
        file: TelegramFile,
        dir: File,
        onProgress: (Long, Long?) -> Unit = { _, _ -> },
    ): Result<File> {
        val name = safeFileName(file.name) ?: return refused(TelegramError.BAD_FILE)
        if ((file.size ?: 0L) > MAX_DOWNLOAD_BYTES) return refused(TelegramError.TOO_LARGE_DOWNLOAD)
        downloaded(dir, name, file.size)?.let { return Result.success(it) }
        val getFile = FormBody.Builder().add("file_id", file.fileId).build()
        val (path, reportedSize) = call(token, "getFile", getFile) { json ->
            val result = json.getJSONObject("result")
            result.getString("file_path") to result.optLong("file_size", -1L).takeIf { it >= 0 }
        }.getOrElse { return Result.failure(it) }
        val expected = file.size ?: reportedSize
        if ((expected ?: 0L) > MAX_DOWNLOAD_BYTES) return refused(TelegramError.TOO_LARGE_DOWNLOAD)
        downloaded(dir, name, expected)?.let { return Result.success(it) }
        val target = downloadTarget(dir, name, expected)
        // The token was accepted by getFile a moment ago, so this URL parses.
        val transfer = client.newCall(Request.Builder().url("$baseUrl/file/bot$token/$path").build())
        val maskedUrl = "$baseUrl/file/bot***"
        return try {
            fetchFile(transfer, target, expected, onProgress)
            Log.i(TAG, "telegram download rc=ok $maskedUrl")
            Result.success(target)
        } catch (e: TelegramSinkException) {
            Log.w(TAG, "telegram download rc=failed ${e.key} ($maskedUrl)")
            Result.failure(e)
        }
    }

    /**
     * [parseMode] "HTML" makes Telegram render the markup in [text]; null sends it as plain text.
     * [linkPreview] false keeps Telegram from adding a card for the first link (Bot API 7.0+).
     */
    suspend fun sendMessage(
        token: String,
        chatId: Long,
        text: String,
        parseMode: String? = null,
        linkPreview: Boolean = true,
    ): Result<Unit> {
        val body = FormBody.Builder()
            .add("chat_id", chatId.toString())
            .add("text", text)
            .apply { if (parseMode != null) add("parse_mode", parseMode) }
            .apply { if (!linkPreview) add("link_preview_options", NO_LINK_PREVIEW) }
            .build()
        return call(token, "sendMessage", body) { }
    }

    /** A native location pin, silent (`disable_notification`): it follows a message already announced. */
    suspend fun sendLocation(token: String, chatId: Long, latitude: Double, longitude: Double): Result<Unit> {
        val body = FormBody.Builder()
            .add("chat_id", chatId.toString())
            .add("latitude", String.format(Locale.US, "%.6f", latitude))
            .add("longitude", String.format(Locale.US, "%.6f", longitude))
            .add("disable_notification", "true")
            .build()
        return call(token, "sendLocation", body) { }
    }

    /**
     * [pin] = a diagnostic file (FID dump, log): pinned silently once sent. A bot cannot list what
     * it sent, but getChat shows a chat's latest pinned message with its file, so a pinned file can
     * be fetched with the bot's token alone and unpinned once taken (tools/tg-logs). A failed pin
     * leaves the file sent: the upload is what the user asked for. Backups are never pinned.
     */
    suspend fun sendDocument(token: String, chatId: Long, file: File, caption: String, pin: Boolean = false): Result<Unit> {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId.toString())
            .addFormDataPart("caption", caption)
            .addFormDataPart("document", file.name, file.asRequestBody(if (file.extension in TEXT_EXTENSIONS) TEXT_MEDIA else ZIP_MEDIA))
            .build()
        val sent = call(token, "sendDocument", body) { it.getJSONObject("result").optLong("message_id") }
        val messageId = sent.getOrNull()
        if (pin && messageId != null) {
            val pinBody = FormBody.Builder()
                .add("chat_id", chatId.toString())
                .add("message_id", messageId.toString())
                .add("disable_notification", "true")
                .build()
            call(token, "pinChatMessage", pinBody) { }.onFailure {
                Log.w(TAG, "telegram pin failed: ${(it as? TelegramSinkException)?.key ?: it.javaClass.simpleName}")
            }
        }
        return sent.map { }
    }

    suspend fun sendPhoto(token: String, chatId: Long, file: File, caption: String): Result<Unit> {
        if (!file.isFile || !file.canRead() || file.length() <= 0L) {
            return Result.failure(TelegramSinkException(TelegramError.BAD_RESPONSE))
        }
        if (file.length() > MAX_PHOTO_BYTES) {
            return Result.failure(TelegramSinkException(TelegramError.TOO_LARGE))
        }
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId.toString())
            .addFormDataPart("caption", caption)
            .addFormDataPart("photo", file.name, file.asRequestBody(PNG_MEDIA))
            .build()
        return call(token, "sendPhoto", body) { }
    }

    /** GET when [body] is null, POST otherwise; maps every failure to a [TelegramSinkException]. */
    private suspend fun <T> call(
        token: String,
        method: String,
        body: RequestBody?,
        parse: (JSONObject) -> T,
    ): Result<T> {
        val maskedUrl = "$baseUrl/bot***/${method.substringBefore('?')}"
        if (!isValidBotToken(token)) {
            Log.w(TAG, "telegram rc=bad_token ${TelegramError.BAD_TOKEN} ($maskedUrl)")
            return Result.failure(TelegramSinkException(TelegramError.BAD_TOKEN))
        }
        val request = try {
            Request.Builder().url("$baseUrl/bot$token/$method").apply {
                if (body != null) post(body)
            }.build()
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "telegram rc=bad_url ${TelegramError.BAD_TOKEN} ($maskedUrl)")
            return Result.failure(TelegramSinkException(TelegramError.BAD_TOKEN, cause = e))
        }
        val (code, text) = try {
            await(client.newCall(request))
        } catch (e: IOException) {
            Log.w(TAG, "telegram rc=io ${e.javaClass.simpleName} ($maskedUrl)")
            return Result.failure(TelegramSinkException(TelegramError.NO_NETWORK))
        }
        if (code !in 200..299) {
            val failure = httpFailure(code, text)
            Log.w(TAG, "telegram rc=$code ${failure.key} ($maskedUrl)")
            return Result.failure(failure)
        }
        return try {
            val json = JSONObject(text)
            apiFailure(json)?.let { failure ->
                Log.w(TAG, "telegram rc=$code ${failure.key} ($maskedUrl)")
                return Result.failure(failure)
            }
            val parsed = parse(json)
            Log.i(TAG, "telegram rc=ok $maskedUrl")
            Result.success(parsed)
        } catch (e: JSONException) {
            // No exception text: it may quote the answer body.
            Log.w(TAG, "telegram rc=$code ${TelegramError.BAD_RESPONSE} ($maskedUrl)")
            Result.failure(TelegramSinkException(TelegramError.BAD_RESPONSE, cause = e))
        }
    }

    /**
     * Runs [call] on OkHttp's thread pool and cancels it with the coroutine. The body is read in the
     * callback, so callers on the main thread never touch the socket.
     */
    private suspend fun await(call: Call): Pair<Int, String> = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use { it.code to it.body?.string().orEmpty() }
                } catch (e: IOException) {
                    cont.resumeWithException(e)
                    return
                }
                cont.resume(result)
            }
        })
    }
}
