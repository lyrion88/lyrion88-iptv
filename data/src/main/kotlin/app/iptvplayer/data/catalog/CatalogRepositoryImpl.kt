package app.iptvplayer.data.catalog

import android.content.Context
import androidx.sqlite.db.SimpleSQLiteQuery
import app.iptvplayer.core.Account
import app.iptvplayer.core.CatalogRepository
import app.iptvplayer.core.Category
import app.iptvplayer.core.Channel
import app.iptvplayer.core.ContentKind
import app.iptvplayer.core.Episode
import app.iptvplayer.core.Movie
import app.iptvplayer.core.MovieDetails
import app.iptvplayer.core.ProviderException
import app.iptvplayer.core.Season
import app.iptvplayer.core.Series
import app.iptvplayer.core.SeriesDetails
import app.iptvplayer.core.TitleFilter
import app.iptvplayer.core.XtreamUrls
import app.iptvplayer.core.searchKey
import app.iptvplayer.core.xtream.ListResult
import app.iptvplayer.core.xtream.XtreamDetails
import app.iptvplayer.core.xtream.XtreamParser
import app.iptvplayer.data.account.fetch
import java.io.File
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

private const val BATCH = 500
private const val DETAILS_MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000L

/**
 * Sender, Filme und Serien in der eigenen Datenbank "catalog.db". [accounts] liefert den aktuellen Zugang.
 * Pro Prozess nur eine Instanz anlegen, sonst bemerken die Flows fremde Aenderungen nicht.
 */
