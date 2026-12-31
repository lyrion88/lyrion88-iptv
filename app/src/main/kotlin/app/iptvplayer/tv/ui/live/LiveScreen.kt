package app.iptvplayer.tv.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.core.Channel
import app.iptvplayer.core.Programme
import app.iptvplayer.core.ProgrammeSource
import app.iptvplayer.tv.ui.browse.ProgressLine
import app.iptvplayer.tv.ui.category.CategoryEntry
import app.iptvplayer.tv.ui.category.CategoryLayout
import app.iptvplayer.tv.ui.category.ContentTop
import app.iptvplayer.tv.ui.category.RailWidth
import app.iptvplayer.tv.ui.category.SearchField
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val ALL = "all"
private const val RECENT = "recent"
private const val FAVORITES = "favorites"
private const val SIX_HOURS = 6 * 3_600_000L

@Composable
fun LiveScreen(
    directory: ChannelDirectory,
    recent: List<Channel>,
    favorites: Set<String>,
    programmes: ProgrammeSource,
    returnTo: String?,
    onPlay: (Channel, List<Channel>) -> Unit,
    onToggleFavorite: (Channel) -> Unit,
    onAssignEpg: (Channel) -> Unit,
) {
    val channels = directory.channels
    val favoriteChannels = remember(directory, favorites) { favorites.mapNotNull(directory.byId::get).sortedBy { it.number } }
    val entries = remember(directory, recent.size, favoriteChannels.size) {
        buildList {
            add(CategoryEntry(ALL, "Alle Sender", channels.size))
            if (favoriteChannels.isNotEmpty()) add(CategoryEntry(FAVORITES, "Favoriten", favoriteChannels.size))
            if (recent.isNotEmpty()) add(CategoryEntry(RECENT, "Zuletzt gesehen", recent.size))
            directory.categories.forEachIndexed { i, it ->
                add(CategoryEntry(it.id, it.name, directory.inCategory(it.id).size, dividerBefore = i == 0))
            }
        }
    }
    var selectedId by rememberSaveable { mutableStateOf(ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    // Der letzte Favorit wurde entfernt oder der Anbieter hat die Kategorie gestrichen.
    LaunchedEffect(entries) { if (entries.none { it.id == selectedId }) selectedId = ALL }

    var menuFor by remember { mutableStateOf<Channel?>(null) }
    val listFocus = remember { FocusRequester() }
    fun closeMenu() {
        listFocus.requestFocus()
        menuFor = null
    }

    Box(Modifier.fillMaxSize()) {
        CategoryLayout(entries, selectedId, { selectedId = it }, enterContent = returnTo != null) { shownId, contentFocus ->
            val found by produceState(channels, directory, query) {
                value = if (query.isBlank()) channels else withContext(Dispatchers.Default) { directory.search(query) }
            }
            val list = when (shownId) {
                ALL -> found
                FAVORITES -> favoriteChannels
                RECENT -> recent
                else -> directory.inCategory(shownId)
            }
            var currentId by remember(shownId) { mutableStateOf(returnTo) }
            // Aendert sich die Liste unter der Auswahl, etwa bei Favoriten, bleibt der Sender gewaehlt.
            val lastIndex = remember(shownId) { intArrayOf(0) }
            var index by remember(list) {
                val found = list.indexOfFirst { it.id == currentId }
                // Ein gerade entfernter Favorit: die Auswahl bleibt an seiner Stelle.
                val fallback = if (shownId == FAVORITES) lastIndex[0].coerceIn(0, (list.size - 1).coerceAtLeast(0)) else 0
                mutableIntStateOf(if (found >= 0) found else fallback)
            }

            Row(
                Modifier.fillMaxSize().padding(start = RailWidth + 24.dp, top = ContentTop, end = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (shownId == ALL) {
                            SearchField(
                                query,
                                { query = it },
                                "In allen Sendern suchen",
                                if (list.isEmpty()) Modifier.focusRequester(contentFocus) else Modifier,
                            )
                        } else {
                            Text(
                                entries.firstOrNull { it.id == shownId }?.title.orEmpty(),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Text(
                            if (list.isEmpty()) "Keine Treffer" else "${index + 1} / ${list.size}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ChannelList(
                        channels = list,
                        selected = { index },
                        onIndexChange = {
                            lastIndex[0] = it
                            index = it
                            currentId = list[it].id
                        },
                        onPlay = { onPlay(it, list) },
                        onLongPress = {
                            lastIndex[0] = index
                            menuFor = it
                        },
                        favorites = favorites,
                        programmes = programmes,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (list.isEmpty() && shownId == ALL) Modifier else Modifier.focusRequester(contentFocus))
                            .focusRequester(listFocus),
                    )
                }
                list.getOrNull(index)?.let { ChannelDetails(it, programmes, Modifier.width(230.dp)) }
            }
        }
        menuFor?.let { channel ->
            ChannelMenu(
                "${channel.number}  ${channel.name}",
                listOf(
                    MenuAction(if (channel.id in favorites) "Favorit entfernen" else "Als Favorit merken") {
                        closeMenu()
                        onToggleFavorite(channel)
                    },
                    MenuAction("EPG zuordnen") {
                        menuFor = null
                        onAssignEpg(channel)
                    },
                ),
                onDismiss = ::closeMenu,
            )
        }
    }
}

@Composable
private fun ChannelDetails(channel: Channel, programmes: ProgrammeSource, modifier: Modifier = Modifier) {
    val upcoming by produceState(emptyList<Programme>(), channel.id, programmes) {
        delay(150)
        val now = System.currentTimeMillis()
        value = programmes.load(channel.id, now, now + SIX_HOURS)
    }
    val scheme = MaterialTheme.colorScheme
    val time = remember { SimpleDateFormat("HH:mm", Locale.GERMANY) }
    val now = System.currentTimeMillis()
    val current = upcoming.firstOrNull { it.startMs <= now && now < it.endMs && it.channelId == channel.id }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(
                    Brush.linearGradient(listOf(scheme.primaryContainer.copy(alpha = 0.55f), scheme.surface)),
                    RoundedCornerShape(10.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (channel.logoUrl == null) {
                Text(
                    channel.name,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 2,
                    modifier = Modifier.padding(12.dp),
                )
            } else {
                LogoTile(channel, Modifier.fillMaxSize().padding(24.dp), tinted = false)
            }
        }
        if (current == null) {
            Text(
                "Keine Programmdaten",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            return@Column
        }
        Text(
            current.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        Text(
            "${time.format(current.startMs)} – ${time.format(current.endMs)}",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
        )
        ProgressLine(current.progressNow(), 3.dp)
        Text(
            current.description,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
        val next = upcoming.filter { it.startMs >= current.endMs }.take(3)
        if (next.isNotEmpty()) {
            Text(
                "Danach",
                style = MaterialTheme.typography.labelLarge,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            next.forEach {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        time.format(it.startMs),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                    Text(
                        it.title,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
