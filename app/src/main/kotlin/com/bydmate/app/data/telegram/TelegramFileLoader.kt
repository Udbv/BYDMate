package com.bydmate.app.data.telegram

import android.os.Environment
import android.util.Log
import com.bydmate.app.data.backup.TelegramBackupSink
import com.bydmate.app.data.backup.TelegramError
import com.bydmate.app.data.backup.TelegramFile
import com.bydmate.app.data.backup.TelegramSinkException
import com.bydmate.app.data.backup.TgBackupConfig
import com.bydmate.app.data.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** The one download of this process: running, saved, or failed. */
sealed interface TelegramDownload {
    val fileId: String

    data class Running(override val fileId: String, val percent: Int) : TelegramDownload
    data class Done(override val fileId: String, val path: String) : TelegramDownload
    /** [errorKey] is [TelegramSinkException.key]. */
    data class Failed(override val fileId: String, val errorKey: String) : TelegramDownload
}

data class TelegramFilesState(
    /** Newest first. */
    val files: List<TelegramFile> = emptyList(),
    val checking: Boolean = false,
    /** A check finished well, so an empty [files] means there is nothing. */
    val checked: Boolean = false,
    val checkError: String? = null,
    val download: TelegramDownload? = null,
)

/**
 * Fetches files the owner sent to the bot's chat into Download. It only saves them: nothing is
 * installed, pinned or deleted. App-scoped, so a download goes on with Settings closed. The list is
 * stored: Telegram keeps updates for a day, a `file_id` for good.
 *
 * Log tag `TgReport`: file names and sizes only, never the token.
 */
@Singleton
class TelegramFileLoader internal constructor(
    private val settings: SettingsRepository,
    private val sink: TelegramBackupSink,
    private val directory: () -> File,
    private val scope: CoroutineScope,
) {
    @Inject constructor(settings: SettingsRepository, sink: TelegramBackupSink) : this(
        settings,
        sink,
        { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) },
        CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    private val _state = MutableStateFlow(TelegramFilesState())
    val state: StateFlow<TelegramFilesState> = _state.asStateFlow()

    private val store = Mutex()

    /** The bot and chat [state] belongs to. */
    private var owner: String? = null

    /** Shows the stored list of the current binding; another binding starts empty. */
    fun load() {
        scope.launch { adopt(settings.getTgBackupConfig()) }
    }

    /** Reads the chat's new documents; a call while one runs does nothing. */
    fun refresh() {
        if (_state.value.checking) return
        _state.update { it.copy(checking = true, checkError = null) }
        scope.launch {
            val config = settings.getTgBackupConfig()
            adopt(config)
            val chatId = config.chatId
            if (!config.configured || chatId == null) {
                _state.update { it.copy(checking = false) }
                return@launch
            }
            sink.recentDocuments(config.token, chatId) { add(config, it) }.fold(
                onSuccess = {
                    Log.i(TAG, "tg files: found ${it.size} new, ${_state.value.files.size} listed")
                    _state.update { state -> state.copy(checking = false, checked = true) }
                },
                onFailure = { error ->
                    val key = errorKey(error)
                    Log.w(TAG, "tg files: check failed $key")
                    _state.update { state -> state.copy(checking = false, checkError = key) }
                },
            )
        }
    }

    /** Saves [file] into Download; one at a time. */
    fun download(file: TelegramFile) {
        if (_state.value.download is TelegramDownload.Running) return
        _state.update { it.copy(download = TelegramDownload.Running(file.fileId, 0)) }
        scope.launch {
            val config = settings.getTgBackupConfig()
            Log.i(TAG, "tg file: downloading ${file.name} ${kb(file)}")
            val result = sink.downloadDocument(config.token, file, directory()) { done, total ->
                if (total != null && total > 0) {
                    val percent = (done * PERCENT / total).toInt()
                    _state.update { it.copy(download = TelegramDownload.Running(file.fileId, percent)) }
                }
            }
            val outcome = result.fold(
                onSuccess = {
                    Log.i(TAG, "tg file: saved ${it.name} ${it.length() / BYTES_PER_KB} KB")
                    TelegramDownload.Done(file.fileId, it.absolutePath)
                },
                onFailure = {
                    Log.w(TAG, "tg file: failed ${file.name} ${errorKey(it)}")
                    TelegramDownload.Failed(file.fileId, errorKey(it))
                },
            )
            _state.update { it.copy(download = outcome) }
        }
    }

    private suspend fun adopt(config: TgBackupConfig) = store.withLock {
        val current = ownerOf(config)
        if (owner == current) return@withLock
        owner = current
        val stored = read(current)
        _state.update { TelegramFilesState(files = stored, checking = it.checking) }
    }

    private suspend fun add(config: TgBackupConfig, found: List<TelegramFile>) = store.withLock {
        val current = ownerOf(config)
        // Newest first, so a file sent again replaces its earlier entry.
        val merged = (found + read(current))
            .sortedByDescending { it.dateSec }
            .distinctBy { it.uniqueId }
            .take(MAX_LISTED)
        settings.setString(SettingsRepository.KEY_TG_FILES, encode(current, merged))
        if (owner == current) _state.update { it.copy(files = merged) }
    }

    /** A `file_id` works for the bot that got it only, and a private chat id is the same across bots. */
    private fun ownerOf(config: TgBackupConfig): String = "${config.botName}:${config.chatId}"

    private suspend fun read(current: String): List<TelegramFile> {
        val text = settings.getString(SettingsRepository.KEY_TG_FILES, "{}")
        return runCatching { decode(text, current) }.getOrElse {
            Log.w(TAG, "tg files: stored list unreadable ${it.javaClass.simpleName}")
            emptyList()
        }
    }

    private fun errorKey(error: Throwable): String =
        (error as? TelegramSinkException)?.key ?: TelegramError.SAVE_FAILED.name

    private fun kb(file: TelegramFile): String = file.size?.let { "${it / BYTES_PER_KB} KB" } ?: "? KB"

    private companion object {
        const val TAG = "TgReport"
        const val MAX_LISTED = 20
        const val PERCENT = 100
        const val BYTES_PER_KB = 1024
    }
}

/** The stored list of [current]; another owner's list reads as empty. */
private fun decode(text: String, current: String): List<TelegramFile> {
    val json = JSONObject(text)
    val files = json.optJSONArray("files")?.takeIf { json.optString("owner") == current } ?: JSONArray()
    return (0 until files.length()).map { i ->
        val file = files.getJSONObject(i)
        TelegramFile(
            fileId = file.getString("id"),
            uniqueId = file.getString("uid"),
            name = file.getString("name"),
            size = file.optLong("size", -1L).takeIf { it >= 0 },
            dateSec = file.getLong("date"),
        )
    }
}

private fun encode(current: String, files: List<TelegramFile>): String {
    val array = JSONArray()
    files.forEach { file ->
        array.put(
            JSONObject()
                .put("id", file.fileId)
                .put("uid", file.uniqueId)
                .put("name", file.name)
                .put("size", file.size ?: -1L)
                .put("date", file.dateSec),
        )
    }
    return JSONObject().put("owner", current).put("files", array).toString()
}
