package app.iptvplayer.tv.ui.browse

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

internal val ScreenPadding = 24.dp
private val RowsTop = 286.dp
private val RowHeaderHeight = 38.dp
private const val HERO_DELAY_MS = 220L

/**
 * Titelbild oben, waagerechte Reihen darunter. Das Titelbild folgt der ausgewaehlten Karte.
 */
@Composable
fun BrowseScreen(
    /** Mindestens eine Reihe, keine davon leer. */
    rows: List<BrowseRow>,
    onClick: (BrowseRow, BrowseItem) -> Unit,
    contentFocus: FocusRequester,
    startInset: Dp,
    modifier: Modifier = Modifier,
    /** "Reihe/Titel" der Karte, die [restoreFocus] bekommt. */
    restoreKey: String? = null,
    restoreFocus: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(rows.restored(restoreKey) ?: rows.first().items.first()) }
    var hero by remember { mutableStateOf(focused) }

    LaunchedEffect(focused.id) {
        // Beim schnellen Durchblaettern nicht jedes Titelbild laden.
        if (focused.id != hero.id) delay(HERO_DELAY_MS)
        hero = focused
    }

    val list = rememberLazyListState()
    // Die wiederhergestellte Stelle kann die gesuchte Karte verfehlen, ohne sie gaebe es nichts zu fokussieren.
    remember { list.showFirst(rows.indexOfFirst { restoreKey?.startsWith("${it.id}/") == true }) }
    val first = remember { arrayOf(rows.first().id) }
    if (first[0] != rows.first().id) {
        first[0] = rows.first().id
        // Die Liste haelt sich an die bisher oberste Reihe, eine neue davor bliebe unsichtbar.
        Snapshot.withoutReadObservation { if (list.firstVisibleItemIndex == 0) list.requestScrollToItem(0) }
    }

    Box(modifier.fillMaxSize()) {
        Hero(hero, startInset)
        PinFocusedItem(leading = RowHeaderHeight) {
            LazyColumn(
                state = list,
                modifier = Modifier
                    .padding(start = startInset, top = RowsTop)
                    .fillMaxSize()
                    .focusRequester(contentFocus)
                    .focusRestorer(),
                contentPadding = PaddingValues(bottom = 120.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                items(rows, key = { it.id }) { row ->
                    BrowseRowView(
                        row = row,
                        onFocus = { focused = it },
                        onClick = { onClick(row, it) },
                        restoreId = restoreKey?.takeIf { it.startsWith("${row.id}/") }?.removePrefix("${row.id}/"),
                        restoreFocus = restoreFocus,
                    )
                }
            }
        }
    }
}

private fun LazyListState.showFirst(index: Int) {
    if (index >= 0) requestScrollToItem(index)
}

private fun List<BrowseRow>.restored(key: String?): BrowseItem? =
    if (key == null) null else firstNotNullOfOrNull { row -> row.items.find { "${row.id}/${it.id}" == key } }

@Composable
private fun BrowseRowView(
    row: BrowseRow,
    onFocus: (BrowseItem) -> Unit,
    onClick: (BrowseItem) -> Unit,
    restoreId: String?,
    restoreFocus: FocusRequester?,
) {
    val list = rememberLazyListState()
    remember { list.showFirst(row.items.indexOfFirst { it.id == restoreId }) }
    Column {
        Text(
            row.title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.height(RowHeaderHeight).padding(start = ScreenPadding, top = 4.dp),
        )
        PinFocusedItem(leading = ScreenPadding) {
            LazyRow(
                state = list,
                modifier = Modifier.focusRestorer(),
                contentPadding = PaddingValues(horizontal = ScreenPadding),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(row.items, key = { it.id }) { item ->
                    BrowseCard(
                        item = item,
                        shape = row.shape,
                        onFocus = { onFocus(item) },
                        onClick = { onClick(item) },
                        modifier = if (restoreFocus != null && item.id == restoreId) {
                            Modifier.focusRequester(restoreFocus)
                        } else {
                            Modifier
                        },
                    )
                }
            }
        }
    }
}

/** Haelt das ausgewaehlte Element an fester Stelle, die Liste bewegt sich darunter. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PinFocusedItem(leading: Dp, content: @Composable () -> Unit) {
    val leadingPx = with(LocalDensity.current) { leading.toPx() }
    val spec = remember(leadingPx) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) =
                offset - leadingPx
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}
