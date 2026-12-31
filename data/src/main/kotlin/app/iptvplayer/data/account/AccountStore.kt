package app.iptvplayer.data.account

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.iptvplayer.core.Account
import app.iptvplayer.core.AccountInfo
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

private val Context.accountDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "account",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * Der gespeicherte Zugang. Laesst sich das Passwort nicht entschluesseln, gilt die App als abgemeldet.
 * Pro Prozess genuegt eine Instanz.
 */
class AccountStore internal constructor(
    private val store: DataStore<Preferences>,
    private val cipher: SecretCipher,
) {
    constructor(context: Context, cipher: SecretCipher = KeystoreCipher()) :
        this(context.applicationContext.accountDataStore, cipher)

    private class Stored(val account: Account, val info: AccountInfo)

    private val stored: Flow<Stored?> = store.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map(::read)

    val account: Flow<Account?> = stored.map { it?.account }.distinctUntilChanged().flowOn(Dispatchers.IO)

    val info: Flow<AccountInfo?> = stored.map { it?.info }.distinctUntilChanged().flowOn(Dispatchers.IO)

    /** Server und Benutzer, auch wenn das Passwort nicht mehr lesbar ist. */
    internal suspend fun identity(): Pair<String, String>? {
        val values = store.data.catch { if (it is IOException) emit(emptyPreferences()) else throw it }.first()
        return (values[SERVER] ?: return null) to (values[USERNAME] ?: return null)
    }

    internal suspend fun save(account: Account, info: AccountInfo) {
        val secret = cipher.encrypt(account.password)
        store.edit {
            it.clear()
            it[SERVER] = account.serverUrl
            it[USERNAME] = account.username
            it[PASSWORD] = secret
            it[ACTIVE] = info.active
            info.expiresAtMs?.let { expires -> it[EXPIRES] = expires }
            info.maxConnections?.let { connections -> it[CONNECTIONS] = connections }
            it[FORMATS] = info.outputFormats.joinToString(",")
        }
    }

    internal suspend fun clear() {
        store.edit { it.clear() }
    }

    private fun read(values: Preferences): Stored? {
        val server = values[SERVER] ?: return null
        val username = values[USERNAME] ?: return null
        val password = values[PASSWORD]?.let(cipher::decrypt) ?: return null
        return Stored(
            Account(server, username, password),
            AccountInfo(
                active = values[ACTIVE] ?: true,
                expiresAtMs = values[EXPIRES],
                maxConnections = values[CONNECTIONS],
                outputFormats = values[FORMATS].orEmpty().split(',').filter { it.isNotEmpty() },
            ),
        )
    }

    private companion object {
        val SERVER = stringPreferencesKey("server")
        val USERNAME = stringPreferencesKey("username")
        val PASSWORD = stringPreferencesKey("password")
        val ACTIVE = booleanPreferencesKey("active")
        val EXPIRES = longPreferencesKey("expires_at")
        val CONNECTIONS = intPreferencesKey("max_connections")
        val FORMATS = stringPreferencesKey("formats")
    }
}
