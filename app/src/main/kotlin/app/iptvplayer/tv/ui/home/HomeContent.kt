package app.iptvplayer.tv.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import app.iptvplayer.core.Category
import app.iptvplayer.core.Channel
import app.iptvplayer.core.ContentKind
import app.iptvplayer.core.ProgrammeSource
import app.iptvplayer.core.WatchItem
import app.iptvplayer.tv.AppServices
import app.iptvplayer.tv.ui.library.TitleStore
import app.iptvplayer.tv.ui.live.ChannelDirectory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn

class HomeContent(
    val directory: ChannelDirectory,
    val recent: List<Channel>,
    val favoriteChannels: Set<String>,
    val programmes: ProgrammeSource,
    /** Fuer das Raster, das viele Sender auf einmal laedt. */
    val guideProgrammes: ProgrammeSource,
    val movies: TitleStore,
    val recentMovies: List<String>,
    val favoriteMovies: List<String>,
    val movieCategories: List<Pair<Category, Int>>,
    val series: TitleStore,
    val recentSeries: List<String>,
    val favoriteSeries: List<String>,
    val seriesCategories: List<Pair<Category, Int>>,
    val continueWatching: List<WatchItem>,
)

/** null, bis die Senderliste gelesen ist. */
@Composable
fun rememberHomeContent(services: AppServices, catalogVersion: Long?): HomeContent? {
    val catalog = services.catalog
    val directory by remember(services) {
        combine(catalog.categories(ContentKind.Live), catalog.channels()) { categories, channels ->
            ChannelDirectory(categories.map { it.first }, channels)
        }.flowOn(Dispatchers.Default)
    }.collectAsState(null)
    val recentIds by remember(services) { services.userData.recent(ContentKind.Live) }.collectAsState(emptyList())
    val recentMovies by remember(services) { services.userData.recent(ContentKind.Movie) }.collectAsState(emptyList())
    val recentSeries by remember(services) { services.userData.recent(ContentKind.Series) }.collectAsState(emptyList())
    val continueWatching by remember(services) { services.userData.continueWatching }.collectAsState(emptyList())
    val favorites by remember(services) { services.userData.favorites(ContentKind.Live) }.collectAsState(emptySet())
    val favoriteMovies by remember(services) { services.userData.favorites(ContentKind.Movie) }.collectAsState(emptySet())
    val favoriteSeries by remember(services) { services.userData.favorites(ContentKind.Series) }.collectAsState(emptySet())
    val movieCategories by remember(services) { catalog.categories(ContentKind.Movie) }.collectAsState(emptyList())
    val seriesCategories by remember(services) { catalog.categories(ContentKind.Series) }.collectAsState(emptyList())
    val epgVersion by remember(services) { services.epg.version }.collectAsState(0)
    // Neues Objekt je Import, damit alles neu geladen wird, was daran haengt.
    val programmes = remember(services, epgVersion) { ProgrammeSource(services.epg::load) }
    val guideProgrammes = remember(services, epgVersion) { ProgrammeSource(services.storedProgrammes::load) }
    val movies = remember(services, catalogVersion) { TitleStore(catalog, ContentKind.Movie) }
    val series = remember(services, catalogVersion) { TitleStore(catalog, ContentKind.Series) }

    val channels = directory ?: return null
    val recent = remember(channels, recentIds) { recentIds.mapNotNull(channels.byId::get) }
    return HomeContent(
        channels, recent, favorites, programmes, guideProgrammes,
        movies, recentMovies, favoriteMovies.toList(), movieCategories,
        series, recentSeries, favoriteSeries.toList(), seriesCategories,
        continueWatching,
    )
}
