package app.iptvplayer.tv.ui.login

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.core.ProviderException
import app.iptvplayer.tv.ui.common.ActionButton
import app.iptvplayer.tv.ui.common.EntryField
import app.iptvplayer.tv.ui.common.Logo
import app.iptvplayer.tv.ui.common.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** [login] wirft [ProviderException]. Bei Erfolg wechselt der Aufrufer den Bildschirm. */
@Composable
fun LoginScreen(
    login: suspend (server: String, username: String, password: String) -> Unit,
    /** Schon mit anderen Geraeten verbunden, die aber keinen Zugang haben. */
    connected: Boolean,
    /** Ein eigener Server ist vorgesehen. Dann soll niemand erst Zugangsdaten tippen, die von dort kommen. */
    serverFirst: Boolean,
    onConnect: () -> Unit,
) {
    var byHand by rememberSaveable { mutableStateOf(false) }
    if (serverFirst && !connected && !byHand) {
        WelcomeScreen(onConnect, onByHand = { byHand = true })
        return
    }
    BackHandler(enabled = byHand) { byHand = false }

    var server by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    // Bewusst nicht gespeichert, sonst laege das Passwort im Zustand der Activity.
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val serverFocus = remember { FocusRequester() }
    val userFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    val buttonFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) { serverFocus.requestFocus() }

    fun submit() {
        if (busy) return
        // Ein vollstaendiger Link vom Anbieter enthaelt die Zugangsdaten schon.
        val isLink = "username=" in server && "password=" in server
        if (server.isBlank() || !isLink && (username.isBlank() || password.isBlank())) {
            message = "Bitte Server, Benutzername und Passwort eingeben."
            return
        }
        busy = true
        message = null
        scope.launch {
            try {
                login(server.trim(), username.trim(), password.trim())
            } catch (e: ProviderException) {
                message = e.userMessage()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "Der Zugang ließ sich nicht speichern."
            } finally {
                busy = false
            }
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(560.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Logo(Modifier.padding(bottom = 6.dp))
            Text("Anmelden", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(
                if (connected) {
                    "Deine Geräte sind verbunden, haben aber noch keinen Zugang gespeichert. Einmal hier anmelden, dann haben ihn alle."
                } else {
                    "Mit den Xtream-Zugangsdaten deines Anbieters. Bei „Server“ geht auch der vollständige Link."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            EntryField(
                server, { server = it }, "Server, zum Beispiel http://anbieter.tv:8080",
                Modifier.fillMaxWidth().focusRequester(serverFocus), height = 44.dp,
                keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, onDone = { userFocus.requestFocus() },
            )
            EntryField(
                username, { username = it }, "Benutzername",
                Modifier.fillMaxWidth().focusRequester(userFocus), height = 44.dp,
                imeAction = ImeAction.Next, onDone = { passwordFocus.requestFocus() },
            )
            EntryField(
                password, { password = it }, "Passwort",
                Modifier.fillMaxWidth().focusRequester(passwordFocus).focusProperties { down = buttonFocus }, height = 44.dp,
                keyboardType = KeyboardType.Password, imeAction = ImeAction.Go, hidden = !showPassword,
                onDone = {
                    buttonFocus.requestFocus()
                    submit()
                },
            )
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton(
                    if (busy) "Wird geprüft …" else "Anmelden",
                    ::submit,
                    Modifier.focusRequester(buttonFocus),
                )
                ActionButton(if (showPassword) "Passwort verbergen" else "Passwort zeigen", { showPassword = !showPassword })
                if (!connected) ActionButton("Mit Server verbinden", onConnect)
            }
            Text(
                message.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.heightIn(min = 44.dp),
            )
        }
    }
}

@Composable
private fun WelcomeScreen(onConnect: () -> Unit, onByHand: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(560.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Logo(Modifier.padding(bottom = 6.dp))
            Text("Willkommen", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(
                "Mit dem Server verbunden kommen Zugang, Profile und Verlauf von selbst. Dafür erscheinen hier vier Ziffern, " +
                    "die in der Verwaltung am PC eingetippt werden.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton("Mit Server verbinden", onConnect, Modifier.focusRequester(focus))
                ActionButton("Zugang selbst eingeben", onByHand)
            }
        }
    }
}
