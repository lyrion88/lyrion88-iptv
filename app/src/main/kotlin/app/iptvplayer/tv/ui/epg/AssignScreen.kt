package app.iptvplayer.tv.ui.epg

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.core.Channel
import app.iptvplayer.core.EpgAssignment
import app.iptvplayer.core.EpgAssignmentRepository
import app.iptvplayer.core.EpgChannel
import app.iptvplayer.core.EpgChoice
import app.iptvplayer.core.Programme
import app.iptvplayer.core.xmltv.EpgSuggestions
import app.iptvplayer.tv.SyncState
import app.iptvplayer.tv.ui.category.SearchField
import app.iptvplayer.tv.ui.common.ActionButton
import app.iptvplayer.tv.ui.common.userMessage
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val AUTOMATIC = "auto"
private const val OFF = "off"
private const val FIXED_ROWS = 2
private const val PAGE = 8
private const val ROWS_ABOVE = 4
private const val PREVIEW_MS = 12 * 3_600_000L

private class Loaded(val assignment: EpgAssignment, val suggestions: EpgSuggestions, channels: List<EpgChannel>) {
    val names = channels.associate { it.id to (it.names.firstOrNull() ?: it.id) }
    val empty = channels.isEmpty()
}

/** Stand des vom Nutzer angestossenen Ladens. */
private sealed interface Reload {
    data object None : Reload
    data object Running : Reload
    data class Done(val message: String) : Reload
}

/**
 * "EPG zuordnen" fuer einen Sender. Die ersten beiden Zeilen sind "Automatisch" und "Kein Programm", darunter alle
 * EPG-Kanaele, die aehnlichsten zuerst.
 */
