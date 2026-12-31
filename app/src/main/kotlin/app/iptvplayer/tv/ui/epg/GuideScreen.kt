package app.iptvplayer.tv.ui.epg

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.core.Channel
import app.iptvplayer.core.ProgrammeSource
import app.iptvplayer.tv.ui.category.CategoryEntry
import app.iptvplayer.tv.ui.category.RailItem
import app.iptvplayer.tv.ui.live.ChannelDirectory

private const val ALL = "all"
private const val FAVORITES = "favorites"
private val Arrows = setOf(FocusDirection.Up, FocusDirection.Down, FocusDirection.Left, FocusDirection.Right)

/** Raster einer Kategorie. Die Menue-Taste oeffnet die Auswahl, damit das Raster die volle Breite behaelt. */
@Composable
fun GuideScreen(
    directory: ChannelDirectory,
    favorites: Set<String>,
    programmes: ProgrammeSource,
    initialChannelId: String?,
    onPlay: (Channel, List<Channel>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var categoryId by rememberSaveable { mutableStateOf(ALL) }
    var picking by remember { mutableStateOf(false) }
    val gridFocus = remember { FocusRequester() }
    val entries = remember(directory, favorites) {
        buildList {
            add(CategoryEntry(ALL, "Alle Sender", directory.channels.size))
            if (favorites.isNotEmpty()) add(CategoryEntry(FAVORITES, "Favoriten"))
            directory.categories.forEachIndexed { i, it ->
                val count = directory.inCategory(it.id).size
                if (count > 0) add(CategoryEntry(it.id, it.name, count, dividerBefore = i == 0))
            }
        }
    }
    val channels = remember(directory, favorites, categoryId) {
        when (categoryId) {
            ALL -> directory.channels
            FAVORITES -> favorites.mapNotNull(directory.byId::get).sortedBy { it.number }
            else -> directory.inCategory(categoryId)
        }.ifEmpty { directory.channels }
    }

    fun close() {
        picking = false
        gridFocus.requestFocus()
    }

    Box(modifier.fillMaxSize()) {
        EpgScreen(
            channels = channels,
            programmes = programmes,
            initialChannelId = initialChannelId,
            onChannelSelected = { onPlay(it, channels) },
            onMenu = { picking = true },
            focus = gridFocus,
        )
        Column(Modifier.align(Alignment.TopEnd).padding(end = 48.dp), horizontalAlignment = Alignment.End) {
            Text(
                "☰  ${entries.firstOrNull { it.id == categoryId }?.title ?: "Alle Sender"}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            for (hint in listOf("Menü: Kategorie", "Spulen: anderer Tag", "Play: jetzt")) {
                Text(
                    hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (picking) {
            CategoryPicker(entries, categoryId, onPick = {
                categoryId = it
                close()
            }, onDismiss = ::close)
        }
    }
}

@Composable
private fun CategoryPicker(
    entries: List<CategoryEntry>,
    selectedId: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val background = MaterialTheme.colorScheme.background
    LaunchedEffect(Unit) {
        withFrameNanos { }
        focus.requestFocus()
    }
    Box(
        Modifier
            .fillMaxSize()
            // Am oberen und unteren Ende nicht hinaus: die Auswahl bliebe sonst offen ueber dem Raster liegen.
            .focusProperties { onExit = { if (requestedFocusDirection in Arrows) cancelFocusChange() } }
            .focusGroup()
            .background(Brush.horizontalGradient(0f to background, 0.3f to background, 0.6f to Color.Transparent))
            .onPreviewKeyEvent {
                val dismiss = it.key == Key.Back || it.key == Key.Menu
                if (dismiss && it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) onDismiss()
                dismiss
            },
    ) {
        LazyColumn(
            state = rememberLazyListState((entries.indexOfFirst { it.id == selectedId } - 4).coerceAtLeast(0)),
            modifier = Modifier.width(280.dp).fillMaxHeight(),
            contentPadding = PaddingValues(start = 36.dp, bottom = 32.dp),
        ) {
            items(entries, key = { it.id }) { entry ->
                RailItem(
                    entry = entry,
                    active = entry.id == selectedId,
                    onFocus = {},
                    onEnter = { onPick(entry.id) },
                    modifier = if (entry.id == selectedId) Modifier.focusRequester(focus) else Modifier,
                )
            }
        }
    }
}
