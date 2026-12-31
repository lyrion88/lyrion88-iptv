package app.iptvplayer.core.sync

import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private const val COORDINATE = 32
private const val NUMBER_BYTES = 6

/** Was beide Seiten ausgehandelt haben. [number] zeigt der Fernseher, eingetippt wird sie am Rechner. */
class JoinSecret internal constructor(val number: String, private val boxKey: ByteArray) {
    /** null, wenn die Schachtel nicht von der Gegenseite stammt. */
    fun open(keyBox: String): HouseholdKey? =
        fromBase64(keyBox)?.let { decrypt(SecretKeySpec(boxKey, "AES"), it, 0, null) }?.let { HouseholdKey.decode(BASE64.encode(it)) }

    override fun toString() = "JoinSecret(***)"
}

/** Die Seite dieses Geraets beim Verbinden mit vier Ziffern, Verfahren siehe docs/SYNC.md. */
class JoinHandshake private constructor(
    private val privateKey: PrivateKey,
    private val ownPoint: ByteArray,
    private val ownNonce: ByteArray,
    private val curve: ECPublicKey,
) {
    val publicKey: String = BASE64.encode(ownPoint)
    val nonce: String = BASE64.encode(ownNonce)
    val commit: String = BASE64.encode(sha256("iptv-sync commit", ownPoint, ownNonce))

    /** null, wenn die Werte der Gegenseite ungueltig sind. */
    fun finish(theirPublicKey: String, theirNonce: String): JoinSecret? {
        val point = fromBase64(theirPublicKey) ?: return null
        val nonce = fromBase64(theirNonce)?.takeIf { it.size == KEY_BYTES } ?: return null
        val shared = agree(point) ?: return null
        val transcript = sha256("iptv-sync join", ownPoint, ownNonce, point, nonce)
        val number = BigInteger(1, sha256("iptv-sync number", transcript).copyOf(NUMBER_BYTES)).mod(BigInteger.valueOf(10_000))
        val boxKey = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(transcript, "HmacSHA256"))
            doFinal(shared)
        }
        return JoinSecret(number.toString().padStart(4, '0'), boxKey)
    }

    private fun agree(bytes: ByteArray): ByteArray? {
        if (bytes.size != 1 + 2 * COORDINATE || bytes[0] != 4.toByte()) return null
        val x = BigInteger(1, bytes.copyOfRange(1, 1 + COORDINATE))
        val y = BigInteger(1, bytes.copyOfRange(1 + COORDINATE, bytes.size))
        // Ein Punkt neben der Kurve verriete den eigenen Schluessel. Nicht jede Android-Version prueft das selbst.
        val params = curve.params
        val p = (params.curve.field as ECFieldFp).p
        if (x >= p || y >= p || y.pow(2).mod(p) != (x.pow(3) + params.curve.a * x + params.curve.b).mod(p)) return null
        return try {
            val their = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), params))
            KeyAgreement.getInstance("ECDH").run {
                init(privateKey)
                doPhase(their, true)
                generateSecret()
            }
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    override fun toString() = "JoinHandshake(***)"

    companion object {
        fun create(): JoinHandshake = with(newPair()) { of(private, public as ECPublicKey, random(KEY_BYTES)) }

        internal fun of(privateKey: PrivateKey, publicKey: ECPublicKey, nonce: ByteArray) =
            JoinHandshake(privateKey, publicKey.w.encode(), nonce, publicKey)

        internal fun newPair() = KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"))
            generateKeyPair()
        }

        private fun ECPoint.encode() = byteArrayOf(4) + affineX.fixed() + affineY.fixed()

        /** toByteArray laesst fuehrende Nullen weg und haengt manchmal eine fuer das Vorzeichen an. */
        private fun BigInteger.fixed(): ByteArray = toByteArray().takeLast(COORDINATE).toByteArray().let {
            ByteArray(COORDINATE - it.size) + it
        }
    }
}

private fun sha256(label: String, vararg parts: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run {
    update(label.encodeToByteArray())
    parts.forEach(::update)
    digest()
}
