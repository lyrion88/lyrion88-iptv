package app.iptvplayer.core.sync

import java.math.BigInteger
import java.security.KeyFactory
import java.security.interfaces.ECPublicKey
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JoinHandshakeTest {
    private val values = Json.parseToJsonElement(javaClass.getResource("/sync-vectors.json")!!.readText()).jsonObject
    private val join = values.getValue("join").jsonObject
    private val computer = join.getValue("computer").jsonObject

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

    private fun fixed(side: JsonObject): JoinHandshake {
        val params = (JoinHandshake.newPair().public as ECPublicKey).params
        val point = fromBase64(side.text("publicKey"))!!
        val factory = KeyFactory.getInstance("EC")
        val public = factory.generatePublic(
            ECPublicKeySpec(ECPoint(BigInteger(1, point.copyOfRange(1, 33)), BigInteger(1, point.copyOfRange(33, 65))), params),
        )
        val private = factory.generatePrivate(ECPrivateKeySpec(BigInteger(1, fromBase64(side.text("privateKey"))!!), params))
        return JoinHandshake.of(private, public as ECPublicKey, fromBase64(side.text("nonce"))!!)
    }

    @Test
    fun matchesTheFixedValues() {
        val device = join.getValue("device").jsonObject
        val handshake = fixed(device)
        assertEquals(device.text("publicKey"), handshake.publicKey)
        assertEquals(device.text("nonce"), handshake.nonce)
        assertEquals(device.text("commit"), handshake.commit)
        val secret = handshake.finish(computer.text("publicKey"), computer.text("nonce"))!!
        assertEquals(join.text("number"), secret.number)
        assertEquals(values.text("householdKey"), secret.open(join.text("keyBox"))!!.encode())
    }

    @Test
    fun foreignAndBrokenValuesAreRejected() {
        val handshake = JoinHandshake.create()
        assertNotEquals(handshake.commit, JoinHandshake.create().commit)
        val key = computer.text("publicKey")
        val nonce = computer.text("nonce")
        assertNull(handshake.finish(key, nonce)!!.open(join.text("keyBox")))
        assertNull(handshake.finish(key, "AAAA"))
        assertNull(handshake.finish("kein base64!", nonce))
        assertNull(handshake.finish("AAAA", nonce))
        val offCurve = fromBase64(key)!!.also { it[64] = (it[64] + 1).toByte() }
        assertNull(handshake.finish(BASE64.encode(offCurve), nonce))
    }

    /** Punkte mit fuehrender Null in einer Koordinate kommen in rund jedem 128. Fall vor. */
    @Test
    fun everyPointHasTheFullLength() {
        repeat(600) { assertEquals(87, JoinHandshake.create().publicKey.length) }
    }
}
