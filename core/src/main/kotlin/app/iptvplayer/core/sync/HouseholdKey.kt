package app.iptvplayer.core.sync

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64

internal const val KEY_BYTES = 32
private const val IV_BYTES = 12
private const val SALT_BYTES = 16
private const val ROUNDS = 50_000

internal val BASE64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

/** Der gemeinsame Schluessel aller Geraete, Verfahren siehe docs/SYNC.md. Der Server kennt ihn nicht. */
class HouseholdKey private constructor(private val bytes: ByteArray) {
    private val names = hmac(bytes, "iptv-sync key")
    private val contents = SecretKeySpec(hmac(bytes, "iptv-sync data"), "AES")

    /** Name eines Eintrags auf dem Server, aus dem sich nichts ueber den Inhalt ablesen laesst. */
    fun name(vararg parts: String): String = BASE64.encode(hmac(names, parts.joinToString("\n")))

    fun seal(name: String, text: String): String =
        BASE64.encode(encrypt(contents, random(IV_BYTES), text.encodeToByteArray(), name.encodeToByteArray()))

    /** null, wenn der Inhalt nicht zu [name] und diesem Schluessel gehoert. */
    fun open(name: String, data: String): String? =
        fromBase64(data)?.let { decrypt(contents, it, 0, name.encodeToByteArray()) }?.decodeToString()

    /** Verpackt den Schluessel fuer ein weiteres Geraet, das die Geheimziffern kennt. */
    fun box(secret: String): String {
        val salt = random(SALT_BYTES)
        return BASE64.encode(salt + encrypt(stretch(secret, salt), random(IV_BYTES), bytes, null))
    }

    fun encode(): String = BASE64.encode(bytes)

    override fun toString() = "HouseholdKey(***)"

    companion object {
        fun create() = HouseholdKey(random(KEY_BYTES))

        fun decode(text: String): HouseholdKey? =
            fromBase64(text)?.takeIf { it.size == KEY_BYTES }?.let(::HouseholdKey)

        /** null bei falschen Geheimziffern. */
        fun unbox(box: String, secret: String): HouseholdKey? {
            val bytes = fromBase64(box)?.takeIf { it.size > SALT_BYTES } ?: return null
            return decrypt(stretch(secret, bytes.copyOf(SALT_BYTES)), bytes, SALT_BYTES, null)
                ?.takeIf { it.size == KEY_BYTES }?.let(::HouseholdKey)
        }

        fun digits(count: Int): String = SecureRandom().let { random -> String(CharArray(count) { '0' + random.nextInt(10) }) }
    }
}

internal fun fromBase64(text: String): ByteArray? = try {
    BASE64.decode(text)
} catch (_: IllegalArgumentException) {
    null
}

internal fun random(size: Int) = ByteArray(size).also(SecureRandom()::nextBytes)

private fun hmac(key: ByteArray, text: String): ByteArray = Mac.getInstance("HmacSHA256").run {
    init(SecretKeySpec(key, "HmacSHA256"))
    doFinal(text.encodeToByteArray())
}

private fun stretch(secret: String, salt: ByteArray) = SecretKeySpec(
    SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
        .generateSecret(PBEKeySpec(secret.toCharArray(), salt, ROUNDS, KEY_BYTES * 8)).encoded,
    "AES",
)

internal fun encrypt(key: SecretKeySpec, iv: ByteArray, plain: ByteArray, bound: ByteArray?): ByteArray =
    Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        bound?.let(::updateAAD)
        iv + doFinal(plain)
    }

internal fun decrypt(key: SecretKeySpec, bytes: ByteArray, from: Int, bound: ByteArray?): ByteArray? {
    val start = from + IV_BYTES
    if (bytes.size <= start) return null
    return try {
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, from, IV_BYTES))
            bound?.let(::updateAAD)
            doFinal(bytes, start, bytes.size - start)
        }
    } catch (_: GeneralSecurityException) {
        null
    }
}
