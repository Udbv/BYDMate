package com.bydmate.app.data.backup

import android.util.Log
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class TelegramBackupSinkDownloadTest {

    @get:Rule val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var sink: TelegramBackupSink
    private lateinit var dir: File
    private val logged = mutableListOf<String>()

    private val token = "123:secretToken"

    @Before fun setUp() {
        mockkStatic(Log::class)
        every { Log.i(any(), any<String>()) } answers { logged.add(secondArg()); 0 }
        every { Log.w(any(), any<String>()) } answers { logged.add(secondArg()); 0 }
        server = MockWebServer()
        server.start()
        sink = TelegramBackupSink(OkHttpClient(), server.url("/").toString().trimEnd('/'))
        dir = tmp.newFolder("Download")
    }

    @After fun tearDown() {
        server.shutdown()
        unmockkStatic(Log::class)
    }

    private fun failureOf(result: Result<*>): TelegramSinkException =
        result.exceptionOrNull() as TelegramSinkException

    private fun doc(name: String, size: Long?) = TelegramFile("FID", "UID", name, size, 100L)

    private fun getFileAnswer(size: Long? = null) = MockResponse().setBody(
        """{"ok":true,"result":{"file_path":"documents/file_1"${size?.let { ""","file_size":$it""" }.orEmpty()}}}""",
    )

    private fun body(bytes: ByteArray) = MockResponse().setBody(Buffer().write(bytes))

    private val zip = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4, 5)

    private fun leftovers() = dir.list().orEmpty().toList()

    // --- recentDocuments ---

    private fun message(id: Long, chat: Long, bot: Boolean, name: String) =
        """{"update_id":$id,"message":{"date":$id,"chat":{"id":$chat},"from":{"id":1,"is_bot":$bot},
            "document":{"file_id":"f$id","file_unique_id":"u$id","file_name":"$name","file_size":5}}}"""

    private fun page(vararg updates: String) = MockResponse().setBody("""{"ok":true,"result":[${updates.joinToString(",")}]}""")

    @Test fun `only documents a person sent to the bound chat are listed`() = runBlocking {
        val pinned = """{"update_id":4,"message":{"date":4,"chat":{"id":-5},"from":{"id":1,"is_bot":true},
            "pinned_message":{"document":{"file_id":"x","file_name":"log.zip"}}}}"""
        server.enqueue(page(
            message(1, -5, false, "a.apk"),
            message(2, -5, true, "bot.zip"),
            message(3, -6, false, "stranger.apk"),
            pinned,
            """{"update_id":5,"message":{"date":5,"chat":{"id":-5},"from":{"id":1,"is_bot":false},"text":"hi"}}""",
        ))

        val found = sink.recentDocuments(token, -5).getOrThrow()

        assertEquals(listOf(TelegramFile("f1", "u1", "a.apk", 5L, 1L)), found)
        assertEquals("/bot$token/getUpdates?limit=100&allowed_updates=%5B%22message%22%5D", server.takeRequest().path)
    }

    @Test fun `a full page is followed by the next one and stored before it is confirmed`() = runBlocking {
        val first = (1L..100L).map { message(it, -5, it != 7L, "bot$it.zip") }
        server.enqueue(page(*first.toTypedArray()))
        server.enqueue(page(message(101, -5, false, "b.apk")))
        val stored = mutableListOf<Pair<List<String>, Int>>()

        val found = sink.recentDocuments(token, -5) { files ->
            stored.add(files.map { it.name } to server.requestCount)
        }.getOrThrow()

        assertEquals(listOf("bot7.zip", "b.apk"), found.map { it.name })
        assertEquals(listOf(listOf("bot7.zip") to 1, listOf("b.apk") to 2), stored)
        server.takeRequest()
        assertTrue(server.takeRequest().path!!.endsWith("&offset=101"))
        assertEquals(2, server.requestCount)
    }

    @Test fun `a queue that never empties stops after a bounded number of pages`() = runBlocking {
        val full = (1L..100L).map { message(it, -5, true, "bot.zip") }.toTypedArray()
        repeat(60) { server.enqueue(page(*full)) }

        sink.recentDocuments(token, -5).getOrThrow()

        assertEquals(50, server.requestCount)
    }

    // --- downloadDocument ---

    @Test fun `a file is saved under its name with no part left`() = runBlocking {
        server.enqueue(getFileAnswer(5))
        server.enqueue(body(zip))
        val progress = mutableListOf<Long>()

        val saved = sink.downloadDocument(token, doc("app.APK", 5), dir) { done, _ -> progress.add(done) }.getOrThrow()

        assertEquals("app.APK", saved.name)
        assertArrayEquals(zip, saved.readBytes())
        assertEquals(listOf("app.APK"), leftovers())
        assertEquals(5L, progress.last())
        assertEquals("/bot$token/getFile", server.takeRequest().path)
        assertEquals("/file/bot$token/documents/file_1", server.takeRequest().path)
        assertEquals("only getFile and the file itself", 2, server.requestCount)
    }

    @Test fun `a file of 20 MB passes and one byte more never reaches the network`() = runBlocking {
        val max = TelegramBackupSink.MAX_DOWNLOAD_BYTES
        server.enqueue(getFileAnswer(max))
        server.enqueue(body(ByteArray(max.toInt())))
        assertEquals(max, sink.downloadDocument(token, doc("big.zip", max), dir).getOrThrow().length())

        val over = sink.downloadDocument(token, doc("over.zip", max + 1), dir)

        assertEquals(TelegramError.TOO_LARGE_DOWNLOAD, failureOf(over).error)
        assertEquals(2, server.requestCount)
    }

    @Test fun `getFile saying file is too big is the same error`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400)
            .setBody("""{"ok":false,"error_code":400,"description":"Bad Request: file is too big"}"""))

        val result = sink.downloadDocument(token, doc("a.zip", null), dir)

        assertEquals(TelegramError.TOO_LARGE_DOWNLOAD, failureOf(result).error)
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun `a body cut in the middle leaves neither file nor part`() = runBlocking {
        server.enqueue(getFileAnswer(10_000))
        server.enqueue(body(ByteArray(10_000)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))

        val result = sink.downloadDocument(token, doc("a.zip", 10_000), dir)

        assertEquals(TelegramError.NO_NETWORK, failureOf(result).error)
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun `a size other than announced leaves no file`() = runBlocking {
        for (sent in listOf(4, 6)) {
            server.enqueue(getFileAnswer(5))
            server.enqueue(body(ByteArray(sent)))

            val result = sink.downloadDocument(token, doc("a.zip", 5), dir)

            assertEquals(TelegramError.BAD_RESPONSE, failureOf(result).error)
            assertEquals(emptyList<String>(), leftovers())
        }
    }

    @Test fun `an apk that is not a zip is refused`() = runBlocking {
        server.enqueue(getFileAnswer(5))
        server.enqueue(body("hello".toByteArray()))

        val result = sink.downloadDocument(token, doc("a.apk", 5), dir)

        assertEquals(TelegramError.BAD_FILE, failureOf(result).error)
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun `an existing file of another size is kept and the new one gets a number`() = runBlocking {
        File(dir, "a.zip").writeText("old")
        server.enqueue(getFileAnswer(5))
        server.enqueue(body(zip))

        val saved = sink.downloadDocument(token, doc("a.zip", 5), dir).getOrThrow()

        assertEquals("a-1.zip", saved.name)
        assertEquals("old", File(dir, "a.zip").readText())
    }

    @Test fun `an existing file of the same size is not downloaded again`() = runBlocking {
        File(dir, "a.zip").writeText("old")
        File(dir, "a-1.zip").writeText("12345")

        val saved = sink.downloadDocument(token, doc("a.zip", 5), dir).getOrThrow()

        assertEquals("a-1.zip", saved.name)
        assertEquals(0, server.requestCount)
    }

    @Test fun `a storage that cannot be written is told apart from the network`() = runBlocking {
        server.enqueue(getFileAnswer(5))
        server.enqueue(body(zip))
        val notADirectory = tmp.newFile("blocker")

        val result = sink.downloadDocument(token, doc("a.zip", 5), File(notADirectory, "sub"))

        assertEquals(TelegramError.SAVE_FAILED, failureOf(result).error)
    }

    @Test fun `cancelling in the middle removes the part and the file does not appear`() = runBlocking {
        server.enqueue(getFileAnswer(400_000))
        server.enqueue(body(ByteArray(400_000)).throttleBody(40_000, 200, TimeUnit.MILLISECONDS))
        val started = CompletableDeferred<Unit>()

        val job = launch(Dispatchers.Default) {
            sink.downloadDocument(token, doc("a.zip", 400_000), dir) { _, _ -> started.complete(Unit) }
        }
        withTimeout(10_000) { started.await() }
        withTimeout(10_000) { job.cancelAndJoin() }

        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun `a refused name costs no request`() = runBlocking {
        val result = sink.downloadDocument(token, doc("run.sh", 5), dir)

        assertEquals(TelegramError.BAD_FILE, failureOf(result).error)
        assertEquals(0, server.requestCount)
    }

    @Test fun `the token is in neither the log nor the error`() = runBlocking {
        server.enqueue(getFileAnswer(5))
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(getFileAnswer(10_000))
        server.enqueue(body(ByteArray(10_000)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        server.enqueue(getFileAnswer(5))
        server.enqueue(body(zip))

        val notFound = sink.downloadDocument(token, doc("a.zip", 5), dir)
        val cut = sink.downloadDocument(token, doc("b.zip", 10_000), dir)
        sink.downloadDocument(token, doc("c.zip", 5), dir).getOrThrow()

        assertEquals(TelegramError.HTTP, failureOf(notFound).error)
        val texts = logged + listOf(notFound, cut).map { failureOf(it).stackTraceToString() }
        assertTrue(logged.isNotEmpty())
        assertFalse(texts.any { "secretToken" in it })
    }

    // --- names ---

    @Test fun `names keep the base name only and the extension as sent`() {
        assertEquals("x.apk", safeFileName("../x.apk"))
        assertEquals("b.apk", safeFileName("a/b.apk"))
        assertEquals("b.apk", safeFileName("a\\b.apk"))
        assertEquals("hidden.ZIP", safeFileName("..hidden.ZIP"))
        assertEquals("a_b.txt", safeFileName("a:b.txt\u0000\u202E"))
        assertEquals("мій файл (1).pdf", safeFileName("мій файл (1).pdf"))
    }

    @Test fun `empty and foreign names are refused`() {
        listOf("", "   ", ".apk", "..", "a/", "noextension", "run.sh", "a.apk.exe").forEach {
            assertNull(it, safeFileName(it))
        }
    }

    @Test fun `a long name is shortened to fit the file system`() {
        val name = safeFileName("ї".repeat(400) + ".apk")!!

        assertTrue(name.endsWith(".apk"))
        assertTrue(name.toByteArray().size <= 200)
    }
}
