package app.iptvplayer.data.account

import app.iptvplayer.core.Account
import app.iptvplayer.core.AccountInfo
import app.iptvplayer.core.AccountRepository
import app.iptvplayer.core.ProviderException
import app.iptvplayer.core.XtreamUrls
import app.iptvplayer.core.xtream.XtreamParser
import app.iptvplayer.core.xtream.parseServerInput
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * [clearCatalog] verwirft die geladenen Inhalte, beim Abmelden und beim Wechsel auf einen anderen Zugang.
 * [logoutHooks] laufen nur beim Abmelden, etwa um EPG und Nutzerdaten zu loeschen.
 */
class AccountRepositoryImpl(
    private val store: AccountStore,
    private val client: OkHttpClient,
    private val clearCatalog: suspend () -> Unit,
    private val logoutHooks: List<suspend () -> Unit> = emptyList(),
    /** Laeuft, bevor ein neuer oder geaenderter Zugang gilt. */
    private val onChange: suspend (Account) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) : AccountRepository {
    private val mutex = Mutex()

    /** Kurz, weil viele Anbieter nur http sprechen, und ohne Umleitung zurueck ins Unverschluesselte. */
    private val httpsProbe = client.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build()

    override val account: Flow<Account?> = store.account
    override val info: Flow<AccountInfo?> = store.info

    override suspend fun login(server: String, username: String, password: String): AccountInfo = mutex.withLock {
        withContext(Dispatchers.IO) {
            val input = parseServerInput(server) ?: throw ProviderException.Unreachable()
            val typed = Account(
                serverUrl = input.serverUrl,
                username = username.trim().ifEmpty { input.username.orEmpty() },
                password = password.trim().ifEmpty { input.password.orEmpty() },
            )
            if (typed.username.isEmpty() || typed.password.isEmpty()) throw ProviderException.WrongCredentials()

            val (account, info) = (if (input.schemeGiven) null else encrypted(typed)) ?: (typed to check(typed, client))
            if (!info.active) {
                // Beim gespeicherten Zugang festhalten, damit die Einstellungen nicht weiter "aktiv" zeigen.
                if (store.identity() == account.serverUrl to account.username) store.save(account, info)
                throw ProviderException.AccountInactive()
            }

            // Ein Wechsel darf nicht halb stehen bleiben, wenn der Aufrufer abbricht.
            withContext(NonCancellable) {
                if (store.account.first() != account) onChange(account)
                replace(account, info)
            }
            info
        }
    }

    /** Benutzername und Passwort stehen in jeder Adresse, deshalb zuerst https. null, wenn der Anbieter es nicht kann. */
    private suspend fun encrypted(typed: Account): Pair<Account, AccountInfo>? {
        val account = typed.copy(serverUrl = typed.serverUrl.replaceFirst("http://", "https://"))
        var answered = false
        return try {
            account to check(account, httpsProbe) { answered = true }
        } catch (e: ProviderException) {
            // Nur ein echtes Nein des Anbieters gilt. Auf dem https-Port kann auch etwas ganz anderes antworten.
            if (answered && e is ProviderException.WrongCredentials) throw e
            null
        }
    }

    private suspend fun check(account: Account, client: OkHttpClient, onAnswer: () -> Unit = {}): AccountInfo =
        client.fetch(XtreamUrls(account).api(), { ProviderException.Unreachable() }) {
            onAnswer()
            XtreamParser.accountInfo(it, clock())
        }

    override suspend fun adopt(latest: suspend () -> Account?): Unit = mutex.withLock {
        withContext(Dispatchers.IO + NonCancellable) {
            val account = latest() ?: return@withContext
            // Laufzeit und Streams traegt die Pruefung beim naechsten Laden nach.
            if (store.account.first() != account) replace(account, AccountInfo(true, null, null, emptyList()))
        }
    }

    private suspend fun replace(account: Account, info: AccountInfo) {
        if (store.identity() != account.serverUrl to account.username) {
            // Erst abmelden, damit niemand waehrend des Loeschens fuer den alten Zugang nachlaedt.
            store.clear()
            clearCatalog()
        }
        store.save(account, info)
    }

    /** Loescht in jedem Fall alles Erreichbare und meldet danach den ersten Fehler. */
    override suspend fun logout(): Unit = mutex.withLock {
        withContext(Dispatchers.IO + NonCancellable) {
            store.clear()
            var failure: Throwable? = null
            for (step in listOf(clearCatalog) + logoutHooks) {
                try {
                    step()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    failure = failure ?: e
                }
            }
            failure?.let { throw it }
        }
    }
}
