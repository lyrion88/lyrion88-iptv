package app.iptvplayer.tv.ui.library

import app.iptvplayer.core.CatalogRepository
import app.iptvplayer.core.Category
import app.iptvplayer.core.ContentKind
import app.iptvplayer.core.Movie
import app.iptvplayer.core.Series
import app.iptvplayer.core.TitleFilter
import app.iptvplayer.core.WatchItem
import app.iptvplayer.core.WatchKind
import app.iptvplayer.data.user.WatchProgress
import app.iptvplayer.tv.ui.browse.BrowseItem
import app.iptvplayer.tv.ui.browse.BrowseRow
import app.iptvplayer.tv.ui.browse.CardShape
import app.iptvplayer.tv.ui.details.episodeLine
import app.iptvplayer.tv.ui.details.nextEpisode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

private const val ROW_SIZE = 20
private const val CATEGORY_ROWS = 8

/** Kennung der Reihe „Weiterschauen“. */
internal const val CONTINUE = "continue"

/**
 * Filme oder Serien fuer die Oberflaeche. Merkt sich das letzte Ergebnis, damit die Rueckkehr aus einer
 * Detailseite sofort dieselbe Liste zeigt. Nur vom Haupt-Thread benutzen.
 */
class TitleStore(private val catalog: CatalogRepository, val kind: ContentKind) {
    private var last: Pair<TitleFilter, List<BrowseItem>>? = null
    private var categoryRows: List<BrowseRow>? = null
    private var overview: Pair<List<WatchItem>, List<BrowseRow>>? = null

    fun cached(filter: TitleFilter): List<BrowseItem>? = last?.takeIf { it.first == filter }?.second

    fun cachedOverview(continueWatching: List<WatchItem>): List<BrowseRow>? =
        overview?.takeIf { it.first == continueWatching }?.second

    suspend fun load(filter: TitleFilter): List<BrowseItem> =
        cached(filter) ?: query(filter).also { last = filter to it }

    /** Weiterschauen, Neues und die ersten Kategorien des Anbieters. Leere Reihen fehlen. */
    suspend fun overview(categories: List<Category>, continueWatching: List<WatchItem>): List<BrowseRow> {
        val fixed = categoryRows ?: buildList {
            add(BrowseRow("new", "Neu hinzugefügt", CardShape.Poster, query(TitleFilter.Newest(ROW_SIZE))))
            for (category in categories.take(CATEGORY_ROWS)) {
                val items = query(TitleFilter.InCategory(category.id), ROW_SIZE)
                add(BrowseRow("c-${category.id}", category.name, CardShape.Poster, items))
            }
        }.filter { it.items.isNotEmpty() }.also { categoryRows = it }

        val started = started(continueWatching)
        val rows = if (started.isEmpty()) fixed
        else listOf(BrowseRow(CONTINUE, "Weiterschauen", CardShape.Landscape, started)) + fixed
        overview = continueWatching to rows
        return rows
    }

    private suspend fun started(items: List<WatchItem>): List<BrowseItem> {
        val cards = LinkedHashMap<String, BrowseItem>()
        for (item in items) {
            if (cards.size == ROW_SIZE) break
            val card = watchCard(item) ?: continue
            if (card.id !in cards) cards[card.id] = card
        }
        return cards.values.toList()
    }

    private suspend fun query(filter: TitleFilter, limit: Int = Int.MAX_VALUE): List<BrowseItem> =
        withContext(Dispatchers.Default) {
            when (kind) {
                ContentKind.Movie -> catalog.movies(filter).take(limit).map { it.toBrowseItem() }
                ContentKind.Series -> catalog.series(filter).take(limit).map { it.toBrowseItem() }
                ContentKind.Live -> error("Sender haben eine eigene Liste")
            }
        }

    private suspend fun watchCard(item: WatchItem): BrowseItem? {
        val id = when {
            kind == ContentKind.Movie && item.kind == WatchKind.Movie -> item.id
            kind == ContentKind.Series && item.kind == WatchKind.Episode -> item.parentId
            else -> null
        } ?: return null
        if (WatchProgress.isFinished(item.positionMs, item.durationMs)) return followingCard(id, item)
        return BrowseItem(
            id = id,
            title = item.title,
            meta = item.subtitle,
            image = item.imageUrl,
            progress = if (item.durationMs > 0) item.positionMs.toFloat() / item.durationMs else null,
        )
    }

    /** Die Folge nach der zu Ende gesehenen, null nach der letzten. */
    private suspend fun followingCard(seriesId: String, watched: WatchItem): BrowseItem? {
        // Auf einem anderen Geraet gesehen: Welche Folge kommt, zeigt dann erst die Detailseite.
        val details = catalog.storedSeriesDetails(seriesId)
            ?: return BrowseItem(seriesId, watched.title, "Nächste Folge", image = watched.imageUrl)
        val next = nextEpisode(details, watched.id) ?: return null
        val image = next.imageUrl ?: details.series.backdropUrl ?: details.series.posterUrl
        return BrowseItem(seriesId, watched.title, episodeLine(next), image = image)
    }
}

private fun meta(year: Int?, rating: Float?, genre: String = "") = listOfNotNull(
    year?.toString(),
    genre.takeIf { it.isNotBlank() },
    rating?.takeIf { it > 0 }?.let { "★ " + String.format(Locale.GERMANY, "%.1f", it) },
).joinToString(" · ")

private fun Movie.toBrowseItem() = BrowseItem(id, title, meta(year, rating), image = posterUrl)

private fun Series.toBrowseItem() =
    BrowseItem(id, title, meta(year, rating, genre), description, image = posterUrl, backdrop = backdropUrl)
