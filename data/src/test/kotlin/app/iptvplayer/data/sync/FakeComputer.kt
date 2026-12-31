package app.iptvplayer.data.sync

import app.iptvplayer.core.sync.HouseholdKey
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse

/** Rechner und Server beim Verbinden mit vier Ziffern, unabhaengig von der App nach docs/SYNC.md geschrieben. */
class FakeComputer(private val household: HouseholdKey) {
    private val pair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }
    private val public = pair.public as ECPublicKey
    private val point = byteArrayOf(4) + bytes(public.w.affineX) + bytes(public.w.affineY)
    private val nonce = ByteArray(32) { it.toByte() }
    private var commit = ""
    private var confirmed = false
    var deviceName = ""
    var number = ""
    var refuse = false
    var skipNumber = false

    /** Statt der richtigen Schachtel. */
    var box: String? = null

    fun type(shown: String) {
        check(shown == number) { "Die Ziffern unterscheiden sich" }
        confirmed = true
    }

    fun answer(body: JsonObject): MockResponse {
        fun text(name: String) = body[name]?.jsonPrimitive?.content
        text("commit")?.let {
            commit = it
            deviceName = text("deviceName").orEmpty()
            return MockResponse(body = """{"joinId":"j","expiresAtMs":5}""")
        }
        text("publicKey")?.let { their ->
            finish(decode(their), decode(text("nonce")!!))
            return MockResponse(body = """{"status":"revealed"}""")
        }
        return when {
            skipNumber -> done()
            number.isEmpty() -> MockResponse(body = """{"status":"offer","publicKey":"${encode(point)}","nonce":"${encode(nonce)}"}""")
            !confirmed -> MockResponse(body = """{"status":"revealed"}""")
            refuse -> MockResponse(code = 403, body = """{"error":"closed"}""")
            else -> done()
        }
    }

    private fun done() = MockResponse(body = """{"status":"done","token":"geheim","deviceId":"d","keyBox":"${box ?: "AAAA"}"}""")

    private fun finish(theirPoint: ByteArray, theirNonce: ByteArray) {
        check(encode(hash("iptv-sync commit", theirPoint, theirNonce)) == commit) { "commit passt nicht" }
        val transcript = hash("iptv-sync join", theirPoint, theirNonce, point, nonce)
        number = "%04d".format(BigInteger(1, hash("iptv-sync number", transcript).copyOf(6)).toLong() % 10_000)
        val w = ECPoint(BigInteger(1, theirPoint.copyOfRange(1, 33)), BigInteger(1, theirPoint.copyOfRange(33, 65)))
        val shared = KeyAgreement.getInstance("ECDH").run {
            init(pair.private)
            doPhase(KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(w, public.params)), true)
            generateSecret()
        }
        val key = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(transcript, "HmacSHA256"))
            doFinal(shared)
        }
        val iv = ByteArray(12) { 7 }
        val sealed = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            doFinal(decode(household.encode()))
        }
        if (box == null) box = encode(iv + sealed)
    }

    private fun bytes(value: BigInteger) = value.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else ByteArray(32 - it.size) + it }
    private fun hash(label: String, vararg parts: ByteArray) = MessageDigest.getInstance("SHA-256").run {
        update(label.encodeToByteArray())
        parts.forEach(::update)
        digest()
    }
    private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    private fun decode(text: String) = Base64.getUrlDecoder().decode(text)
}
