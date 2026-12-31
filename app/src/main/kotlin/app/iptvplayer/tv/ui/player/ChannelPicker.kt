package app.iptvplayer.tv.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.core.Channel
import app.iptvplayer.core.ProgrammeSource
import app.iptvplayer.tv.ui.category.CategoryEntry
import app.iptvplayer.tv.ui.category.CategoryLayout
import app.iptvplayer.tv.ui.category.ContentTop
import app.iptvplayer.tv.ui.category.RailWidth
import app.iptvplayer.tv.ui.category.SearchField
import app.iptvplayer.tv.ui.live.ChannelDirectory
import app.iptvplayer.tv.ui.live.ChannelList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SUGGESTED = "suggested"
private const val ALL = "all"
private const val FAVORITES = "favorites"

/** Was fuer den zweiten Sender zur Auswahl steht und ob der Zugang ihn erlaubt. */
class SecondStream(
    val directory: ChannelDirectory,
    val recent: List<Channel>,
    val favorites: Set<String>,
    val maxConnections: Int?,
)

/**
 * Senderwahl ueber dem laufenden Bild. [onPick] liefert auch die Liste, in der danach umgeschaltet wird.
 * [running] laeuft schon und fehlt deshalb.
 */
@Composable
internal fun ChannelPicker(
    choices: SecondStream,
    running: String,
    programmes: ProgrammeSource,
    onPick: (Channel, List<Channel>) -> Unit,
) {
    val directory = choices.directory
    val favorites = remember(choices, running) {
        choices.favorites.mapNotNull(directory.byId::get).filter { it.id != running }.sortedBy { it.number }
    }
    val suggested = remember(choices, running) {
        (choices.recent.filter { it.id != running } + favorites).distinctBy { it.id }
    }
    val entries = remember(directory, suggested.size, favorites.size) {
        buildList {
            if (suggested.isNotEmpty()) add(CategoryEntry(SUGGESTED, "Vorschläge", suggested.size))
            add(CategoryEntry(ALL, "Alle Sender", directory.channels.size))
            if (favorites.isNotEmpty()) add(CategoryEntry(FAVORITES, "Favoriten", favorites.size))
            directory.categories.forEachIndexed { i, it ->
                add(CategoryEntry(it.id, it.name, directory.inCategory(it.id).size, dividerBefore = i == 0))
            }
        }
    }
    var selectedId by remember { mutableStateOf(entries.first().id) }
    var query by remember { mutableStateOf("") }

    Box(
        Modifier.fillMaxSize().background(
            Brush.horizontalGradient(
                0f to Color.Black.copy(alpha = 0.96f),
                0.75f to Color.Black.copy(alpha = 0.9f),
                1f to Color.Black.copy(alpha = 0.55f),
            ),
        ),
    ) {
        Text(
            "Zweiten Sender wählen",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            modifier = Modifier.padding(start = 48.dp, top = 32.dp),
        )
        CategoryLayout(entries, selectedId, { selectedId = it }, enterContent = true) { shownId, contentFocus ->
            val list by produceState(emptyList<Channel>(), shownId, query, running) {
                value = withContext(Dispatchers.Default) {
                    when (shownId) {
                        SUGGESTED -> suggested
                        FAVORITES -> favorites
                        ALL -> directory.search(query).filter { it.id != running }
                        else -> directory.inCategory(shownId).filter { it.id != running }
                    }
                }
            }
            var index by remember(list) { mutableIntStateOf(0) }
            Column(
                Modifier.padding(start = RailWidth + 24.dp, top = ContentTop).width(560.dp).fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (shownId == ALL) {
                        SearchField(query, { query = it }, "In allen Sendern suchen")
                    } else {
                        Text(
                            entries.firstOrNull { it.id == shownId }?.title.orEmpty(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                    }
                    Text(
                        if (list.isEmpty()) "Keine Treffer" else "${index + 1} / ${list.size}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // Die Vorschlaege sind keine Reihenfolge zum Durchschalten.
                fun pick(channel: Channel) = onPick(channel, if (shownId == SUGGESTED) directory.channels else list)
                ChannelList(
                    channels = list,
                    selected = { index },
                    onIndexChange = { index = it },
                    onPlay = ::pick,
                    onLongPress = ::pick,
                    favorites = choices.favorites,
                    programmes = programmes,
                    modifier = Modifier.fillMaxSize().focusRequester(contentFocus),
                )
            }
        }
    }
}
