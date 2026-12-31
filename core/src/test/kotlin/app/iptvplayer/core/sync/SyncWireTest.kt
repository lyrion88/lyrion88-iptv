package app.iptvplayer.core.sync

import app.iptvplayer.core.Account
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncWireTest {
    private val key = HouseholdKey.create()
    private val watch = WatchContent("default", "main", "Episode", "42", "Titel", parentId = "7", positionMs = 5)

    @Test
    fun entriesSurviveTheRoundTrip() {
        val contents = listOf(
            watch, ProfileContent("p", "Käthe 🦁", 3, "orc", 9, true), FavoriteContent("p", "main", "Live", "1", true),
            SharedContent("Account", "main", null), SharedContent("Setting", "x", ""),
        )
        for (content in contents) {
            val entry = SyncWire.seal(key, content, 17)!!
            assertEquals(17L, entry.updatedAtMs)
            assertEquals(content, SyncWire.open(key, entry))
            assertEquals(entry.key, SyncWire.seal(key, content, 18)!!.key)
        }
        assertEquals(contents.size, contents.map { key.name(*it.identity) }.toSet().size)
    }

    @Test
    fun foreignKeysAndSwappedEntriesAreRejected() {
        val entry = SyncWire.seal(key, watch, 1)!!
        assertNull(SyncWire.open(HouseholdKey.create(), entry))
        assertNull(SyncWire.open(key, entry.copy(key = key.name("watch", "x"))))
        assertNull(SyncWire.open(key, entry.copy(data = "AAAA")))
        assertNull(SyncWire.open(key, entry.copy(data = "kein base64!")))
        // Eine Art, die erst eine neuere App kennt.
        assertNull(SyncWire.open(key, WireEntry("k", 1, key.seal("k", """{"type":"neu","id":"1"}"""))))
    }

    @Test
    fun theKeyTravelsOnlyWithTheRightDigits() {
        val secret = HouseholdKey.digits(8)
        assertTrue(Regex("\\d{8}").matches(secret))
        val box = key.box(secret)
        assertEquals(key.encode(), HouseholdKey.unbox(box, secret)!!.encode())
        assertNull(HouseholdKey.unbox(box, secret.reversed() + "1"))
        assertNull(HouseholdKey.unbox("AAAA", secret))
        assertEquals(key.encode(), HouseholdKey.decode(key.encode())!!.encode())
        assertNull(HouseholdKey.decode("AAAA"))
    }

    /** Dieselben Werte prueft das Programm, das am Rechner Codes ausstellt. */
    @Test
    fun matchesTheFixedValues() {
        val values = Json.parseToJsonElement(javaClass.getResource("/sync-vectors.json")!!.readText()).jsonObject
        val box = values.getValue("keyBox").jsonObject
        val fixed = HouseholdKey.unbox(box.text("keyBox"), box.text("secretDigits"))!!
        assertEquals(values.text("householdKey"), fixed.encode())
        for (entry in values.getValue("entries").jsonArray.map { it.jsonObject }) {
            val parts = entry.getValue("keyParts").jsonArray.map { it.jsonPrimitive.content }
            assertEquals(entry.text("key"), fixed.name(*parts.toTypedArray()))
            assertEquals(entry.text("plaintext"), fixed.open(entry.text("key"), entry.text("data")))
        }
    }

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

    @Test
    fun messagesNameEveryFieldAndIgnoreUnknownOnes() {
        val body = SyncWire.request(SyncRequest(0, listOf(WireEntry("k", 0, "d"))))
        assertEquals("""{"cursor":0,"entries":[{"key":"k","updatedAtMs":0,"data":"d"}]}""", body)
        val response = SyncWire.response("""{"cursor":17,"more":true,"neu":1,"entries":[]}""")!!
        assertEquals(17L, response.cursor)
        assertTrue(response.more)
        assertNull(SyncWire.pairAnswer("""{"token":"t","deviceId":"d","keyBox":null}""")!!.keyBox)
    }

    @Test
    fun foreignAnswersAreNull() {
        for (body in listOf("", "<html></html>", "[]", "null", """{"error":"x"}""")) {
            assertNull(body, SyncWire.response(body))
            assertNull(body, SyncWire.pairAnswer(body))
            assertNull(body, SyncWire.codeAnswer(body))
            assertNull(body, SyncWire.account(body))
        }
    }

    @Test
    fun longTextsAreCutAndHugeValuesStayHere() {
        val long = watch.copy(title = "x".repeat(499) + "🦁", imageUrl = "h".repeat(2001))
        val cut = SyncWire.open(key, SyncWire.seal(key, long, 1)!!) as WatchContent
        assertEquals("x".repeat(499), cut.title)
        assertNull(cut.imageUrl)
        assertNull(SyncWire.seal(key, SharedContent("Setting", "x", "y".repeat(20_000)), 1))
    }

    @Test
    fun accountText() {
        val account = Account("http://anbieter:80", "nutzer", "pass\"wort")
        assertEquals(account, SyncWire.account(SyncWire.accountText(account)))
    }

    @Test
    fun serverAddress() {
        assertEquals("https://sync.example.org", parseSyncServer(" sync.example.org/ "))
        assertEquals("https://example.org:8443/iptv", parseSyncServer("https://example.org:8443/iptv/"))
        assertEquals("http://10.0.2.2:8787", parseSyncServer("http://10.0.2.2:8787"))
        assertEquals("http://192.168.178.5:8787", parseSyncServer("HTTP://192.168.178.5:8787"))
        for (bad in listOf("", "https://", "http://example.org", "http://10.example.org", "ftp://10.0.0.1", "a b.de", "https://user:pw@example.org")) {
            assertNull(bad, parseSyncServer(bad))
        }
    }
}
