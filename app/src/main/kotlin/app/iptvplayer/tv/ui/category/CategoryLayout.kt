package app.iptvplayer.tv.ui.category

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

data class CategoryEntry(
    val id: String,
    val title: String,
    val count: Int? = null,
    val dividerBefore: Boolean = false,
)

val RailWidth = 196.dp
val ContentTop = 80.dp
private const val SELECT_DELAY_MS = 140L
private const val ENTER_TIMEOUT_MS = 5_000L

/**
 * Kategorien links, Inhalt rechts. Schon der Fokus waehlt eine Kategorie, Rechts oder OK wechselt in den Inhalt.
 * [content] bekommt die angezeigte Kategorie und den Fokus-Einstieg, den es an seine Liste haengen muss.
 */
@Composable
fun CategoryLayout(
    categories: List<CategoryEntry>,
    selectedId: String,
    onSelect: (String) -> Unit,
    enterContent: Boolean,
    belowTabs: Boolean = false,
    content: @Composable (shownId: String, contentFocus: FocusRequester) -> Unit,
) {
    var shownId by remember { mutableStateOf(selectedId) }
    var entering by remember { mutableStateOf(enterContent) }
    val contentFocus = remember { FocusRequester() }
    val activeFocus = remember { FocusRequester() }
    val railFocus = remember { FocusRequester() }

    LaunchedEffect(selectedId) {
        // Beim schnellen Durchlaufen der Kategorien nicht jeden Inhalt aufbauen.
        if (shownId != selectedId) delay(SELECT_DELAY_MS)
        shownId = selectedId
    }
    LaunchedEffect(entering) {
        if (entering) {
            // Eine noch leere Liste nimmt keinen Fokus an. Bei tausenden Sendern fuellt sie sich erst Bilder spaeter.
            withTimeoutOrNull(ENTER_TIMEOUT_MS) {
                do withFrameNanos { } while (!contentFocus.requestFocus())
            }
            entering = false
        }
    }

    // Unter einem weit rechts stehenden Reiter läge sonst der Inhalt am nächsten.
    // Ohne den Abstand läge die Gruppe hinter den Reitern und wäre von dort nicht erreichbar.
    val entry = if (belowTabs) {
        Modifier
            .padding(top = ContentTop)
            .focusProperties { onEnter = { if (requestedFocusDirection == FocusDirection.Down) railFocus.requestFocus() } }
            .focusGroup()
    } else {
        Modifier
    }
    Box(entry.fillMaxSize()) {
        content(shownId, contentFocus)
        LazyColumn(
            state = rememberLazyListState((categories.indexOfFirst { it.id == selectedId } - 4).coerceAtLeast(0)),
            modifier = Modifier
                .padding(top = if (belowTabs) 0.dp else ContentTop)
                .width(RailWidth)
                .fillMaxHeight()
                .focusRequester(railFocus)
                .focusRestorer(activeFocus),
            contentPadding = PaddingValues(start = 36.dp, bottom = 32.dp),
        ) {
            items(categories, key = { it.id }) { entry ->
                val active = entry.id == selectedId
                RailItem(
                    entry = entry,
                    active = active,
                    onFocus = {
                        // Wer inzwischen weiterblaettert, will nicht mehr hinein.
                        if (!active) entering = false
                        onSelect(entry.id)
                    },
                    onEnter = {
                        shownId = entry.id
                        entering = true
                    },
                    modifier = if (active) Modifier.focusRequester(activeFocus) else Modifier,
                )
            }
        }
    }
}

@Composable
internal fun RailItem(
    entry: CategoryEntry,
    active: Boolean,
    onFocus: () -> Unit,
    onEnter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    Column {
        if (entry.dividerBefore) {
            Box(
                Modifier
                    .padding(start = 12.dp, top = 8.dp, bottom = 8.dp)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(scheme.surfaceVariant),
            )
        }
        Row(
            modifier
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) onFocus()
                }
                .onKeyEvent {
                    val enter = it.key == Key.DirectionRight || it.key == Key.DirectionCenter || it.key == Key.Enter
                    if (enter && it.type == KeyEventType.KeyDown) onEnter()
                    enter
                }
                .focusable()
                .background(if (focused) scheme.onBackground else Color.Transparent, RoundedCornerShape(8.dp))
                .height(34.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Box(
                Modifier
                    .size(3.dp, 20.dp)
                    .background(if (active && !focused) scheme.primary else Color.Transparent, RoundedCornerShape(2.dp)),
            )
            Text(
                entry.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                color = when {
                    focused -> scheme.background
                    active -> scheme.onBackground
                    else -> scheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            entry.count?.let {
                Text(
                    it.toString(),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (focused) scheme.background else scheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.padding(end = 10.dp),
                )
            }
        }
    }
}
