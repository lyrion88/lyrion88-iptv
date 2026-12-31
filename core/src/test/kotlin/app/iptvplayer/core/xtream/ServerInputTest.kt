package app.iptvplayer.core.xtream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerInputTest {
    private fun url(input: String) = parseServerInput(input)?.serverUrl

    @Test fun `Eingaben werden vereinheitlicht`() {
        val expected = "http://tv.example.com:8080"
        listOf(
            "tv.example.com:8080",
            "  tv.example.com:8080  ",
            "tv.example.com:8080/",
            "http://tv.example.com:8080///",
            "HTTP://TV.Example.COM:8080",
            "http://http://tv.example.com:8080",
            "http:/tv.example.com:8080",
            "tv.example.com:8080/player_api.php?foo=1",
            "http://tv.example.com:8080/c/",
        ).forEach { assertEquals(it, expected, url(it)) }
        assertEquals("https://tv.example.com", url("https://tv.example.com/"))
        assertEquals("http://192.168.0.2", url("192.168.0.2"))
        assertEquals("http://[::1]:80", url("[::1]:80"))
        assertEquals("http://tv.example.com", url("tv.example.com:"))
    }

    @Test fun `Ohne http davor bleibt offen, ob es https kann`() {
        assertEquals(false, parseServerInput("tv.example.com:8080/get.php?u=http://x")!!.schemeGiven)
        assertEquals(true, parseServerInput("http://tv.example.com")!!.schemeGiven)
        assertEquals(true, parseServerInput("https://tv.example.com")!!.schemeGiven)
    }

    @Test fun `Zugangsdaten aus der Adresse`() {
        val result = parseServerInput("HTTP://TV.example.com:80/get.php?USERNAME=Max&password=a%26B+c&type=m3u_plus")!!
        assertEquals("http://tv.example.com:80", result.serverUrl)
        assertEquals("Max", result.username)
        assertEquals("a&B c", result.password)

        val broken = parseServerInput("host/player_api.php?username=&password=100%")!!
        assertNull(broken.username)
        assertEquals("100%", broken.password)
        assertNull(parseServerInput("host")!!.password)
    }

    @Test fun `Unbrauchbares ergibt null`() {
        listOf("", "   ", "http://", "ftp://host", "tv example.com", "host:abc", "host:99999", "a:b:c", "[::1", "/pfad")
            .forEach { assertNull(it, parseServerInput(it)) }
    }
}
