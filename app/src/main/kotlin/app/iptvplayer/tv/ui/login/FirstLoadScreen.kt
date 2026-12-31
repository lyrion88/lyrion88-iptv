package app.iptvplayer.tv.ui.login

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.tv.SyncState
import app.iptvplayer.tv.ui.common.ActionButton
import app.iptvplayer.tv.ui.common.Logo
import app.iptvplayer.tv.ui.common.userMessage

/** Nach der ersten Anmeldung, bis Sender und Titel da sind. */
@Composable
fun FirstLoadScreen(state: SyncState, onRetry: () -> Unit, onLogout: () -> Unit) {
    val failure = state as? SyncState.Failed
    val focus = remember { FocusRequester() }
    LaunchedEffect(failure == null) { focus.requestFocus() }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(460.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Logo(Modifier.padding(bottom = 10.dp))
            Text(
                if (failure == null) "Inhalte werden geladen …" else "Laden fehlgeschlagen",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                if (failure != null) failure.userMessage() else "Sender, Filme und Serien deines Anbieters. Das dauert nur beim ersten Mal so lange.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (failure != null) ActionButton("Erneut versuchen", onRetry, Modifier.focusRequester(focus))
                ActionButton("Abmelden", onLogout, if (failure == null) Modifier.focusRequester(focus) else Modifier)
            }
        }
    }
}
