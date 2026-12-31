package app.iptvplayer.data.account

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Verschluesselt das Passwort fuer die Ablage. */
interface SecretCipher {
    fun encrypt(plain: String): String

    /** null, wenn der Text nicht mehr lesbar ist, etwa weil der Schluessel verloren ging. */
    fun decrypt(secret: String): String?
}

/** AES-GCM mit einem Schluessel, der den Android Keystore nie verlaesst. */
class KeystoreCipher(private val alias: String = "iptv_account") : SecretCipher {
    override fun encrypt(plain: String): String = try {
        seal(plain, key() ?: createKey())
    } catch (_: Exception) {
        // Ein unbrauchbar gewordener Schluessel wird ersetzt, das alte Passwort ist ohnehin verloren.
        keyStore().deleteEntry(alias)
        seal(plain, createKey())
    }

    override fun decrypt(secret: String): String? = try {
        val bytes = Base64.decode(secret, Base64.NO_WRAP)
        key()?.let { key ->
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, IV_BYTES))
            String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES), Charsets.UTF_8)
        }
    } catch (_: Exception) {
        null
    }

    private fun seal(plain: String, key: SecretKey): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return Base64.encodeToString(cipher.iv + cipher.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private fun key(): SecretKey? = keyStore().getKey(alias, null) as? SecretKey

    private fun createKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
        init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        generateKey()
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
