package app.iptvplayer.tv.ui.details

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.iptvplayer.core.ContentKind
import app.iptvplayer.core.Episode
import app.iptvplayer.core.ProviderException
import app.iptvplayer.core.Season
import app.iptvplayer.core.Series
import app.iptvplayer.core.SeriesDetails
import app.iptvplayer.core.UserDataRepository
import app.iptvplayer.core.WatchItem
import app.iptvplayer.core.WatchKind
import app.iptvplayer.data.user.WatchProgress
import app.iptvplayer.tv.ui.browse.BrowseCard
import app.iptvplayer.tv.ui.browse.BrowseItem
import app.iptvplayer.tv.ui.browse.CardShape
import app.iptvplayer.tv.ui.browse.Hero
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val TabsTop = 346.dp
private val EpisodesTop = 396.dp
private val EpisodeWidth = 160.dp

private class Loaded(val details: SeriesDetails, val seasons: List<Season>)

/**
 * Detailseite einer Serie. Titel, Bild und Beschreibung aus [series] stehen sofort da, die Folgen nach dem Laden.
 *
 * Zum Abspielen nimmt der Aufrufer die Seite aus der Komposition und hält ihren Zustand in einem
 * `SaveableStateProvider`. Kommt sie zurück, liegt der Fokus auf der zuletzt gespielten Folge. Verlässt der
 * Nutzer die Seite über [onBack], gehört der Zustand verworfen (`removeState`).
 */
