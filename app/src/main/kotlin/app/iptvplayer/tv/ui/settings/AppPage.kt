package app.iptvplayer.tv.ui.settings

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.tv.ui.common.ActionButton
import app.iptvplayer.tv.ui.common.userMessage
import app.iptvplayer.tv.update.AppUpdater
import app.iptvplayer.tv.update.UpdatePhase
import app.iptvplayer.tv.update.UpdateState

/** Einstellungsseite für die installierte App und neue Versionen. */
@Composable
fun AppPage(
    updates: AppUpdater,
    state: UpdateState,
    installedName: String,
    firstButton: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    // Wer die Seite verlassen hat, soll nicht mitten in etwas anderem gefragt werden.
    LifecycleResumeEffect(updates) {
        updates.pageShown = true
        onPauseOrDispose { updates.pageShown = false }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("App", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Version("Installiert", installedName)
        state.release?.let { Version("Neu verfügbar", it.versionName) }
        // Die GPL verlangt den Hinweis bei jeder Weitergabe der App.
        Version("Lizenz", "GPL-3.0-or-later, ohne Gewährleistung")
        Version("Quellcode", "github.com/lyrion88/lyrion88-iptv")
        if (!state.connected) {
            Text(
                "Neue Versionen stehen bei GitHub unter „Releases“. Ist dieses Gerät mit einem eigenen Server verbunden, " +
                    "erscheinen sie hier.",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.widthIn(max = 560.dp),
            )
            return@Column
        }
        val newer = state.release != null
        var secondFocused by remember { mutableStateOf(false) }
        // Gibt es nichts Neues mehr, wandert der Fokus erst zum ersten Knopf, dann verschwindet der zweite.
        LaunchedEffect(newer) { if (!newer && secondFocused) firstButton.requestFocus() }
        Row(
            Modifier
                .padding(top = 12.dp)
                .focusProperties { onEnter = { firstButton.requestFocus() } }
                .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Bleibt beim Wechsel des Zustands derselbe Knopf, sonst ginge der Fokus verloren. Während des Ladens
            // bleibt er bedienbar, der zweite Druck läuft ins Leere.
            ActionButton(
                if (newer) "Jetzt installieren" else "Nach Update suchen",
                { if (newer) updates.install() else updates.check() },
                Modifier.focusRequester(firstButton),
            )
            // Nie unter dem Fokus entfernen, sonst ginge der verloren.
            if (newer || secondFocused) {
                ActionButton(
                    "Nach Update suchen",
                    { updates.check() },
                    Modifier.onFocusChanged { secondFocused = it.isFocused },
                )
            }
        }
        Column(Modifier.padding(top = 10.dp).heightIn(min = 90.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (state.phase) {
                UpdatePhase.Checking -> "Suche läuft …"
                UpdatePhase.Loading -> "Wird geladen: ${(state.progress * 100).toInt()} %"
                UpdatePhase.Ready -> "Heruntergeladen. Wähle „Jetzt installieren“."
                UpdatePhase.Installing -> "Wird installiert …"
                UpdatePhase.Confirming -> "Bitte bestätige die Installation im Fenster des Systems."
                UpdatePhase.Idle -> null
            }?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            state.notice?.let {
                Text(
                    it.userMessage(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.primary,
                    modifier = Modifier.widthIn(max = 560.dp),
                )
            }
        }
    }
}

@Composable
private fun Version(label: String, value: String) {
    Row {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(200.dp),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
