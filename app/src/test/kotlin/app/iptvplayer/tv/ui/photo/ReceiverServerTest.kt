package app.iptvplayer.tv.ui.photo

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiverServerTest {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val images = CopyOnWriteArrayList<ByteArray>()
    private val servers = mutableListOf<ReceiverServer>()
    private val exhausted = CountDownLatch(1)

    private fun server(limits: ServerLimits = ServerLimits(), receive: (ByteArray) -> Boolean = { images.add(it) }) =
        ReceiverServer(loopback, "<seite>".toByteArray(), receive, { exhausted.countDown() }, limits, "abc234")
            .also { servers += it }

    @After
    fun close() {
        servers.forEach { it.close() }
        assertTrue(servers.all { it.awaitTermination(3_000) })
    }

    private val ReceiverServer.authority get() = url.removePrefix("http://").substringBefore('/')

    private fun ReceiverServer.open() = Socket(loopback, authority.substringAfter(':').toInt()).apply { soTimeout = 8_000 }

    /** Antwort als Text, leer wenn die Verbindung ohne Antwort endet. */
    private fun Socket.answer(): String = try {
        getInputStream().readBytes().decodeToString()
    } catch (_: IOException) {
        ""
    }

    private fun ReceiverServer.send(request: String, body: ByteArray = ByteArray(0)): String = open().use {
        it.getOutputStream().apply {
            write(request.toByteArray())
            write(body)
            flush()
        }
        it.answer()
    }

    private fun ReceiverServer.get(path: String, host: String = authority) =
        send("GET $path HTTP/1.1\r\nHost: $host\r\n\r\n")

    private fun ReceiverServer.postHead(length: Int, extra: String = "") =
        "POST /abc234 HTTP/1.1\r\nHost: $authority\r\nContent-Length: $length\r\n$extra\r\n"

    private fun String.status() = substringAfter(' ').take(3).toIntOrNull()

    @Test
    fun servesPageAndTakesImage() {
        val server = server()
        val page = server.get("/abc234")
        assertEquals(200, page.status())
        assertTrue(page.endsWith("\r\n\r\n<seite>"))

        val body = ByteArray(300_000) { it.toByte() }
        val answer = server.send(server.postHead(body.size, "Origin: http://${server.authority}\r\n"), body)
        assertEquals(200, answer.status())
        assertArrayEquals(body, images.single())
    }

    @Test
    fun answersContinue() {
        val server = server()
        server.open().use {
            it.getOutputStream().write(server.postHead(3, "Expect: 100-continue\r\n").toByteArray())
            val first = ByteArray(25)
            var filled = 0
            while (filled < first.size) filled += it.getInputStream().read(first, filled, first.size - filled)
            assertEquals("HTTP/1.1 100 Continue\r\n\r\n", first.decodeToString())
            it.getOutputStream().write("abc".toByteArray())
            assertEquals(200, it.answer().status())
        }
    }

    @Test
    fun reportsUnreadableImageAndGoesOn() {
        var calls = 0
        val server = server { calls++ > 0 }
        assertEquals(400, server.send(server.postHead(3), "abc".toByteArray()).status())
        assertEquals(200, server.send(server.postHead(3), "abc".toByteArray()).status())
    }

    @Test
    fun rejectsWithoutReadingTheBody() {
        val server = server()
        assertEquals(403, server.get("/abc234", "evil.example").status())
        assertEquals(403, server.send(server.postHead(3, "Origin: http://evil.example\r\n"), "abc".toByteArray()).status())
        // Die Meldung kommt an, obwohl noch Daten unterwegs sind.
        assertEquals(413, server.send(server.postHead(MAX_BODY_BYTES + 1), ByteArray(100_000)).status())
        assertEquals(431, server.send("GET / HTTP/1.1\r\nX: ${"a".repeat(20_000)}\r\n\r\n").status())
        assertEquals(400, server.send("\u0016\u0003\u0001\u0002\u0000").status())
        assertTrue(images.isEmpty())
    }

    @Test
    fun dropsSlowAndUnfinishedRequests() {
        val server = server(ServerLimits(headMillis = 600, bodyMillis = 600, idleMillis = 300))
        // Tröpfelt schneller als die Leerlaufgrenze, das Gesamtlimit greift trotzdem.
        server.open().use { socket ->
            val start = System.nanoTime()
            assertThrows(IOException::class.java) {
                repeat(100) {
                    socket.getOutputStream().write('G'.code)
                    socket.getOutputStream().flush()
                    Thread.sleep(100)
                }
            }
            assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start) < 8)
        }
        server.open().use {
            it.getOutputStream().write((server.postHead(1000) + "nur der Anfang").toByteArray())
            assertEquals("", it.answer())
        }
        // Abgeschnitten: der Absender ist weg.
        server.open().use { it.getOutputStream().write((server.postHead(1000) + "x").toByteArray()) }
        assertEquals(200, server.get("/abc234").status())
        assertTrue(images.isEmpty())
    }

    @Test
    fun takesOnlyAFewConnections() {
        val server = server(ServerLimits(connections = 2))
        val idle = List(2) { server.open() }
        Thread.sleep(200)
        assertEquals("", server.get("/abc234"))
        idle.forEach { it.close() }
        Thread.sleep(300)
        assertEquals(200, server.get("/abc234").status())
    }

    @Test
    fun closesAfterTooManyWrongPaths() {
        val server = server(ServerLimits(wrongPaths = 3))
        repeat(5) { assertEquals(404, server.get("/favicon.ico").status()) }
        repeat(3) { assertEquals(404, server.get("/falsch").status()) }
        assertTrue(exhausted.await(3, TimeUnit.SECONDS))
        assertThrows(IOException::class.java) { server.open().close() }
    }

    @Test
    fun closeEndsOpenTransfers() {
        val server = server()
        val half = server.open()
        half.getOutputStream().write((server.postHead(1000) + "Anfang").toByteArray())
        Thread.sleep(200)
        server.close()
        assertEquals("", half.answer())
        assertTrue(server.awaitTermination(3_000))
        assertTrue(images.isEmpty())
        half.close()
    }

    @Test
    fun survivesQuickOpenAndClose() {
        val before = Thread.getAllStackTraces().keys.count { it.name.startsWith("photo-") }
        repeat(50) {
            val server = server()
            val socket = runCatching { server.open() }.getOrNull()
            server.close()
            socket?.close()
            assertTrue(server.awaitTermination(3_000))
            // Der Port ist wieder frei.
            ServerSocket(server.authority.substringAfter(':').toInt(), 1, loopback).close()
        }
        Thread.sleep(100)
        assertTrue(Thread.getAllStackTraces().keys.count { it.name.startsWith("photo-") } <= before)
    }
}
