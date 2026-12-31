package app.iptvplayer.tv.ui.devices

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.core.DeviceSync
import app.iptvplayer.core.DeviceSyncException
import app.iptvplayer.core.DeviceSyncState
import app.iptvplayer.core.PairCode
import app.iptvplayer.tv.ui.common.ActionButton
import app.iptvplayer.tv.ui.common.userMessage
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Einstellungsseite fuer den Abgleich. */
@Composable
fun DevicesPage(
    devices: DeviceSync,
    state: DeviceSyncState,
    onConnect: () -> Unit,
    onProfiles: () -> Unit,
    firstButton: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val time = remember { SimpleDateFormat("HH:mm", Locale.GERMANY) }
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    var code by remember { mutableStateOf<PairCode?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(code) {
        val shown = code ?: return@LaunchedEffect
        delay((shown.expiresAtMs - System.currentTimeMillis()).coerceAtLeast(0))
        code = null
    }

    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try {
                block()
            } catch (e: DeviceSyncException) {
                message = e.userMessage()
            } finally {
                busy = false
            }
        }
    }

    // Hat der Server das Gerät entfernt, hilft nur ein neuer Code.
    val usable = state is DeviceSyncState.On && state.problem !is DeviceSyncException.Revoked

    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Geräte verbinden", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        val status = when (state) {
            DeviceSyncState.Off -> "Dieses Gerät ist mit keinem anderen verbunden."
            is DeviceSyncState.On -> {
                val at = state.syncedAtMs?.let { "Zuletzt abgeglichen um ${time.format(it)} Uhr." }
                listOfNotNull(state.problem?.userMessage() ?: "Verbunden.", at).joinToString(" ")
            }
        }
        Text(status, style = MaterialTheme.typography.bodyMedium)
        Text(
            "Verbundene Geräte teilen Zugang, Profile, Verlauf, Favoriten und Programmzuordnung. Was du hier anhältst, " +
                "läuft im nächsten Zimmer an derselben Stelle weiter. Der Server bekommt alles nur verschlüsselt.",
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.widthIn(max = 560.dp),
        )
        Row(
            Modifier
                .padding(top = 12.dp)
                .onFocusChanged { if (!it.hasFocus) confirm = false }
                .focusProperties { onEnter = { firstButton.requestFocus() } }
                .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Bleibt beim Wechsel des Zustands derselbe Knopf, sonst ginge der Fokus verloren.
            val on = state is DeviceSyncState.On
            ActionButton(
                if (usable) "Weiteres Gerät verbinden" else "Mit Server verbinden",
                { if (usable) run { code = devices.pairCode() } else onConnect() },
                Modifier.focusRequester(firstButton),
            )
            ActionButton("Profile", onProfiles)
            if (on) {
                ActionButton(
                    if (confirm) "Wirklich trennen?" else "Trennen",
                    {
                        if (!confirm) {
                            confirm = true
                        } else {
                            firstButton.requestFocus()
                            code = null
                            run { devices.disconnect() }
                        }
                    },
                )
            }
        }
        Column(Modifier.padding(top = 10.dp).heightIn(min = 90.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            code?.takeIf { usable }?.let { shown ->
                Text(
                    shown.code.chunked(4).joinToString("  "),
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = scheme.primary,
                )
                Text(
                    "Gilt einmal und bis ${time.format(shown.expiresAtMs)} Uhr. Auf dem anderen Gerät „Mit Server verbinden“ " +
                        "und dann „Langen Code eingeben“ wählen.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.widthIn(max = 560.dp),
                )
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.primary) }
        }
    }
}