class CatalogRepositoryImpl internal constructor(
    private val database: CatalogDatabase,
    private val temporary: File,
    private val accounts: Flow<Account?>,
    private val client: OkHttpClient,
    private val clock: () -> Long,
) : CatalogRepository {
    constructor(
        context: Context,
        accounts: Flow<Account?>,
        client: OkHttpClient,
        clock: () -> Long = System::currentTimeMillis,
    ) : this(CatalogDatabase.create(context), File(context.cacheDir, "catalog"), accounts, client, clock)

    private val dao = database.dao()

    /** Steigt bei [clear]. Was vorher begonnen wurde, darf danach nichts mehr speichern. */
    private val generation = AtomicInteger()

    private val refreshMutex = Mutex()

    private class Outcome(val generation: Int, val failure: ProviderException?)

    @Volatile private var lastRefresh: Outcome? = null

    private class Discarded : RuntimeException()

    override fun categories(kind: ContentKind): Flow<List<Pair<Category, Int>>> = when (kind) {
        ContentKind.Live -> dao.liveCategories()
        ContentKind.Movie -> dao.movieCategories()
        ContentKind.Series -> dao.seriesCategories()
    }.map { rows -> rows.map { Category(it.id, it.name) to it.count } }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    override fun channels(): Flow<List<Channel>> = dao.channels().distinctUntilChanged().flowOn(Dispatchers.Default)

    override val refreshedAtMs: Flow<Long?> = dao.refreshedAt().distinctUntilChanged()

    override suspend fun movies(filter: TitleFilter): List<Movie> = withContext(Dispatchers.IO) {
        when (filter) {
            TitleFilter.All -> dao.movies()
            is TitleFilter.InCategory -> dao.moviesIn(filter.categoryId)
            is TitleFilter.Newest -> dao.newestMovies(filter.limit.coerceAtLeast(0))
            is TitleFilter.ByIds -> filter.ids.mapNotNull(dao::movie)
            is TitleFilter.Search -> dao.searchMovies(searchQuery("movies", MOVIE_COLUMNS, filter.query))
        }
    }

    override suspend fun series(filter: TitleFilter): List<Series> = withContext(Dispatchers.IO) {
        when (filter) {
            TitleFilter.All -> dao.series()
            is TitleFilter.InCategory -> dao.seriesIn(filter.categoryId)
            is TitleFilter.Newest -> dao.newestSeries(filter.limit.coerceAtLeast(0))
            is TitleFilter.ByIds -> filter.ids.mapNotNull(dao::seriesEntry)
            is TitleFilter.Search -> dao.searchSeries(searchQuery("series", SERIES_COLUMNS, filter.query))
        }
    }

    private fun searchQuery(table: String, columns: String, query: String): SimpleSQLiteQuery {
        val words = searchKey(query).split(' ').filter { it.isNotEmpty() }
        val where = words.joinToString(" AND ") { "searchName LIKE ? ESCAPE '\\'" }
        val patterns = words.map { "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%" }
        val condition = if (words.isEmpty()) "" else "WHERE $where "
        return SimpleSQLiteQuery(
            "SELECT $columns FROM $table ${condition}ORDER BY position",
            patterns.toTypedArray<Any>(),
        )
    }

    /**
     * Ohne Zugang passiert nichts. Wer waehrend einer laufenden Aktualisierung ruft, wartet auf deren Ergebnis.
     * Netz- und Anmeldefehler brechen ab, eine unbrauchbare Antwort betrifft nur ihre Art.
     */
    override suspend fun refresh() {
        val before = lastRefresh
        refreshMutex.withLock {
            val last = lastRefresh
            if (last !== before && last != null && last.generation == generation.get()) {
                last.failure?.let { throw it }
                return
            }
            val started = generation.get()
            try {
                withContext(Dispatchers.IO) { load(started) }
                lastRefresh = Outcome(started, null)
            } catch (_: Discarded) {
                // Abgemeldet oder Zugang gewechselt.
            } catch (e: ProviderException) {
                if (started != generation.get()) return
                lastRefresh = Outcome(started, e)
                throw e
            }
        }
    }

    /** Verwirft alles. Eine laufende Aktualisierung speichert danach nichts mehr. */
    suspend fun clear() {
        generation.incrementAndGet()
        withContext(Dispatchers.IO) {
            database.runInTransaction {
                dao.deleteAllCategories()
                dao.deleteChannels()
                dao.deleteMovies()
                dao.deleteSeries()
                dao.deleteAllMovieDetails()
                dao.deleteAllSeriesDetails()
                dao.deleteAllSeasons()
                dao.deleteAllEpisodes()
                dao.deleteMeta()
            }
            temporary.deleteRecursively()
        }
    }

    private suspend fun load(started: Int) {
        val account = accounts.first() ?: return
        val urls = XtreamUrls(account)
        val context = currentCoroutineContext()
        temporary.mkdirs()
        temporary.listFiles()?.forEach { it.delete() }

        var failure: ProviderException? = null
        var succeeded = false
        for (kind in ContentKind.entries) {
            try {
                update(kind, urls, context, started)
                succeeded = true
            } catch (e: ProviderException.InvalidResponse) {
                failure = failure ?: e
            }
        }
        // Manche Anbieter haben zum Beispiel keine Serien und antworten dort immer mit einem Fehler.
        if (succeeded) {
            database.runInTransaction {
                ensureCurrent(context, started)
                dao.insertMeta(MetaRow("refreshedAt", clock()))
            }
        }
        failure?.let { throw it }
    }

    private fun ensureCurrent(context: CoroutineContext, started: Int) {
        context.ensureActive()
        if (generation.get() != started) throw Discarded()
    }

    /**
     * Erst alles herunterladen, damit die Verbindung kurz bleibt, dann in einer Transaktion ersetzen.
     * Jeder Fehler darin laesst den alten Stand stehen.
     */
    private suspend fun update(kind: ContentKind, urls: XtreamUrls, context: CoroutineContext, started: Int) {
        val (categoryAction, listAction) = when (kind) {
            ContentKind.Live -> "get_live_categories" to "get_live_streams"
            ContentKind.Movie -> "get_vod_categories" to "get_vod_streams"
            ContentKind.Series -> "get_series_categories" to "get_series"
        }
        val categories = download(urls.api(categoryAction))
        val items = download(urls.api(listAction))
        try {
            database.runInTransaction {
                ensureCurrent(context, started)
                replaceCategories(kind, categories)
                items.inputStream().use { replaceItems(kind, it, context, started) }
                ensureCurrent(context, started)
            }
        } finally {
            categories.delete()
            items.delete()
        }
    }

    private suspend fun download(url: String): File = client.fetch(url) { input ->
        val file = File.createTempFile("list", ".json", temporary)
        file.outputStream().use { input.copyTo(it) }
        file
    }

    private fun replaceCategories(kind: ContentKind, file: File) {
        val existing = dao.categoryCount(kind.name)
        val rows = ArrayList<CategoryRow>()
        val result = file.inputStream().use { input ->
            XtreamParser.categories(input) { rows += CategoryRow(kind.name, it.id, it.name, rows.size) }
        }
        keepOldIfDoubtful(result, existing)
        dao.deleteCategories(kind.name)
        dao.insertCategories(rows)
    }

    private fun replaceItems(kind: ContentKind, input: InputStream, context: CoroutineContext, started: Int) {
        fun <T> batched(insert: (List<T>) -> Unit, read: (add: (T) -> Unit) -> ListResult): ListResult {
            val batch = ArrayList<T>(BATCH)
            val result = read { row ->
                batch += row
                if (batch.size == BATCH) {
                    ensureCurrent(context, started)
                    insert(batch)
                    batch.clear()
                }
            }
            insert(batch)
            return result
        }

        var position = 0
        val existing: Int
        val result = when (kind) {
            ContentKind.Live -> {
                existing = dao.channelCount()
                dao.deleteChannels()
                batched(dao::insertChannels) { add ->
                    XtreamParser.channels(input) {
                        add(ChannelRow(it.id, it.number, it.name, it.categoryId, it.logoUrl, it.epgId, position++))
                    }
                }
            }
            ContentKind.Movie -> {
                existing = dao.movieCount()
                dao.deleteMovies()
                batched(dao::insertMovies) { add ->
                    XtreamParser.movies(input) { add(it.row(position++)) }
                }
            }
            ContentKind.Series -> {
                existing = dao.seriesCount()
                dao.deleteSeries()
                batched(dao::insertSeries) { add ->
                    XtreamParser.series(input) { add(it.row(position++)) }
                }
            }
        }
        keepOldIfDoubtful(result, existing)
    }

    /** Vorhandenes wird nur durch brauchbare Eintraege oder eine ausdruecklich leere Liste ersetzt. */
    private fun keepOldIfDoubtful(result: ListResult, existing: Int) {
        val emptyList = result.isArray && result.elements == 0
        if (existing > 0 && result.accepted == 0 && !emptyList) throw ProviderException.InvalidResponse()
    }

    override suspend fun movieDetails(id: String): MovieDetails = withContext(Dispatchers.IO) {
        val listed = dao.movie(id)
        val cached = dao.movieDetails(id)
        if (cached != null && isFresh(cached.fetchedAtMs)) return@withContext cached.details(listed)

        val started = generation.get()
        val loaded = try {
            val url = detailsUrl("get_vod_info", "vod_id" to id)
            client.fetch(url) { XtreamDetails.movie(it, id, listed) }
        } catch (e: ProviderException) {
            if (cached != null && e.allowsStale()) return@withContext cached.details(listed)
            throw e
        }
        if (loaded != null) {
            save(started) { dao.insertMovieDetails(loaded.row(clock())) }
            loaded
        } else {
            // Der Server weiss nichts: abspielen soll man den Film trotzdem koennen.
            cached?.details(listed)
                ?: listed?.let { MovieDetails(it, "", null, null, "", "", "") }
                ?: throw ProviderException.InvalidResponse()
        }
    }

    override suspend fun seriesDetails(id: String): SeriesDetails = withContext(Dispatchers.IO) {
        val listed = dao.seriesEntry(id)
        val cached = dao.seriesDetails(id)
        // Neue Folgen aendern den Zeitstempel der Liste, dann zaehlt das Alter nicht.
        if (cached != null && isFresh(cached.fetchedAtMs) && (listed?.updatedAtMs ?: 0) <= cached.updatedAtMs) {
            return@withContext cachedSeries(cached, listed)
        }

        val started = generation.get()
        val loaded = try {
            val url = detailsUrl("get_series_info", "series_id" to id)
            client.fetch(url) { XtreamDetails.series(it, id, listed) }
        } catch (e: ProviderException) {
            if (cached != null && e.allowsStale()) return@withContext cachedSeries(cached, listed)
            throw e
        }
        if (loaded != null) {
            save(started) {
                dao.insertSeriesDetails(loaded.series.detailsRow(clock()))
                dao.deleteSeasons(id)
                dao.deleteEpisodes(id)
                dao.insertSeasons(loaded.seasons.map { SeasonRow(id, it.number, it.name) })
                dao.insertEpisodes(loaded.seasons.flatMap { it.episodes }.map { it.row() })
            }
            loaded
        } else {
            cached?.let { cachedSeries(it, listed) }
                ?: listed?.let { SeriesDetails(it, emptyList()) }
                ?: throw ProviderException.InvalidResponse()
        }
    }

    override suspend fun storedSeriesDetails(id: String): SeriesDetails? = withContext(Dispatchers.IO) {
        dao.seriesDetails(id)?.let { cachedSeries(it, dao.seriesEntry(id)) }
    }

    private suspend fun detailsUrl(action: String, parameter: Pair<String, String>): String {
        val account = accounts.first() ?: throw ProviderException.Unreachable()
        return XtreamUrls(account).api(action, parameter)
    }

    private fun save(started: Int, write: () -> Unit) = database.runInTransaction {
        if (generation.get() == started) write()
    }

    private fun isFresh(fetchedAtMs: Long) = clock() - fetchedAtMs in 0 until DETAILS_MAX_AGE_MS

    private fun ProviderException.allowsStale() =
        this is ProviderException.Unreachable || this is ProviderException.InvalidResponse

    private fun cachedSeries(row: SeriesDetailsRow, listed: Series?): SeriesDetails {
        val episodes = dao.episodes(row.id).map { it.episode() }.groupBy { it.season }
        return SeriesDetails(
            series = Series(
                id = row.id,
                title = listed?.title ?: row.title,
                categoryId = listed?.categoryId ?: row.categoryId,
                posterUrl = listed?.posterUrl ?: row.posterUrl,
                backdropUrl = row.backdropUrl ?: listed?.backdropUrl,
                description = row.description,
                genre = row.genre,
                year = listed?.year ?: row.year,
                rating = listed?.rating ?: row.rating,
                updatedAtMs = listed?.updatedAtMs ?: row.updatedAtMs,
            ),
            seasons = dao.seasons(row.id).map { Season(it.number, it.name, episodes[it.number].orEmpty()) },
        )
    }
}

