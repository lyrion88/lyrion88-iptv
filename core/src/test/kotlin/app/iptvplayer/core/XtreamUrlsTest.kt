package app.iptvplayer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class XtreamUrlsTest {
    private val account = Account("http://tv.example:8080", "max muster", "p&ss/1")
    private val urls = XtreamUrls(account)

    @Test fun `Sonderzeichen werden kodiert`() {
        assertEquals(
            "http://tv.example:8080/player_api.php?username=max%20muster&password=p%26ss%2F1&action=get_vod_info&vod_id=7",
            urls.api("get_vod_info", "vod_id" to "7"),
        )
        assertEquals("http://tv.example:8080/live/max%20muster/p%26ss%2F1/5.ts", urls.live("5"))
    }

    @Test fun `HLS nur, wenn der Zugang kein TS erlaubt`() {
        assertEquals("m3u8", liveExtension(listOf("m3u8", "rtmp")))
        assertEquals("ts", liveExtension(listOf("m3u8", "ts")))
        assertEquals("ts", liveExtension(emptyList()))
    }

    @Test fun `Zugangsdaten stehen nicht im Text`() = assertFalse(account.toString().contains("max"))
}
