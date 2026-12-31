package app.iptvplayer.core.xmltv

import app.iptvplayer.core.Channel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChannelMatchingTest {
    private fun key(name: String) = channelName(name).key
    private fun channel(name: String, epgId: String? = null) = Channel("1", 1, name, epgId = epgId)
    private fun epg(id: String, vararg names: String) = XmltvChannel(id, names.toList())

    @Test
    fun removesCountryPrefixes() {
        for (name in listOf("DE | ZDF", "DE: ZDF", "[DE] ZDF", "|DE| ZDF", "DE - ZDF", "(DE) ZDF", "DE ┃ ZDF")) {
            assertEquals(name, ChannelName("zdf", "de"), channelName(name))
        }
        assertEquals(ChannelName("zdf", "de"), channelName("VIP | DE: ZDF"))
        assertEquals(ChannelName("skycinema", null), channelName("Sky: Cinema"))
        assertEquals(ChannelName("skycinema", null), channelName("SKY | Cinema"))
    }

    @Test
    fun removesQualityAndDecoration() {
        for (name in listOf(
            "ZDF SD", "ZDF HD", "ZDF FHD", "ZDF UHD", "ZDF 4K", "ZDF HEVC", "ZDF H265", "ZDF H.265", "ZDF RAW",
            "ZDF HDR", "ZDF 50FPS", "ZDF 50 FPS", "ZDF Full HD", "ZDF HD+", "ZDF ᴴᴰ", "ZDFᴴᴰ", "ZDF ᴿᴬᵂ ⁵⁰ᶠᵖˢ",
            "ZDF ⁴ᴷ", "ZDF (Backup)", "ZDF [Multi]", "ZDF (1080p)", "  Z.D.F  ★ ",
        )) {
            assertEquals(name, "zdf", key(name))
        }
        assertEquals("skysport1", key("Sky Sport HD 1"))
        assertEquals("sat1", key("SAT.1 HD"))
        assertEquals("osterreich", key("Österreich"))
        assertEquals("hdmovies", key("HD Movies"))
    }

    @Test
    fun keepsWhatDistinguishesChannels() {
        assertNotEquals(key("ZDF"), key("ZDFneo"))
        assertNotEquals(key("Das Erste"), key("Das Erste 2"))
        assertNotEquals(key("RTL"), key("RTL 2"))
        assertNotEquals(key("RTL"), key("RTL+"))
        assertNotEquals(key("RTL"), key("RTL +1"))
        assertNotEquals(key("RTL"), key("RTL (+1)"))
        assertNotEquals(key("RTL"), key("RTL HD +1"))
        assertEquals(key("RTL +1"), key("RTL+1"))
        assertEquals("orf2", key("ORF²"))
    }

    @Test
    fun matchesIdThenNameOnly() {
        val matcher = EpgMatcher(
            listOf(epg("ZDF.de", "ZDF"), epg("neo.de", "ZDFneo"), epg("ard.de", "Das Erste HD")),
        )
        assertEquals("ZDF.de", matcher.match(channel("egal", "ZDF.de")))
        assertEquals("ZDF.de", matcher.match(channel("egal", "zdf.DE")))
        assertEquals("ard.de", matcher.match(channel("DE | Das Erste FHD", "unbekannt")))
        assertEquals("ard.de", matcher.match(channel("DE | Das Erste FHD", "")))
        assertNull(matcher.match(channel("Das Erste 2")))
        assertNull(matcher.match(channel("ZDF info")))
        assertNull(matcher.match(channel("HD")))
    }

    @Test
    fun idWinsOverName() {
        val matcher = EpgMatcher(listOf(epg("a", "Eins"), epg("b", "Zwei")))
        assertEquals("b", matcher.match(channel("Eins", "b")))
    }

    @Test
    fun variantsShareOneChannel() {
        val matcher = EpgMatcher(listOf(epg("zdf.de", "ZDF")))
        for (name in listOf("DE: ZDF SD", "DE: ZDF HD", "DE: ZDF FHD")) {
            assertEquals("zdf.de", matcher.match(channel(name)))
        }
    }

    @Test
    fun countriesDecideBetweenNamesakes() {
        val matcher = EpgMatcher(listOf(epg("rtl.hr", "RTL"), epg("rtl.de", "RTL")))
        assertEquals("rtl.de", matcher.match(channel("DE | RTL")))
        assertEquals("rtl.hr", matcher.match(channel("HR | RTL")))
        assertNull(matcher.match(channel("RTL")))
        assertNull(matcher.match(channel("TR | RTL")))
    }

    @Test
    fun foreignNamesakeIsRejected() {
        val matcher = EpgMatcher(listOf(epg("discovery.de", "Discovery"), epg("plain", "Arte")))
        assertNull(matcher.match(channel("US | Discovery")))
        assertEquals("discovery.de", matcher.match(channel("AT | Discovery")))
        assertEquals("discovery.de", matcher.match(channel("Discovery")))
        assertEquals("plain", matcher.match(channel("FR | Arte")))
    }

    @Test
    fun duplicatesPreferLiteralNameThenData() {
        val variants = listOf(epg("one", "ZDF"), epg("two", "ZDF HD"))
        assertEquals("two", EpgMatcher(variants).match(channel("ZDF HD")))
        assertEquals("one", EpgMatcher(variants).match(channel("ZDF FHD")))
        assertEquals("two", EpgMatcher(variants) { it == "two" }.match(channel("ZDF FHD")))
    }
}
