package app.iptvplayer.data.sync

import app.iptvplayer.core.AppRelease
import app.iptvplayer.core.AppUpdateException
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class AppUpdatesImplTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val web = MockWebServer()
    private val requests = mutableListOf<RecordedRequest>()
    private var respond: (RecordedRequest) -> MockResponse = { MockResponse(code = 404) }
    private var connected = true

    private val apk = ByteArray(300_000) { (it % 251).toByte() }
    private val hash = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val release = AppRelease(70, "0.2.70", apk.size.toLong(), hash)

    private val updates by lazy {
        AppUpdatesImpl(OkHttpClient()) { if (connected) web.url("/").toString().trimEnd('/') to "geheim" else null }
    }
    private val target by lazy { File(folder.root, "update.apk") }

    @Before
    fun start() {
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return respond(request)
            }
        }
        web.start()
    }

    @After
    fun close() = web.close()

    private fun info(
        versionCode: String = "70",
        versionName: String = "\"0.2.70\"",
        size: String = apk.size.toString(),
        sha256: String = "\"$hash\"",
    ) = MockResponse(body = """{"versionCode":$versionCode,"versionName":$versionName,"size":$size,"sha256":$sha256,"neu":1}""")

    private fun file(bytes: ByteArray = apk) = MockResponse.Builder().body(Buffer().write(bytes)).build()

    private fun failure(block: suspend () -> Unit): Throwable? = runCatching { runBlocking { block() } }.exceptionOrNull()

    private fun download(release: AppRelease = this.release, onProgress: (Float) -> Unit = {}) =
        failure { updates.download(release, target, onProgress) }

    @Test
    fun readsTheReleaseWithTheTokenOfTheHousehold() = runBlocking {
        respond = { info() }
        assertEquals(release, updates.latest())
        assertEquals("/v1/app", requests.single().url.encodedPath)
        assertEquals("Bearer geheim", requests.single().headers["Authorization"])
    }

    @Test
    fun knowsNoReleaseWithoutConnectionOrApp() = runBlocking {
        connected = false
        assertNull(updates.latest())
        assertTrue(requests.isEmpty())
        connected = true
        for (status in listOf(401, 403, 404)) {
            respond = { MockResponse(code = status) }
            assertNull(updates.latest())
        }
    }

    @Test
    fun rejectsInvalidAnswers() = runBlocking {
        val answers = listOf(
            MockResponse(body = "<html>"),
            MockResponse(body = "[]"),
            info(versionCode = "0"),
            info(versionCode = "\"70\""),
            info(versionCode = "70.5"),
            info(versionCode = "3000000000"),
            info(versionName = "\"\""),
            info(versionName = "null"),
            info(size = "0"),
            info(size = "${200L * 1024 * 1024 + 1}"),
            info(sha256 = "\"abc\""),
            info(sha256 = "\"${"g".repeat(64)}\""),
            MockResponse(body = " ".repeat(20_000)),
        )
        for (answer in answers) {
            respond = { answer }
            assertNull(updates.latest())
        }
        respond = { info(size = "${200L * 1024 * 1024}") }
        assertEquals(200L * 1024 * 1024, updates.latest()?.size)
    }

    @Test
    fun reportsAnUnreachableServerWithoutItsAddress() {
        respond = { MockResponse(code = 503) }
        assertTrue(failure { updates.latest() } is AppUpdateException.Unreachable)
        val error = failure { AppUpdatesImpl(OkHttpClient()) { "http://127.0.0.1:1" to "geheim" }.latest() }
        assertTrue(error is AppUpdateException.Unreachable)
        val messages = generateSequence(error) { it.cause }.take(5).joinToString { it.toString() }
        assertFalse(messages.contains("127.0.0.1") || messages.contains("geheim"))
    }

    @Test
    fun doesNotFollowRedirectsWithTheToken() = runBlocking {
        respond = {
            MockResponse.Builder().code(302).addHeader("Location", web.url("/woanders").toString()).build()
        }
        assertNull(updates.latest())
        assertTrue(download() is AppUpdateException.Unreachable)
        assertEquals(listOf("/v1/app", "/v1/app/file"), requests.map { it.url.encodedPath })
    }

    @Test
    fun downloadsAndReportsProgress() {
        respond = { file() }
        val progress = mutableListOf<Float>()
        assertNull(download { progress += it })
        assertArrayEquals(apk, target.readBytes())
        assertEquals(progress.sorted(), progress)
        assertEquals(1f, progress.last())
        assertEquals("/v1/app/file", requests.single().url.encodedPath)
    }

    @Test
    fun deletesAFileThatDoesNotMatch() {
        val cases = listOf(
            apk + 0.toByte() to release,
            apk.copyOf(apk.size - 1) to release,
            apk to release.copy(sha256 = "0".repeat(64)),
        )
        for ((bytes, expected) in cases) {
            respond = { file(bytes) }
            assertTrue(download(expected) is AppUpdateException.Damaged)
            assertFalse(target.exists())
        }
    }

    @Test
    fun deletesTheRestWhenTheDownloadFails() {
        target.writeText("alt")
        respond = { MockResponse(code = 404) }
        assertTrue(download() is AppUpdateException.NotAvailable)
        assertFalse(target.exists())
        respond = {
            MockResponse.Builder().body(Buffer().write(apk)).onResponseBody(SocketEffect.ShutdownConnection).build()
        }
        assertTrue(download() is AppUpdateException.Unreachable)
        assertFalse(target.exists())
        connected = false
        assertTrue(download() is AppUpdateException.NotAvailable)
    }

    @Test
    fun cancellingStopsTheDownloadAndDeletesTheFile() = runBlocking {
        respond = { MockResponse.Builder().body(Buffer().write(apk)).throttleBody(20_000, 200, TimeUnit.MILLISECONDS).build() }
        val started = CompletableDeferred<Unit>()
        val job = launch(Dispatchers.Default) { updates.download(release, target) { started.complete(Unit) } }
        withTimeout(10_000) {
            started.await()
            // Ohne Abbruch bräuchte der Rest drei Sekunden.
            job.cancelAndJoin()
        }
        assertFalse(target.exists())
    }
}