@Composable
fun SeriesDetailsScreen(
    series: Series,
    loadDetails: suspend (seriesId: String) -> SeriesDetails,
    userData: UserDataRepository,
    onPlayEpisode: (SeriesDetails, Episode, startPositionMs: Long) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val load by rememberUpdatedState(loadDetails)
    val scope = rememberCoroutineScope()
    var attempt by remember { mutableIntStateOf(0) }
    var loaded by remember(series.id) { mutableStateOf<Loaded?>(null) }
    var error by remember(series.id) { mutableStateOf<ProviderException?>(null) }
    var positions by remember(series.id) { mutableStateOf<Map<String, WatchItem>?>(null) }
    var selectedSeason by rememberSaveable(series.id) { mutableStateOf<Int?>(null) }
    var returnEpisodeId by rememberSaveable(series.id) { mutableStateOf<String?>(null) }
    var returnMark by rememberSaveable(series.id) { mutableLongStateOf(0L) }
    var focusedEpisode by remember(series.id) { mutableStateOf<Episode?>(null) }
    // Je Staffel die zuletzt ausgewählte Folge.
    val lastFocused = remember(series.id) { mutableStateMapOf<Int, String>() }
    val rowStates = remember(series.id) { mutableMapOf<Int, LazyListState>() }
    var enterRow by remember { mutableIntStateOf(0) }
    // Staffel, deren Folgenreihe gerade wirklich dasteht.
    val rowSeason = remember(series.id) { IntArray(1) { -1 } }
    var starting by remember { mutableStateOf(false) }

    val mainFocus = remember { FocusRequester() }
    val tabFocus = remember { FocusRequester() }
    val entryFocus = remember { FocusRequester() }

    val target = remember(series.id) {
        derivedStateOf {
            val seasons = loaded?.seasons
            val saved = positions
            if (seasons == null || saved == null) null else resumeTarget(seasons, saved)
        }
    }

    // Diese Funktionen lesen den Zustand direkt, Tasten kommen schneller als die nächste Komposition.
    fun ready() = loaded != null && positions != null
    fun seasons(): List<Season> = if (ready()) loaded?.seasons.orEmpty() else emptyList()
    fun shownSeason(): Season? = seasons().let { all ->
        all.find { it.number == selectedSeason }
            ?: all.find { season -> season.episodes.any { it.id == target.value?.episode?.id } }
            ?: all.firstOrNull()
    }
    fun entryIndex(season: Season): Int {
        val id = lastFocused[season.number] ?: target.value?.episode?.id
        return season.episodes.indexOfFirst { it.id == id }.coerceAtLeast(0)
    }
    fun rowState(season: Season): LazyListState =
        rowStates.getOrPut(season.number) { LazyListState((entryIndex(season) - 1).coerceAtLeast(0)) }

    LaunchedEffect(series.id, attempt) {
        try {
            val details = load(series.id)
            loaded = withContext(Dispatchers.Default) { Loaded(details, orderedSeasons(details)) }
        } catch (e: ProviderException) {
            error = e
        }
    }
    LaunchedEffect(series.id, userData) {
        // Der Verlauf meldet jedes Speichern, auch wenn die Seite unter dem Player stehen bleibt.
        userData.history.collect { positions = userData.episodePositions(series.id) }
    }

    // Eine einzige Instanz: ein scrollToItem auf einer nie angezeigten Liste kehrt nicht zurück.
    val tabState = remember(series.id) { LazyListState() }
    suspend fun revealSeason(number: Int) {
        tabState.scrollToItem((seasons().indexOfFirst { it.number == number } - 1).coerceAtLeast(0))
    }
    LaunchedEffect(series.id, ready()) {
        // Bei 30 Staffeln liegt die ausgewählte sonst außerhalb des Bildes.
        shownSeason()?.let { revealSeason(it.number) }
    }

    LaunchedEffect(series.id) {
        val playedId = returnEpisodeId
        if (playedId == null) {
            withFrameNanos { }
            mainFocus.requestFocus()
            return@LaunchedEffect
        }
        snapshotFlow { ready() || error != null }.first { it }
        returnEpisodeId = null
        val id = focusAfterPlayback(positions.orEmpty(), playedId, returnMark)
        val season = seasons().find { s -> s.episodes.any { it.id == id } }
        if (season == null) {
            withFrameNanos { }
            mainFocus.requestFocus()
            return@LaunchedEffect
        }
        selectedSeason = season.number
        lastFocused[season.number] = id
        withFrameNanos { }
        revealSeason(season.number)
        rowState(season).scrollToItem((entryIndex(season) - 1).coerceAtLeast(0))
        withFrameNanos { }
        entryFocus.requestFocus()
    }
    LaunchedEffect(enterRow) {
        // Erst nach der Komposition steht die Reihe der gerade gewählten Staffel.
        if (enterRow == 0) return@LaunchedEffect
        withFrameNanos { }
        if (shownSeason() != null) entryFocus.requestFocus()
    }

    fun start(episode: Episode, positionMs: Long) {
        val details = loaded?.details ?: return
        val season = seasons().find { s -> s.episodes.any { it.id == episode.id } } ?: return
        returnEpisodeId = episode.id
        returnMark = positions?.values?.maxOfOrNull { it.watchedAtMs } ?: 0
        selectedSeason = season.number
        lastFocused[season.number] = episode.id
        onPlayEpisode(details, episode, positionMs)
    }

    fun startFromRow(episode: Episode) {
        if (starting) return
        starting = true
        scope.launch {
            try {
                start(episode, userData.position(WatchKind.Episode, episode.id))
            } finally {
                starting = false
            }
        }
    }

    val info = loaded?.details?.series ?: series
    val episode = focusedEpisode
    val season = shownSeason()

    DetailsPage(onBack, modifier) {
        Hero(
            BrowseItem(
                id = series.id,
                title = series.title,
                meta = if (episode != null) {
                    episodeMeta(episode.season, episode.number, episode.durationMs)
                } else {
                    seriesMeta(
                        info.year ?: series.year,
                        loaded?.seasons?.count { it.number != 0 } ?: 0,
                        info.genre.ifBlank { series.genre },
                        info.rating ?: series.rating,
                    )
                },
                description = if (episode != null) {
                    episode.description.ifBlank { "Keine Beschreibung vorhanden." }
                } else {
                    info.description.ifBlank { series.description }
                },
                image = series.posterUrl,
                backdrop = info.backdropUrl ?: series.backdropUrl,
            ),
            startInset = HeroInset,
        )

        val empty = ready() && season == null
        Column(
            Modifier
                .padding(start = PageStart, top = ButtonsTop)
                .onFocusChanged { if (it.hasFocus) focusedEpisode = null },
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.onKeyEvent {
                    if (it.key != Key.DirectionDown) return@onKeyEvent false
                    if (it.type == KeyEventType.KeyDown && seasons().isNotEmpty()) tabFocus.requestFocus()
                    true
                },
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val next = target.value
                // Ein Knopf für alle Zustände, damit der Fokus beim Laden nicht verloren geht.
                DetailsButton(
                    when {
                        error != null || empty -> "Erneut versuchen"
                        next == null -> "Lädt …"
                        else -> next.label
                    },
                    onClick = {
                        val play = target.value
                        if (error != null || (ready() && play == null)) {
                            error = null
                            loaded = null
                            attempt++
                        } else if (play != null) {
                            start(play.episode, play.positionMs)
                        }
                    },
                    modifier = Modifier.focusRequester(mainFocus),
                    progress = next?.takeIf { error == null }?.let { play ->
                        positions?.get(play.episode.id)?.let { WatchProgress.fraction(it.positionMs, it.durationMs) }
                    },
                )
                FavoriteButton(userData, ContentKind.Series, series.id)
            }
            error?.let { Note(errorText(it)) }
            if (empty) Note("Keine Folgen vorhanden.")
        }

        if (season != null) {
            SeasonTabs(
                seasons = loaded?.seasons.orEmpty(),
                selected = season.number,
                state = tabState,
                selectedFocus = tabFocus,
                onSelect = {
                    focusedEpisode = null
                    selectedSeason = it
                },
                onUp = { mainFocus.requestFocus() },
                onDown = {
                    // Sofort, damit die nächsten Tasten schon die Reihe treffen. Nach einem Staffelwechsel im
                    // selben Bild steht sie noch nicht da.
                    if (rowSeason[0] == selectedSeason) entryFocus.requestFocus() else enterRow++
                },
                modifier = Modifier.padding(top = TabsTop),
            )
            val state = rowState(season)
            SideEffect { rowSeason[0] = season.number }
            KeepInView(leading = PageStart, trailing = PageStart) {
                LazyRow(
                    state = state,
                    modifier = Modifier
                        .padding(top = EpisodesTop)
                        .fillMaxWidth()
                        .onKeyEvent {
                            val index = entryIndex(shownSeason() ?: return@onKeyEvent false)
                            val last = (shownSeason()?.episodes?.size ?: 0) - 1
                            val down = it.type == KeyEventType.KeyDown
                            when (it.key) {
                                Key.DirectionUp -> {
                                    if (down) tabFocus.requestFocus()
                                    true
                                }
                                Key.DirectionDown -> true
                                // An den Enden bleibt der Fokus stehen, statt in eine andere Reihe zu springen.
                                Key.DirectionLeft, Key.DirectionRight -> {
                                    if (down) state.catchUp(index)
                                    index == if (it.key == Key.DirectionLeft) 0 else last
                                }
                                else -> false
                            }
                        },
                    contentPadding = PaddingValues(horizontal = PageStart),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    itemsIndexed(season.episodes, key = { _, it -> it.id }) { i, item ->
                        EpisodeCard(
                            episode = item,
                            saved = positions?.get(item.id),
                            onFocus = {
                                focusedEpisode = item
                                selectedSeason = season.number
                                lastFocused[season.number] = item.id
                            },
                            onClick = { startFromRow(item) },
                            modifier = if (i == entryIndex(season)) Modifier.focusRequester(entryFocus) else Modifier,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SeasonTabs(
    seasons: List<Season>,
    selected: Int,
    state: LazyListState,
    selectedFocus: FocusRequester,
    onSelect: (Int) -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focusedIndex by remember { mutableIntStateOf(0) }
    Box(modifier.fillMaxWidth().height(36.dp)) {
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = PageStart)
                .fillMaxWidth()
                .height(1.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
        KeepInView(leading = 140.dp, trailing = 140.dp) {
            LazyRow(
                state = state,
                modifier = Modifier.fillMaxSize().onKeyEvent {
                    val down = it.type == KeyEventType.KeyDown
                    when (it.key) {
                        Key.DirectionUp -> {
                            if (down) onUp()
                            true
                        }
                        Key.DirectionDown -> {
                            if (down) onDown()
                            true
                        }
                        Key.DirectionLeft, Key.DirectionRight -> {
                            if (down) state.catchUp(focusedIndex)
                            focusedIndex == if (it.key == Key.DirectionLeft) 0 else seasons.lastIndex
                        }
                        else -> false
                    }
                },
                contentPadding = PaddingValues(horizontal = PageStart - 12.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(seasons, key = { _, it -> it.number }) { i, season ->
                    SeasonTab(
                        name = seasonName(season.number),
                        selected = season.number == selected,
                        onClick = onDown,
                        modifier = (if (season.number == selected) Modifier.focusRequester(selectedFocus) else Modifier)
                            .onFocusChanged {
                                if (it.isFocused) {
                                    focusedIndex = i
                                    onSelect(season.number)
                                }
                            },
                    )
                }
            }
        }
    }
}

@Composable
private fun SeasonTab(name: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.width(IntrinsicSize.Max)) {
        Surface(
            onClick = onClick,
            modifier = modifier.height(30.dp),
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent,
                contentColor = if (selected) scheme.onBackground else scheme.onSurfaceVariant,
                focusedContainerColor = scheme.onBackground,
                focusedContentColor = scheme.background,
                pressedContainerColor = scheme.onBackground,
                pressedContentColor = scheme.background,
            ),
        ) {
            Text(
                name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            )
        }
        Box(
            Modifier
                .padding(top = 4.dp, start = 12.dp, end = 12.dp)
                .fillMaxWidth()
                .height(2.dp)
                .background(if (selected) scheme.onBackground else Color.Transparent),
        )
    }
}

@Composable
private fun EpisodeCard(
    episode: Episode,
    saved: WatchItem?,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val watched = saved != null && WatchProgress.isFinished(saved.positionMs, saved.durationMs)
    Box(Modifier.width(EpisodeWidth)) {
        BrowseCard(
            item = BrowseItem(
                id = episode.id,
                title = "${episode.number}. ${episode.title.ifBlank { "Folge ${episode.number}" }}",
                image = episode.imageUrl,
                progress = saved?.let { WatchProgress.fraction(it.positionMs, it.durationMs) },
            ),
            shape = CardShape.Landscape,
            onFocus = onFocus,
            onClick = onClick,
            modifier = modifier,
            fillWidth = true,
        )
        if (watched) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(7.dp)
                    .size(20.dp)
                    .background(Color.Black.copy(alpha = 0.72f), CircleShape)
                    .semantics { contentDescription = "Gesehen" },
                contentAlignment = Alignment.Center,
            ) {
                CompositionLocalProvider(LocalContentColor provides Color.White) { CheckMark() }
            }
        }
    }
}

/**
 * Kommen Tasten im Schwall, läuft das Scrollen dem Fokus hinterher, und ab zwei Karten außerhalb des Bildes
 * findet die Fokussuche keinen Nachbarn mehr. Dann wird sofort gesprungen. Die Einträge einer Reihe sind (fast)
 * gleich breit, das genügt zum Schätzen.
 */
private fun LazyListState.catchUp(focusedIndex: Int) {
    val info = layoutInfo
    val first = info.visibleItemsInfo.firstOrNull() ?: return
    val step = first.size + info.mainAxisItemSpacing
    val offset = first.offset + (focusedIndex - first.index) * step
    val max = info.viewportEndOffset - info.afterContentPadding - first.size
    val behind = when {
        offset < -step -> offset
        offset > max + step -> offset - max
        else -> return
    }
    dispatchRawDelta(behind.toFloat())
}

/** Hält das ausgewählte Element mit Abstand zu den Rändern, gescrollt wird erst dort. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun KeepInView(leading: Dp, trailing: Dp, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val spec = remember(density, leading, trailing) {
        val start = with(density) { leading.toPx() }
        val end = with(density) { trailing.toPx() }
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = when {
                offset < start -> offset - start
                offset + size > containerSize - end -> offset + size - (containerSize - end)
                else -> 0f
            }
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}