private fun Movie.row(position: Int) = MovieRow(
    id, title, categoryId, posterUrl, year, rating, addedAtMs, extension, position, searchKey(title),
)

private fun Series.row(position: Int) = SeriesRow(
    id, title, categoryId, posterUrl, backdropUrl, description, genre, year, rating, updatedAtMs, position,
    searchKey(title),
)

private fun MovieDetails.row(now: Long) = MovieDetailsRow(
    movie.id, movie.title, movie.categoryId, movie.posterUrl, movie.year, movie.rating, movie.addedAtMs,
    movie.extension, description, backdropUrl, durationMs, genre, director, cast, now,
)

/** Der Listeneintrag ist neuer als der Zwischenspeicher und hat Vorrang. */
private fun MovieDetailsRow.details(listed: Movie?) = MovieDetails(
    movie = listed?.copy(
        posterUrl = listed.posterUrl ?: posterUrl,
        year = listed.year ?: year,
        rating = listed.rating ?: rating,
    ) ?: Movie(id, title, categoryId, posterUrl, year, rating, addedAtMs, extension),
    description = description,
    backdropUrl = backdropUrl,
    durationMs = durationMs,
    genre = genre,
    director = director,
    cast = cast,
)

private fun Series.detailsRow(now: Long) = SeriesDetailsRow(
    id, title, categoryId, posterUrl, backdropUrl, description, genre, year, rating, updatedAtMs, now,
)

private fun Episode.row() = EpisodeRow(
    seriesId, id, season, number, title, description, imageUrl, durationMs, extension,
)

private fun EpisodeRow.episode() = Episode(
    id, seriesId, season, number, title, description, imageUrl, durationMs, extension,
)