@Composable
fun AssignScreen(
    channel: Channel,
    assignments: EpgAssignmentRepository,
    epgVersion: Flow<Int>,
    sync: StateFlow<SyncState>,
    reload: () -> Job,
    onBack: () -> Unit,
) {
    val version by epgVersion.collectAsState(0)
    val loaded by produceState<Loaded?>(null, channel.id, version) {
        value = withContext(Dispatchers.Default) {
            val channels = assignments.epgChannels()
            Loaded(assignments.assignment(channel.id), EpgSuggestions(channel.name, channels), channels)
        }
    }
    var query by remember { mutableStateOf("") }
    val found by produceState(emptyList<EpgChannel>(), loaded?.suggestions, query) {
        val suggestions = loaded?.suggestions ?: return@produceState
        value = withContext(Dispatchers.Default) { suggestions.search(query) }
    }
    var currentKey by remember { mutableStateOf<String?>(null) }
    var index by remember(found) {
        val kept = when (val key = currentKey) {
            null -> -1
            AUTOMATIC -> 0
            OFF -> 1
            else -> found.indexOfFirst { it.id == key }.let { if (it < 0) -1 else it + FIXED_ROWS }
        }
        mutableIntStateOf(if (kept >= 0) kept else if (found.isEmpty()) 0 else FIXED_ROWS)
    }
    var reloading by remember { mutableStateOf<Reload>(Reload.None) }
    var job by remember { mutableStateOf<Job?>(null) }
    // Nach einer Wahl ohne gespeicherte Sendungen geht der Fokus auf die Frage.
    var askNow by remember { mutableStateOf(false) }
    var buttonsFocused by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val listFocus = remember { FocusRequester() }
    val loadFocus = remember { FocusRequester() }

    BackHandler(onBack = onBack)
    LaunchedEffect(loaded != null) {
        if (loaded != null) {
            withFrameNanos { }
            listFocus.requestFocus()
        }
    }
    LaunchedEffect(job) {
        val running = job ?: return@LaunchedEffect
        running.join()
        val failed = sync.value as? SyncState.Failed
        val message = when {
            failed != null -> failed.reason.userMessage()
            assignments.assignment(channel.id).hasProgrammes -> "Programm geladen."
            else -> "Geladen. Für diesen Kanal liefert der Anbieter derzeit keine Sendungen."
        }
        // Die Knoepfe verschwinden gleich, sonst landete der Fokus im Suchfeld.
        if (buttonsFocused) listFocus.requestFocus()
        reloading = Reload.Done(message)
    }

    fun choose(choice: EpgChoice) {
        scope.launch {
            val result = assignments.assign(channel.id, choice)
            reloading = Reload.None
            if (result.epgChannelId != null && !result.hasProgrammes) askNow = true else onBack()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .onKeyEvent {
                if (it.key != Key.Back) return@onKeyEvent false
                if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) onBack()
                true
            }
            .padding(start = 48.dp, end = 48.dp, top = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column {
            Text("EPG zuordnen", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "${channel.number}  ${channel.name}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        val data = loaded
        if (data == null) {
            Text("Wird geladen …", style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    SearchField(
                        query,
                        {
                            currentKey = null
                            query = it
                        },
                        "EPG-Kanal suchen",
                    )
                    Text(
                        when {
                            data.empty -> "Noch kein Programm geladen"
                            found.isEmpty() -> "Keine Treffer"
                            found.size == 1 -> "1 EPG-Kanal"
                            else -> "${found.size} EPG-Kanäle"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                ChoiceList(
                    channels = found,
                    selected = { index },
                    onIndexChange = {
                        index = it
                        currentKey = when (it) {
                            0 -> AUTOMATIC
                            1 -> OFF
                            else -> found[it - FIXED_ROWS].id
                        }
                    },
                    onChoose = {
                        choose(
                            when (it) {
                                0 -> EpgChoice.Automatic
                                1 -> EpgChoice.Off
                                else -> EpgChoice.Manual(found[it - FIXED_ROWS].id)
                            },
                        )
                    },
                    assignment = data.assignment,
                    modifier = Modifier.fillMaxSize().focusRequester(listFocus),
                )
            }
            Column(Modifier.width(330.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Section("Zurzeit")
                Text(describe(data), style = MaterialTheme.typography.bodyMedium)
                val assignment = data.assignment
                val pending = assignment.epgChannelId != null && !assignment.hasProgrammes
                val status = reloading
                if (status is Reload.Done) {
                    Hint(status.message)
                } else if (status == Reload.Running) {
                    Hint("Programm wird geladen … Du kannst den Bildschirm verlassen, das Laden läuft weiter.")
                } else if (pending) {
                    Hint(
                        "Für diesen Kanal sind keine Sendungen gespeichert. Die nächste Programm-Aktualisierung " +
                            "holt sie mit, oder du lädst jetzt das ganze Programm neu. Das kann einige Minuten dauern.",
                    )
                }
                // Waehrend des Ladens bleiben sie stehen, auch wenn die Sendungen schon sichtbar sind.
                if (status == Reload.Running || (pending && status !is Reload.Done)) {
                    Row(
                        Modifier.onFocusChanged { buttonsFocused = it.hasFocus },
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        ActionButton(
                            "Jetzt laden",
                            {
                                if (reloading == Reload.None) {
                                    reloading = Reload.Running
                                    job = reload()
                                }
                            },
                            Modifier.focusRequester(loadFocus),
                        )
                        ActionButton(if (status == Reload.Running) "Zurück" else "Später", onBack)
                    }
                    LaunchedEffect(askNow) {
                        if (askNow) {
                            withFrameNanos { }
                            loadFocus.requestFocus()
                            askNow = false
                        }
                    }
                }
                Section("Vorschau", Modifier.padding(top = 14.dp))
                when (index) {
                    0 -> Hint("Die App ordnet den Sender selbst zu, nach Kennung und Name.")
                    1 -> Hint("Für diesen Sender wird kein Programm gezeigt, auch kein Ersatzprogramm.")
                    else -> found.getOrNull(index - FIXED_ROWS)?.let { Preview(it, assignments, version) }
                }
            }
        }
    }
}

private fun describe(data: Loaded): String {
    val assignment = data.assignment
    val name = assignment.epgChannelId?.let { data.names[it] ?: it }
    return when (val choice = assignment.choice) {
        EpgChoice.Off -> "Kein Programm, von dir gewählt"
        EpgChoice.Automatic -> if (name == null) "Automatisch: kein passender Kanal" else "Automatisch: $name"
        is EpgChoice.Manual -> if (assignment.choiceMissing) {
            "Deine Wahl „${choice.epgChannelId}“ fehlt gerade im Programm. Solange gilt die Automatik: " +
                (name ?: "kein passender Kanal")
        } else {
            "Von dir gewählt: $name"
        }
    }
}

@Composable
private fun Section(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = modifier)
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Preview(channel: EpgChannel, assignments: EpgAssignmentRepository, version: Int) {
    val upcoming by produceState<Pair<String, List<Programme>>?>(null, channel.id, version) {
        // Beim Durchlaufen der Liste nichts lesen.
        delay(150)
        val now = System.currentTimeMillis()
        value = channel.id to assignments.preview(channel.id, now, now + PREVIEW_MS).take(4)
    }
    val time = remember { SimpleDateFormat("HH:mm", Locale.GERMANY) }
    Text(
        channel.names.firstOrNull() ?: channel.id,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    Hint(channel.id)
    val list = upcoming?.takeIf { it.first == channel.id }?.second ?: return
    if (list.isEmpty()) {
        Hint("Keine Sendungen gespeichert. Was dort läuft, zeigt sich erst nach dem Laden.")
    }
    list.forEach {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                time.format(it.startMs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(it.title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Gleiche Bauart wie die Senderliste: ein Fokusziel, [selected] wird bei jedem Tastendruck frisch gelesen. */
@Composable
private fun ChoiceList(
    channels: List<EpgChannel>,
    selected: () -> Int,
    onIndexChange: (Int) -> Unit,
    onChoose: (Int) -> Unit,
    assignment: EpgAssignment,
    modifier: Modifier = Modifier,
) {
    var selectPressed by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val index = selected()
    val count = channels.size + FIXED_ROWS
    val state = rememberLazyListState((index - ROWS_ABOVE).coerceAtLeast(0))

    LaunchedEffect(index, channels) {
        val target = (index - ROWS_ABOVE).coerceAtLeast(0)
        if (abs(target - state.firstVisibleItemIndex) > 1) state.scrollToItem(target) else state.animateScrollToItem(target)
    }

    fun title(row: Int) = when (row) {
        0 -> "Automatisch"
        1 -> "Kein Programm"
        else -> channels.getOrNull(row - FIXED_ROWS)?.let { it.names.firstOrNull() ?: it.id }.orEmpty()
    }

    fun chosen(row: Int) = when (val choice = assignment.choice) {
        EpgChoice.Automatic -> row == 0
        EpgChoice.Off -> row == 1
        is EpgChoice.Manual -> channels.getOrNull(row - FIXED_ROWS)?.id.equals(choice.epgChannelId, ignoreCase = true)
    }

    LazyColumn(
        state = state,
        userScrollEnabled = false,
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .onFocusChanged {
                focused = it.isFocused
                if (!it.isFocused) selectPressed = false
            }
            .semantics { contentDescription = title(index) }
            .onKeyEvent { event ->
                val current = selected()
                val repeat = event.nativeKeyEvent.repeatCount
                if (event.key == Key.DirectionCenter || event.key == Key.Enter) {
                    if (event.type == KeyEventType.KeyDown) {
                        if (repeat == 0) selectPressed = true
                    } else if (selectPressed) {
                        selectPressed = false
                        onChoose(current)
                    }
                    return@onKeyEvent true
                }
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val step = when {
                    repeat > 40 -> PAGE
                    repeat > 14 -> 3
                    else -> 1
                }
                val move = when (event.key) {
                    Key.DirectionDown -> step
                    Key.DirectionUp -> {
                        if (current == 0) return@onKeyEvent repeat > 0
                        -step
                    }
                    Key.MediaFastForward, Key.ChannelDown, Key.PageDown -> PAGE
                    Key.MediaRewind, Key.ChannelUp, Key.PageUp -> -PAGE
                    else -> return@onKeyEvent false
                }
                onIndexChange((current + move).coerceIn(0, count - 1))
                true
            }
            .focusable(),
    ) {
        items(
            count,
            key = { row -> if (row < FIXED_ROWS) "fest$row" else "c:${channels[row - FIXED_ROWS].id}" },
        ) { row ->
            val scheme = MaterialTheme.colorScheme
            val highlighted = focused && row == index
            val background = when {
                highlighted -> scheme.onBackground
                row == index -> scheme.surfaceVariant
                else -> scheme.surface
            }
            val strong = if (highlighted) scheme.background else scheme.onSurface
            val weak = if (highlighted) scheme.background.copy(alpha = 0.7f) else scheme.onSurfaceVariant
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .background(background, RoundedCornerShape(8.dp))
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    title(row),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = strong,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (chosen(row)) Text("✓ gewählt", style = MaterialTheme.typography.bodySmall, color = strong)
                if (channels.getOrNull(row - FIXED_ROWS)?.hasProgrammes == true) {
                    Text("Programm da", style = MaterialTheme.typography.bodySmall, color = weak)
                }
            }
        }
    }
}
