package app.iptvplayer.tv.ui.settings

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.core.AccountInfo
import app.iptvplayer.core.playback.DiagnosticEvent
import app.iptvplayer.core.playback.DiagnosticOrigin
import app.iptvplayer.core.playback.DiagnosticTotals
import app.iptvplayer.tv.SyncState
import app.iptvplayer.tv.ui.category.CategoryEntry
import app.iptvplayer.tv.ui.category.CategoryLayout
import app.iptvplayer.tv.ui.category.RailWidth
import app.iptvplayer.tv.ui.common.ActionButton
import app.iptvplayer.tv.ui.common.userMessage
import app.iptvplayer.tv.ui.player.OptionList
import app.iptvplayer.tv.ui.player.PlayerDefaults
import app.iptvplayer.tv.ui.player.audioGroups
import java.text.SimpleDateFormat
import java.util.Locale

/** So viele passen ohne Scrollen auf den Bildschirm. */
private const val SHOWN_EVENTS = 7

private const val ACCOUNT = "account"
private const val AUDIO = "audio"
private const val SUBTITLES = "subtitles"
private const val PICTURE = "picture"
private const val DEVICES = "devices"
private const val DISTURBANCES = "disturbances"
private const val APP = "app"

private val ENTRIES = listOf(
    CategoryEntry(ACCOUNT, "Zugang und Inhalte"),
    CategoryEntry(DEVICES, "Geräte"),
    CategoryEntry(AUDIO, "Ton"),
    CategoryEntry(SUBTITLES, "Untertitel"),
    CategoryEntry(PICTURE, "Bild"),
    CategoryEntry(DISTURBANCES, "Störungen"),
    CategoryEntry(APP, "App"),
)

@Composable
fun SettingsScreen(
    info: AccountInfo?,
    catalogRefreshedAtMs: Long?,
    epgRefreshedAtMs: Long?,
    sync: SyncState,
    defaults: PlayerDefaults,
    disturbances: List<DiagnosticEvent>,
    totals: DiagnosticTotals,
    onRefresh: () -> Unit,
    onLogout: () -> Unit,
    devices: @Composable (firstButton: FocusRequester, Modifier) -> Unit,
    appPage: @Composable (firstButton: FocusRequester, Modifier) -> Unit,
    /** Gleich auf der Seite „App“ beginnen, der Fokus im Inhalt. */
    toApp: Boolean = false,
) {
    var selectedId by rememberSaveable { mutableStateOf(if (toApp) APP else ACCOUNT) }
    val context = LocalContext.current
    CategoryLayout(ENTRIES, selectedId, { selectedId = it }, enterContent = toApp, belowTabs = true) { shownId, contentFocus ->
        val content = Modifier
            .fillMaxSize()
            .padding(start = RailWidth + 32.dp, end = 48.dp)
        val options = Modifier.padding(start = RailWidth + 20.dp).width(440.dp).fillMaxHeight()
        val bottom = PaddingValues(bottom = 32.dp)
        when (shownId) {
            DEVICES -> devices(contentFocus, content)
            APP -> appPage(contentFocus, content)
            AUDIO -> OptionList(listOf(audioLanguageGroup(defaults)) + audioGroups(context), contentFocus, options, bottom)
            SUBTITLES -> OptionList(listOf(subtitleGroup(defaults)), contentFocus, options, bottom)
            PICTURE -> OptionList(listOf(pictureGroup(defaults), screenRateGroup(defaults)), contentFocus, options, bottom)
            DISTURBANCES -> Disturbances(disturbances, totals, content.focusRequester(contentFocus).focusable())
            else -> Account(info, catalogRefreshedAtMs, epgRefreshedAtMs, sync, onRefresh, onLogout, contentFocus, content)
        }
    }
}

@Composable
private fun Account(
    info: AccountInfo?,
    catalogRefreshedAtMs: Long?,
    epgRefreshedAtMs: Long?,
    sync: SyncState,
    onRefresh: () -> Unit,
    onLogout: () -> Unit,
    firstButton: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val date = remember { SimpleDateFormat("d. MMMM yyyy", Locale.GERMANY) }
    val moment = remember { SimpleDateFormat("d. MMMM, HH:mm 'Uhr'", Locale.GERMANY) }
    var confirmLogout by remember { mutableStateOf(false) }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Heading("Zugang")
        Line("Status", if (info == null) "unbekannt" else if (info.active) "aktiv" else "abgelaufen oder gesperrt")
        Line("Gültig bis", info?.expiresAtMs?.let(date::format) ?: "ohne Ablaufdatum")
        Line("Gleichzeitige Streams", info?.maxConnections?.toString() ?: "unbekannt")

        Heading("Inhalte", Modifier.padding(top = 18.dp))
        Line("Sender und Titel", catalogRefreshedAtMs?.let(moment::format) ?: "noch nicht geladen")
        Line("Programm", epgRefreshedAtMs?.let(moment::format) ?: "noch nicht geladen")
        Line(
            "Zustand",
            when (sync) {
                SyncState.Idle -> "aktuell"
                SyncState.LoadingCatalog -> "Sender und Titel werden geladen …"
                SyncState.LoadingEpg -> "Programm wird geladen …"
                is SyncState.Failed -> sync.userMessage()
            },
        )

        Row(
            Modifier
                .padding(top = 22.dp)
                .onFocusChanged { if (!it.hasFocus) confirmLogout = false }
                .focusProperties { onEnter = { firstButton.requestFocus() } }
                .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ActionButton("Jetzt aktualisieren", onRefresh, Modifier.focusRequester(firstButton))
            ActionButton(
                if (confirmLogout) "Wirklich abmelden? Löscht alles auf diesem Gerät." else "Abmelden",
                { if (confirmLogout) onLogout() else confirmLogout = true },
            )
        }
    }
}

/** Damit sich "der Anbieter ruckelt" von "die App haengt" unterscheiden laesst. */
@Composable
private fun Disturbances(events: List<DiagnosticEvent>, totals: DiagnosticTotals, modifier: Modifier = Modifier) {
    val time = remember { SimpleDateFormat("HH:mm:ss", Locale.GERMANY) }
    val scheme = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Heading("Störungen bei der Wiedergabe")
        Text(
            if (events.isEmpty()) {
                "Keine seit dem Start der App."
            } else {
                "Seit dem Start der App ${totals.reconnects}-mal neu verbunden, davon ${totals.playerRebuilds}-mal mit neuem Player."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
        )
        events.takeLast(SHOWN_EVENTS).asReversed().forEach { event ->
            Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(time.format(event.timeMs), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                Column {
                    Text(
                        event.cause.origin.title + event.httpStatus?.let { " (HTTP $it)" }.orEmpty(),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (event.cause.origin == DiagnosticOrigin.Device) scheme.primary else scheme.onSurfaceVariant,
                    )
                    Text(
                        listOf(event.cause.text, event.action.text).filter { it.isNotEmpty() }.joinToString(" – "),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun Heading(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = modifier)
}

@Composable
private fun Line(label: String, value: String) {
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
