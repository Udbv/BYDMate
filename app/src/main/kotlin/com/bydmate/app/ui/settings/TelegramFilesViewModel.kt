package com.bydmate.app.ui.settings

import androidx.lifecycle.ViewModel
import com.bydmate.app.data.backup.TelegramFile
import com.bydmate.app.data.telegram.TelegramFileLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/** A window into [TelegramFileLoader], which owns the download. */
@HiltViewModel
class TelegramFilesViewModel @Inject constructor(private val loader: TelegramFileLoader) : ViewModel() {
    val state = loader.state
    fun load() = loader.load()
    fun refresh() = loader.refresh()
    fun download(file: TelegramFile) = loader.download(file)
}
