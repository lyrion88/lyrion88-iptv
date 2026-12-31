package app.iptvplayer.tv.ui.photo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiverHttpTest {
    private val authority = "192.168.0.2:40000"

    private fun head(text: String) = readHead(text.byteInputStream(Charsets.ISO_8859_1))

    private fun status(text: String): Int = assertThrows(HttpError::class.java) { head(text) }.status

    private fun route(method: String, path: String, vararg headers: Pair<String, String>) =
        route(RequestHead(method, path, mapOf("host" to authority) + headers), authority, "abc234")

    private fun rejected(route: Route) = (route as Route.Reject).status

    @Test
    fun readsHeadAndLeavesBody() {
        val input = "POST /abc234 HTTP/1.1\r\nHost: $authority\r\nContent-Length: 2\r\n\r\nhi".byteInputStream()
        val head = readHead(input)
        assertEquals("POST", head.method)
        assertEquals("/abc234", head.path)
        assertEquals("2", head.headers["content-length"])
        assertEquals("hi", input.readBytes().decodeToString())
    }

    @Test
    fun rejectsBrokenHeads() {
        assertEquals(400, status("\u0016\u0003\u0001"))
        assertEquals(400, status("GET /\r\n\r\n"))
        assertEquals(400, status("GET / HTTP/1.1\r\nHost"))
        assertEquals(400, status("GET / HTTP/1.1\r\nohne Doppelpunkt\r\n\r\n"))
        assertEquals(400, status("GET / HTTP/1.1\r\nHost : a\r\n\r\n"))
        assertEquals(400, status("GET / HTTP/1.1\r\nHost: a\r\nHost: b\r\n\r\n"))
        assertEquals(400, status("GET / HTTP/1.1\r\nContent-Length: 1\r\ncontent-length: 2\r\n\r\n"))
    }

    @Test
    fun limitsHeadSize() {
        assertEquals(431, status("GET / HTTP/1.1\r\nX: ${"a".repeat(MAX_HEAD_BYTES)}\r\n\r\n"))
    }

    @Test
    fun servesPageOnlyOnCodePath() {
        assertEquals(Route.Page, route("GET", "/abc234"))
        for (path in listOf("/", "/abc235", "/abc234/", "/abc234?x=1", "/ABC234", "http://$authority/abc234")) {
            val reject = route("GET", path) as Route.Reject
            assertEquals(path, 404, reject.status)
            assertTrue(path, reject.guess)
        }
        assertFalse((route("GET", "/favicon.ico") as Route.Reject).guess)
        assertEquals(405, rejected(route("PUT", "/abc234")))
    }

    @Test
    fun checksHostBeforeAnythingElse() {
        for (host in listOf("evil.example:40000", "192.168.0.2", "192.168.0.2:40001", "")) {
            val reject = route(RequestHead("GET", "/abc234", mapOf("host" to host)), authority, "abc234") as Route.Reject
            assertEquals(host, 403, reject.status)
            assertFalse(reject.guess)
        }
        assertEquals(403, rejected(route(RequestHead("GET", "/abc234", emptyMap()), authority, "abc234")))
    }

    @Test
    fun checksUpload() {
        val length = "content-length"
        assertEquals(10, (route("POST", "/abc234", length to "10") as Route.Upload).length)
        assertTrue(route("POST", "/abc234", length to "10", "origin" to "http://$authority") is Route.Upload)
        assertTrue(route("POST", "/abc234", length to "$MAX_BODY_BYTES") is Route.Upload)
        assertEquals(403, rejected(route("POST", "/abc234", length to "10", "origin" to "http://evil.example")))
        assertEquals(403, rejected(route("POST", "/abc234", length to "10", "origin" to "null")))
        assertEquals(411, rejected(route("POST", "/abc234")))
        assertEquals(411, rejected(route("POST", "/abc234", length to "10", "transfer-encoding" to "chunked")))
        assertEquals(400, rejected(route("POST", "/abc234", length to "-1")))
        assertEquals(400, rejected(route("POST", "/abc234", length to "+5")))
        assertEquals(400, rejected(route("POST", "/abc234", length to "0")))
        assertEquals(413, rejected(route("POST", "/abc234", length to "${MAX_BODY_BYTES + 1}")))
        assertEquals(413, rejected(route("POST", "/abc234", length to "99999999999999999999")))
    }

    @Test
    fun codesAreShortAndUnambiguous() {
        val codes = List(200) { newCode() }
        assertTrue(codes.all { code -> code.length == 6 && code.all { it in CODE_ALPHABET } })
        assertTrue(CODE_ALPHABET.none { it in "ilo01" })
        assertNotEquals(1, codes.toSet().size)
    }

    @Test
    fun limitsImageSizes() {
        assertTrue(isAcceptableSize(512, 512))
        assertTrue(isAcceptableSize(8000, 5000))
        assertFalse(isAcceptableSize(-1, -1))
        assertFalse(isAcceptableSize(15, 500))
        assertFalse(isAcceptableSize(8193, 100))
        assertFalse(isAcceptableSize(8192, 8192))
        assertEquals(1, sampleSize(511, 511))
        assertEquals(2, sampleSize(512, 900))
        assertEquals(8, sampleSize(3000, 4000))
        // Sehr schmal: die kurze Seite zählt nicht mehr, sobald es zu viele Punkte würden.
        assertTrue((8000 / sampleSize(8000, 300)) * (300 / sampleSize(8000, 300)) <= 4_000_000)
    }
}
