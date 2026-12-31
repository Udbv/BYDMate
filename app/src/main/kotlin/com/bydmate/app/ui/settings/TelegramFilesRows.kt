package com.bydmate.app.ui.settings

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bydmate.app.R
import com.bydmate.app.data.backup.TelegramBackupSink
import com.bydmate.app.data.backup.TelegramFile
import com.bydmate.app.data.telegram.TelegramDownload
import com.bydmate.app.ui.theme.BydTheme
import java.text.SimpleDateFormat
import java.util.Date

/** «Файл из Telegram»: documents the owner sent to the bot's chat, saved to Download on request. */
@Composable
internal fun TelegramFilesRows(binding: TgBackupBinding?, viewModel: TelegramFilesViewModel = hiltViewModel()) {
    val colors = BydTheme.colors
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val connected = binding != null
    LaunchedEffect(binding) { viewModel.load() }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    stringResource(R.string.settings_tg_files_title),
                    color = if (connected) colors.textPrimary else colors.textMuted,
                    fontSize = 14.sp, fontWeight = FontWeight.Medium,
                )
                Text(
                    stringResource(R.string.settings_tg_files_hint),
                    color = colors.textSecondary, fontSize = 12.sp, lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            TelegramFilesButton(
                label = stringResource(
                    if (state.checking) R.string.settings_tg_files_checking else R.string.settings_tg_files_check,
                ),
                enabled = connected && !state.checking,
                onClick = viewModel::refresh,
            )
        }
        if (!connected) return@Column
        state.checkError?.let {
            Status(stringResource(R.string.settings_error_with_message, telegramErrorText(context, it)))
        }
        if (state.checked && state.files.isEmpty()) Status(stringResource(R.string.settings_tg_files_none))
        val busy = state.download is TelegramDownload.Running
        state.files.forEach { file ->
            TelegramFileRow(
                file = file,
                download = state.download?.takeIf { it.fileId == file.fileId },
                busy = busy,
                onDownload = { viewModel.download(file) },
            )
        }
    }
}

@Composable
private fun TelegramFileRow(file: TelegramFile, download: TelegramDownload?, busy: Boolean, onDownload: () -> Unit) {
    val colors = BydTheme.colors
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val tooBig = (file.size ?: 0L) > TelegramBackupSink.MAX_DOWNLOAD_BYTES
    Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(file.name, color = colors.textPrimary, fontSize = 13.sp, lineHeight = 17.sp)
            val date = SimpleDateFormat("d MMM HH:mm", locale).format(Date(file.dateSec * MILLIS_PER_SECOND))
            val size = file.size?.let { Formatter.formatShortFileSize(context, it) }
            Text(
                listOfNotNull(size, date).joinToString(" · "),
                color = colors.textSecondary, fontSize = 12.sp, lineHeight = 16.sp,
            )
            when {
                tooBig -> Status(stringResource(R.string.settings_tg_files_too_big))
                download is TelegramDownload.Running ->
                    Status(stringResource(R.string.settings_tg_files_progress, download.percent))
                download is TelegramDownload.Done ->
                    Status(stringResource(R.string.settings_tg_files_done, download.path))
                download is TelegramDownload.Failed -> Status(
                    stringResource(R.string.settings_error_with_message, telegramErrorText(context, download.errorKey)),
                )
            }
        }
        if (!tooBig) {
            TelegramFilesButton(stringResource(R.string.settings_tg_files_download), enabled = !busy, onClick = onDownload)
        }
    }
}

@Composable
private fun Status(text: String) {
    Text(
        text,
        color = BydTheme.colors.textPrimary, fontSize = 13.sp, lineHeight = 17.sp,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun TelegramFilesButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = BydTheme.colors
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.buttonColors(containerColor = colors.accentGreen, contentColor = colors.onAccent),
        modifier = Modifier.heightIn(min = 48.dp),
    ) { Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
}

private const val MILLIS_PER_SECOND = 1000L
