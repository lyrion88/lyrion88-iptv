package app.iptvplayer.tv.ui.devices

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.core.DeviceSyncException
import app.iptvplayer.core.JoinStep
import app.iptvplayer.tv.ui.common.ActionButton
import app.iptvplayer.tv.ui.common.EntryField
import app.iptvplayer.tv.ui.common.GroupsOfFour
import app.iptvplayer.tv.ui.common.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch

/**
 * Verbindet dieses Geraet mit den anderen: mit vier Ziffern, die hier stehen und am Rechner eingetippt werden, oder
 * mit einem langen Code. [connect] und [join] werfen [DeviceSyncException], danach folgt [onDone].
 */
@Composable
fun ConnectScreen(
    defaultServer: String,
    connect: suspend (server: String, code: String) -> Unit,
    join: suspend (server: String, confirm: suspend () -> Boolean, onStep: (JoinStep) -> Unit) -> Unit,
    askBeforeJoining: Boolean,
    onDone: () -> Unit,
    onBack: () -> Unit,
) {
    // Ohne vorgesehenen Server muss dessen Adresse erst eingegeben werden, das geht nur auf der anderen Seite.
    var withCode by remember { mutableStateOf(defaultServer.isEmpty()) }
    var server by remember { mutableStateOf(defaultServer) }
    if (withCode) {
        CodeScreen(
            server, { server = it }, connect, onDone,
            onBack = { if (defaultServer.isEmpty()) onBack() else withCode = false },
            onNumber = { withCode = false },
        )
    } else {
        NumberScreen(server, join, askBeforeJoining, onDone, onBack, onCode = { withCode = true })
    }
}

/** Zeigt die vier Ziffern und wartet, bis sie am Rechner bestaetigt sind. */
@Composable
private fun NumberScreen(
    server: String,
    join: suspend (server: String, confirm: suspend () -> Boolean, onStep: (JoinStep) -> Unit) -> Unit,
    askBeforeJoining: Boolean,
    onDone: () -> Unit,
    onBack: () -> Unit,
    onCode: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var attempt by remember { mutableIntStateOf(0) }
    var step by remember { mutableStateOf<JoinStep?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var question by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    val focus = remember { FocusRequester() }
    BackHandler(onBack = onBack)

    LaunchedEffect(attempt) {
        step = null
        message = null
        try {
            join(
                server,
                {
                    if (askBeforeJoining) CompletableDeferred<Boolean>().also { question = it }.await() else true
                },
                { step = it },
            )
            onDone()
        } catch (e: DeviceSyncException) {
            message = e.userMessage()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            message = "Die Verbindung ließ sich nicht speichern."
        } finally {
            question = null
        }
    }
    // Die Knoepfe wechseln mit dem Stand, der Fokus soll dabei nicht verloren gehen.
    LaunchedEffect(message != null, question) { focus.requestFocus() }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(600.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Mit Server verbinden", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            val shown = step
            val text = when {
                message != null -> message.orEmpty()
                question != null -> "Steht am PC jetzt „Stick verbunden“? Nur dann übernehmen: Dieses Gerät teilt danach " +
                    "seinen Zugang, seine Profile und seinen Verlauf."
                shown is JoinStep.ShowNumber -> "Diese Zahl in der Verwaltung am PC eintippen:"
                shown is JoinStep.NotOpen && shown.busy -> "Es hat sich schon ein anderes Gerät gemeldet. Bitte in der " +
                    "Verwaltung am PC noch einmal auf „Stick koppeln“ klicken."
                shown is JoinStep.NotOpen -> "Bitte jetzt in der Verwaltung am PC die Gruppe wählen und auf „Stick koppeln“ " +
                    "klicken. Danach erscheinen hier vier Ziffern."
                else -> "Einen Moment …"
            }
            Text(text, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant)
            Box(Modifier.height(130.dp), contentAlignment = Alignment.CenterStart) {
                if (shown is JoinStep.ShowNumber && message == null && question == null) {
                    Text(
                        shown.number.toList().joinToString(" "),
                        fontSize = 96.sp,
                        fontWeight = FontWeight.Bold,
                        color = scheme.primary,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val asked = question
                when {
                    asked != null -> {
                        ActionButton("Übernehmen", { asked.complete(true) }, Modifier.focusRequester(focus))
                        ActionButton("Nicht übernehmen", { asked.complete(false) })
                    }
                    message != null -> {
                        ActionButton("Noch einmal", { attempt++ }, Modifier.focusRequester(focus))
                        ActionButton("Langen Code eingeben", onCode)
                        ActionButton("Zurück", onBack)
                    }
                    else -> {
                        ActionButton("Zurück", onBack, Modifier.focusRequester(focus))
                        ActionButton("Langen Code eingeben", onCode)
                    }
                }
            }
        }
    }
}

@Composable
private fun CodeScreen(
    server: String,
    onServer: (String) -> Unit,
    connect: suspend (server: String, code: String) -> Unit,
    onDone: () -> Unit,
    onBack: () -> Unit,
    onNumber: () -> Unit,
) {
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val serverFocus = remember { FocusRequester() }
    val codeFocus = remember { FocusRequester() }
    val buttonFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) { (if (server.isEmpty()) serverFocus else codeFocus).requestFocus() }
    BackHandler { if (!busy) onBack() }

    fun submit() {
        if (busy) return
        if (server.isBlank() || code.count { it.isDigit() }.let { it != 8 && it != 24 }) {
            message = if (server.isBlank()) "Bitte die Adresse deines Servers eingeben." else "Der Code hat 24 Ziffern, der allererste vom Server 8."
            return
        }
        busy = true
        message = null
        scope.launch {
            try {
                connect(server, code)
                onDone()
            } catch (e: DeviceSyncException) {
                message = e.userMessage()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "Die Verbindung ließ sich nicht speichern."
            } finally {
                busy = false
            }
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(480.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Mit langem Code verbinden", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(
                "Den Code zeigt ein schon verbundenes Gerät unter Einstellungen, Geräte, oder die Verwaltung am PC. " +
                    "Zugang, Profile, Verlauf und Favoriten kommen dann von selbst.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            EntryField(
                code, { code = it }, "Code, 24 Ziffern",
                Modifier.fillMaxWidth().focusRequester(codeFocus), height = 44.dp,
                keyboardType = KeyboardType.Number, imeAction = ImeAction.Go, display = GroupsOfFour,
                onDone = {
                    buttonFocus.requestFocus()
                    submit()
                },
            )
            EntryField(
                server, onServer, "Server, zum Beispiel sync.example.org",
                Modifier.fillMaxWidth().focusRequester(serverFocus).focusProperties { down = buttonFocus }, height = 44.dp,
                keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done, onDone = { codeFocus.requestFocus() },
            )
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton(if (busy) "Wird verbunden …" else "Verbinden", ::submit, Modifier.focusRequester(buttonFocus))
                ActionButton("Vier Ziffern anzeigen", {
                    if (!busy) {
                        if (server.isBlank()) message = "Bitte zuerst die Adresse deines Servers eingeben." else onNumber()
                    }
                })
                ActionButton("Zurück", { if (!busy) onBack() })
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
