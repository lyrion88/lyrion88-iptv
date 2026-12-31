package app.iptvplayer.data.account

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.iptvplayer.core.ProviderException
import app.iptvplayer.data.catalog.FakeProvider
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Ersatz fuer den Android Keystore, den es unter Robolectric nicht gibt. */
private class FakeCipher : SecretCipher {
    var keyLost = false
    override fun encrypt(plain: String) = "x" + plain.reversed()
    override fun decrypt(secret: String) = if (keyLost) null else secret.drop(1).reversed()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class AccountRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    private val provider = FakeProvider()
    private val cipher = FakeCipher()
    private val scope = CoroutineScope(Dispatchers.IO + Job())
    private val file by lazy { File(folder.root, "account.preferences_pb") }
    private val data by lazy { PreferenceDataStoreFactory.create(scope = scope) { file } }
    private val store by lazy { AccountStore(data, cipher) }
    private val calls = mutableListOf<String>()
    private val repository by lazy {
        AccountRepositoryImpl(
            store = store,
            client = HttpClients.create(),
            clearCatalog = { calls += "catalog" },
            logoutHooks = listOf({ calls += "epg" }, { calls += "user" }),
        )
    }

    @After fun tearDown() {
        scope.cancel()
        provider.close()
    }

    private fun account() = runBlocking { repository.account.first() }

    private fun login(server: String = provider.url, user: String = "nutzer", password: String = "geheim") =
        runBlocking { repository.login(server, user, password) }

    private inline fun <reified T : ProviderException> rejects(block: () -> Unit) {
        try {
            block()
            fail("${T::class.java.simpleName} erwartet")
        } catch (e: ProviderException) {
            assertTrue(e.toString(), e is T)
        }
    }

    @Test fun `Anmeldung wird erst geprueft, dann gespeichert`() {
        assertNull(account())
        val info = login(server = "  ${provider.url.uppercase()}/  ")
        assertEquals(2, info.maxConnections)
        assertEquals(provider.url, account()!!.serverUrl)
        assertEquals("geheim", account()!!.password)
        assertEquals(info, runBlocking { repository.info.first() })
        assertFalse("geheim" in file.readBytes().toString(Charsets.ISO_8859_1))
        assertEquals(listOf("catalog"), calls)
    }

    @Test fun `Ohne Angabe erst https, dann http`() {
        login(server = provider.url.removePrefix("http://"))
        assertEquals("Der Testserver kann nur http", provider.url, account()!!.serverUrl)
        provider.answer("login", """{"user_info":{"auth":0}}""")
        rejects<ProviderException.WrongCredentials> { login(server = provider.url.removePrefix("http://")) }
    }

    @Test fun `Zugangsdaten aus einer get-Adresse`() {
        login(server = "${provider.url}/get.php?username=aus&password=adresse", user = "", password = "")
        assertEquals("aus", account()!!.username)
        assertEquals("adresse", account()!!.password)
    }

    @Test fun `Abgelehnte Anmeldungen speichern nichts`() {
        provider.answer("login", """{"user_info":{"auth":0}}""")
        rejects<ProviderException.WrongCredentials> { login() }
        provider.answer("login", "", code = 403)
        rejects<ProviderException.WrongCredentials> { login() }
        provider.answer("login", """{"user_info":{"auth":1,"status":"Expired"}}""")
        rejects<ProviderException.AccountInactive> { login() }
        provider.answer("login", "<html>Fehler</html>")
        rejects<ProviderException.InvalidResponse> { login() }
        rejects<ProviderException.Unreachable> { login(server = "kein server") }
        rejects<ProviderException.WrongCredentials> { login(password = "") }
        assertNull(account())
        assertTrue(calls.isEmpty())
    }

    @Test fun `Abgelaufen wird beim gespeicherten Zugang vermerkt, ein Serverfehler nicht`() {
        login()
        provider.answer("login", "", code = 502)
        rejects<ProviderException.Unreachable> { login() }
        assertTrue(runBlocking { repository.info.first() }!!.active)
        provider.answer("login", """{"user_info":{"auth":1,"status":"Expired"}}""")
        rejects<ProviderException.AccountInactive> { login() }
        assertFalse(runBlocking { repository.info.first() }!!.active)
        assertEquals("geheim", account()!!.password)
    }

    @Test fun `Nur ein anderer Zugang verwirft den Katalog`() {
        login()
        calls.clear()
        login(password = "neu")
        assertTrue(calls.isEmpty())
        login(user = "anderer")
        assertEquals(listOf("catalog"), calls)
    }

    @Test fun `Verlorener Schluessel gilt als abgemeldet`() {
        login()
        cipher.keyLost = true
        assertNull(account())
        assertNull(runBlocking { repository.info.first() })
        cipher.keyLost = false
        calls.clear()
        login()
        assertTrue(calls.isEmpty())
    }

    @Test fun `Abmelden loescht alles, auch wenn ein Schritt scheitert`() {
        login()
        calls.clear()
        val failing = AccountRepositoryImpl(
            store, HttpClients.create(),
            clearCatalog = { error("Datenbank") },
            logoutHooks = listOf({ calls += "epg" }),
        )
        try {
            runBlocking { failing.logout() }
            fail("Fehler erwartet")
        } catch (_: IllegalStateException) {
        }
        assertNull(account())
        assertEquals(listOf("epg"), calls)

        calls.clear()
        runBlocking { repository.logout() }
        assertEquals(listOf("catalog", "epg", "user"), calls)
    }
}
