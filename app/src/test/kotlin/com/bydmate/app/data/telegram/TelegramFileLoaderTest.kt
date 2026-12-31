package com.bydmate.app.data.telegram

import com.bydmate.app.data.backup.BackupParts
import com.bydmate.app.data.backup.TelegramBackupSink
import com.bydmate.app.data.backup.TelegramError
import com.bydmate.app.data.backup.TelegramFile
import com.bydmate.app.data.backup.TelegramSinkException
import com.bydmate.app.data.backup.TgBackupConfig
import com.bydmate.app.data.repository.SettingsRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TelegramFileLoaderTest {

    @get:Rule val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val stored = mutableMapOf<String, String>()
    private var config = TgBackupConfig("123:abc", -5L, "my_bot", "Car")
    private val settings = mockk<SettingsRepository> {
        coEvery { getTgBackupConfig() } answers { config }
        coEvery { getString(any(), any()) } answers { stored[firstArg()] ?: secondArg() }
        coEvery { setString(any(), any()) } answers { stored[firstArg()] = secondArg() }
    }
    private val sink = mockk<TelegramBackupSink>()

    @After fun tearDown() = scope.cancel()

    private fun loader() = TelegramFileLoader(settings, sink, { tmp.root }, scope)

    private fun doc(n: Int, unique: String = "u$n") = TelegramFile("f$n", unique, "$n.apk", 5L, n.toLong())

    private fun answer(vararg pages: List<TelegramFile>) {
        coEvery { sink.recentDocuments(any(), any(), any()) } coAnswers {
            val onPage = thirdArg<suspend (List<TelegramFile>) -> Unit>()
            pages.forEach { onPage(it) }
            Result.success(pages.flatMap { it })
        }
    }

    private suspend fun TelegramFileLoader.await(condition: (TelegramFilesState) -> Boolean) =
        withTimeout(5_000) { state.first(condition) }

    @Test fun `found files are listed newest first, a resent one once, at most 20`() = runBlocking {
        answer((1..25).map { doc(it) }, listOf(doc(26, unique = "u25")))
        val loader = loader()

        loader.refresh()
        val state = loader.await { it.checked }

        assertEquals(20, state.files.size)
        assertEquals(listOf("f26", "f24"), state.files.take(2).map { it.fileId })
    }

    @Test fun `the list outlives the update queue`() = runBlocking {
        answer(listOf(doc(1)))
        loader().apply { refresh(); await { it.checked } }
        answer()

        val again = loader()
        again.load()

        assertEquals(listOf(doc(1)), again.await { it.files.isNotEmpty() }.files)
        again.refresh()
        assertEquals(listOf(doc(1)), again.await { it.checked }.files)
    }

    @Test fun `another bot or chat does not see the list`() = runBlocking {
        answer(listOf(doc(1)))
        val loader = loader()
        loader.refresh()
        loader.await { it.checked }

        config = config.copy(botName = "other_bot")
        loader.load()

        assertEquals(TelegramFilesState(), loader.await { it.files.isEmpty() })
    }

    @Test fun `without a bound bot nothing is asked`() = runBlocking {
        config = TgBackupConfig("", null, "", "")
        val loader = loader()

        loader.refresh()
        loader.await { !it.checking }

        coVerify(exactly = 0) { sink.recentDocuments(any(), any(), any()) }
    }

    @Test fun `a failed check shows its error`() = runBlocking {
        coEvery { sink.recentDocuments(any(), any(), any()) } returns
            Result.failure(TelegramSinkException(TelegramError.NO_NETWORK))
        val loader = loader()

        loader.refresh()

        assertEquals("NO_NETWORK", loader.await { it.checkError != null }.checkError)
    }

    @Test fun `one download at a time, with percent and then the path`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val saved = File(tmp.root, "1.apk").apply { writeText("PK345") }
        coEvery { sink.downloadDocument(any(), any(), any(), any()) } coAnswers {
            arg<(Long, Long?) -> Unit>(3).invoke(2L, 5L)
            gate.await()
            Result.success(saved)
        }
        val loader = loader()

        loader.download(doc(1))
        loader.download(doc(2))
        assertEquals(TelegramDownload.Running("f1", 40), loader.state.value.download)
        gate.complete(Unit)

        assertEquals(TelegramDownload.Done("f1", saved.absolutePath), loader.await { it.download is TelegramDownload.Done }.download)
        coVerify(exactly = 1) { sink.downloadDocument(any(), any(), any(), any()) }
    }

    @Test fun `a failed download keeps the reason`() = runBlocking {
        coEvery { sink.downloadDocument(any(), any(), any(), any()) } returns
            Result.failure(TelegramSinkException(TelegramError.TOO_LARGE_DOWNLOAD))
        val loader = loader()

        loader.download(doc(1))

        assertEquals(
            TelegramDownload.Failed("f1", "TOO_LARGE_DOWNLOAD"),
            loader.await { it.download is TelegramDownload.Failed }.download,
        )
    }

    @Test fun `the stored list is not part of a backup`() {
        assertTrue(SettingsRepository.KEY_TG_FILES in BackupParts.RUNTIME_SETTINGS_KEYS)
    }
}
