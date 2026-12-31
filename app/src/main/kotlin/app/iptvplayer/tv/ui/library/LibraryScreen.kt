package app.iptvplayer.tv.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.focusable
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.core.Category
import app.iptvplayer.core.TitleFilter
import app.iptvplayer.core.WatchItem
import app.iptvplayer.tv.ui.browse.BrowseCard
import app.iptvplayer.tv.ui.browse.BrowseItem
import app.iptvplayer.tv.ui.browse.BrowseScreen
import app.iptvplayer.tv.ui.browse.CardShape
import app.iptvplayer.tv.ui.category.CategoryEntry
import app.iptvplayer.tv.ui.category.CategoryLayout
import app.iptvplayer.tv.ui.category.ContentTop
import app.iptvplayer.tv.ui.category.RailWidth
import app.iptvplayer.tv.ui.category.SearchField
import kotlinx.coroutines.delay

private const val OVERVIEW = "overview"
private const val ALL = "all"
private const val RECENT = "recent"
private const val FAVORITES = "favorites"
private const val COLUMNS = 6
private const val TYPING_DELAY_MS = 200L

/** Filme oder Serien: Uebersicht mit Titelbild, alle Titel mit Suche, danach die Kategorien des Anbieters. */
@Composable
fun LibraryScreen(
    allTitle: String,
    searchHint: String,
    store: TitleStore,
    /** Die letzten 10, auch zu Ende gesehene. „Weiterschauen“ zeigt nur angefangene. */
    recent: List<String>,
    favorites: List<String>,
    categories: List<Pair<Category, Int>>,
    continueWatching: List<WatchItem>,
    /** Zurueck aus einer Detailseite: Fokus wieder auf den zuletzt geoeffneten Titel. */
    returning: Boolean,
    onClick: (BrowseItem) -> Unit,
) {
    val entries = remember(categories, recent.size, favorites.size) {
        buildList {
            add(CategoryEntry(OVERVIEW, "Übersicht"))
            add(CategoryEntry(ALL, allTitle))
            if (recent.isNotEmpty()) add(CategoryEntry(RECENT, "Zuletzt gesehen", recent.size))
            if (favorites.isNotEmpty()) add(CategoryEntry(FAVORITES, "Gemerkt", favorites.size))
            categories.forEachIndexed { i, (category, count) ->
                add(CategoryEntry(category.id, category.name, count, dividerBefore = i == 0))
            }
        }
    }
    var selectedId by rememberSaveable { mutableStateOf(OVERVIEW) }
    var query by rememberSaveable { mutableStateOf("") }
    var openedKey by rememberSaveable { mutableStateOf<String?>(null) }
    /** Der vorderste Titel unter „Weiterschauen“, als zuletzt einer geoeffnet wurde. */
    var openedNewest by rememberSaveable { mutableStateOf<String?>(null) }
    var restoreKey by remember { mutableStateOf(openedKey.takeIf { returning }) }
    val restoreFocus = remember { FocusRequester() }
    LaunchedEffect(entries) { if (entries.none { it.id == selectedId }) selectedId = OVERVIEW }

    fun open(key: String, item: BrowseItem) {
        openedKey = key
        onClick(item)
    }

    /** Sobald die Liste wieder steht. Ist der Titel verschwunden, geht der Fokus an ihren Anfang. */
    @Composable
    fun RestoreFocus(contentFocus: FocusRequester, target: String? = restoreKey, contains: (String) -> Boolean) {
        LaunchedEffect(Unit) {
            val key = target ?: return@LaunchedEffect
            withFrameNanos { }
            (if (contains(key)) restoreFocus else contentFocus).requestFocus()
            restoreKey = null
        }
    }

    CategoryLayout(entries, selectedId, { selectedId = it }, enterContent = false) { shownId, contentFocus ->
        if (shownId == OVERVIEW) {
            val rows by produceState(store.cachedOverview(continueWatching), store, categories, continueWatching) {
                value = store.overview(categories.map { it.first }, continueWatching)
            }
            val shown = rows
            if (shown.isNullOrEmpty()) {
                Placeholder(if (shown == null) "Wird geladen …" else "Keine Titel vorhanden.", contentFocus)
            } else {
                val newest = shown.firstOrNull { it.id == CONTINUE }?.items?.first()?.id
                // Eben angefangen: der Fokus geht zu „Weiterschauen“. Weiter unten laege die neue Reihe
                // ausserhalb des Bildes, und der Titel wirkte nicht gemerkt.
                val target = restoreKey?.let { key ->
                    val started = newest != null && newest != openedNewest && key.endsWith("/$newest")
                    if (started) "$CONTINUE/$newest" else key
                }
                BrowseScreen(
                    shown,
                    onClick = { row, item ->
                        openedNewest = newest
                        open("${row.id}/${item.id}", item)
                    },
                    contentFocus = contentFocus,
                    startInset = RailWidth,
                    restoreKey = target,
                    restoreFocus = restoreFocus,
                )
                RestoreFocus(contentFocus, target) { key -> shown.any { row -> row.items.any { "${row.id}/${it.id}" == key } } }
            }
            return@CategoryLayout
        }

        val filter = when {
            shownId == RECENT -> TitleFilter.ByIds(recent)
            shownId == FAVORITES -> TitleFilter.ByIds(favorites)
            shownId != ALL -> TitleFilter.InCategory(shownId)
            query.isBlank() -> TitleFilter.All
            else -> TitleFilter.Search(query)
        }
        // Das vorige Ergebnis bleibt beim Tippen stehen, beim Wechsel der Kategorie nicht.
        val result by key(shownId) {
            produceState(store.cached(filter)?.let { filter to it }, store, filter) {
                if (value?.first == filter) return@produceState
                if (filter is TitleFilter.Search) delay(TYPING_DELAY_MS)
                value = filter to store.load(filter)
            }
        }
        val list = result?.second
        // Ohne Treffer fuehrt der Weg in den Inhalt zum Suchfeld statt auf eine leere Flaeche.
        val nothingFound = shownId == ALL && list?.isEmpty() == true
        Column(
            Modifier.fillMaxSize().padding(start = RailWidth, top = ContentTop),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                Modifier.padding(start = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (shownId == ALL) {
                    SearchField(
                        query,
                        { query = it },
                        searchHint,
                        if (nothingFound) Modifier.focusRequester(contentFocus) else Modifier,
                    )
                } else {
                    Text(
                        entries.firstOrNull { it.id == shownId }?.title.orEmpty(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    if (list == null) "Wird geladen …" else if (list.isEmpty()) "Keine Treffer" else "${list.size} Titel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (list.isNullOrEmpty()) {
                if (!nothingFound) Placeholder("", contentFocus)
                return@Column
            }
            key(shownId, result?.first.toString()) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(COLUMNS),
                    state = rememberLazyGridState(),
                    modifier = Modifier.fillMaxSize().focusRequester(contentFocus).focusRestorer(),
                    contentPadding = PaddingValues(start = 24.dp, end = 40.dp, top = 12.dp, bottom = 40.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(list, key = { it.id }, contentType = { "poster" }) { item ->
                        BrowseCard(
                            item,
                            CardShape.Poster,
                            onFocus = {},
                            onClick = { open(item.id, item) },
                            modifier = if (item.id == restoreKey) Modifier.focusRequester(restoreFocus) else Modifier,
                            fillWidth = true,
                            caption = true,
                        )
                    }
                }
                RestoreFocus(contentFocus) { key -> list.any { it.id == key } }
            }
        }
    }
}

/** Haelt den Fokus-Einstieg gueltig, solange es keine Karten gibt. */
@Composable
private fun Placeholder(text: String, contentFocus: FocusRequester) {
    Box(
        Modifier.fillMaxSize().padding(start = RailWidth).focusRequester(contentFocus).focusable(),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
