package app.iptvplayer.tv.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.tv.material3.MaterialTheme
import app.iptvplayer.core.Account
import app.iptvplayer.core.Channel
import app.iptvplayer.core.ContentKind
import app.iptvplayer.core.DeviceSyncState
import app.iptvplayer.core.Episode
import app.iptvplayer.core.Movie
import app.iptvplayer.core.MovieDetails
import app.iptvplayer.core.Profile
import app.iptvplayer.core.Series
import app.iptvplayer.core.SeriesDetails
import app.iptvplayer.core.TitleFilter
import app.iptvplayer.core.WatchItem
import app.iptvplayer.core.WatchKind
import app.iptvplayer.core.XtreamUrls
import app.iptvplayer.core.liveExtension
import app.iptvplayer.data.user.WatchProgress
import app.iptvplayer.tv.AppServices
import app.iptvplayer.tv.BuildConfig
import app.iptvplayer.tv.ui.browse.BrowseItem
import app.iptvplayer.tv.ui.details.MovieDetailsScreen
import app.iptvplayer.tv.ui.details.SeriesDetailsScreen
import app.iptvplayer.tv.ui.details.nextEpisode
import app.iptvplayer.tv.ui.details.previousEpisode
import app.iptvplayer.tv.ui.details.startOf
import app.iptvplayer.tv.ui.details.seasonName
import app.iptvplayer.tv.ui.devices.ConnectScreen
import app.iptvplayer.tv.ui.devices.DevicesPage
import app.iptvplayer.tv.ui.epg.AssignScreen
import app.iptvplayer.tv.ui.home.HomeScreen
import app.iptvplayer.tv.ui.home.ReturnTo
import app.iptvplayer.tv.ui.home.Section
import app.iptvplayer.tv.ui.home.rememberHomeContent
import app.iptvplayer.tv.ui.login.FirstLoadScreen
import app.iptvplayer.tv.ui.login.LoginScreen
import app.iptvplayer.tv.ui.photo.PhotoReceiver
import app.iptvplayer.tv.ui.player.PlayerPreferences
import app.iptvplayer.tv.ui.player.PlayerScreen
import app.iptvplayer.tv.ui.player.SecondStream
import app.iptvplayer.tv.ui.player.VodItem
import app.iptvplayer.tv.ui.player.VodPlayerScreen
import app.iptvplayer.tv.ui.player.playbackDiagnostics
import app.iptvplayer.tv.ui.profiles.LocalProfileImages
import app.iptvplayer.tv.ui.profiles.ProfileChooser
import app.iptvplayer.tv.ui.settings.AppPage
import app.iptvplayer.tv.ui.settings.SettingsScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch

private const val TITLE = "title"
private const val LAST_SAVE_MS = 1_500L
private const val ASK_AGAIN_MS = 3 * 60 * 60 * 1000L

/** Unterscheidet "noch nicht gelesen" von "nicht eingerichtet". */
private class Loaded<T>(val value: T)

@Composable
fun AppRoot(services: AppServices) {
    val account by produceState<Loaded<Account?>?>(null, services) {
        services.accounts.account.collect { value = Loaded(it) }
    }
    val refreshedAt by produceState<Loaded<Long?>?>(null, services) {
        services.catalog.refreshedAtMs.collect { value = Loaded(it) }
    }
    val sync by services.sync.state.collectAsState()
    var connecting by remember { mutableStateOf(false) }

    fun logout() {
        services.scope.launch {
            services.sync.stop()
            services.accounts.logout()
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val loadedAccount = account ?: return@Box
        val loadedRefresh = refreshedAt ?: return@Box
        val current = loadedAccount.value
        val devices by services.devices.state.collectAsState(DeviceSyncState.Off)
        LaunchedEffect(Unit) {
            services.devices.state.map { (it as? DeviceSyncState.On)?.server }.distinctUntilChanged()
                .collect(services.updates::serverChanged)
        }
        LifecycleResumeEffect(Unit) {
            services.updates.resumed()
            val job = services.scope.launch { services.devices.keepSynced() }
            onPauseOrDispose {
                job.cancel()
                services.scope.launch {
                    // Der Player speichert seine Stelle erst beim Verlassen.
                    delay(LAST_SAVE_MS)
                    services.devices.syncNow()
                }
            }
        }
        if (connecting) {
            ConnectScreen(
                defaultServer = BuildConfig.SYNC_SERVER,
                connect = services::connect,
                join = services::join,
                // Mit eigenem Zugang gaebe es etwas zu verlieren, wenn der Schluessel nicht vom eigenen Rechner kaeme.
                askBeforeJoining = current != null,
                onDone = { connecting = false },
                onBack = { connecting = false },
            )
            return@Box
        }
        if (current == null) {
            LoginScreen(
                login = { server, username, password -> services.accounts.login(server, username, password) },
                connected = devices is DeviceSyncState.On,
                serverFirst = BuildConfig.SYNC_SERVER.isNotEmpty(),
                onConnect = { connecting = true },
            )
            return@Box
        }
        val images by services.profileImages.collectAsState(emptyMap())
        // Auch nach dem Standby: die App bleibt auf dem Stick oft tagelang im Speicher.
        LifecycleResumeEffect(current) {
            services.sync.start()
            onPauseOrDispose {}
        }
        if (loadedRefresh.value == null) {
            FirstLoadScreen(sync, onRetry = { services.sync.start() }, onLogout = ::logout)
        } else {
            CompositionLocalProvider(LocalProfileImages provides images) {
                WithProfile(services) { profile, onSwitchProfile ->
                    SignedIn(
                        services, current, loadedRefresh.value, profile, onSwitchProfile, ::logout,
                        devicesPage = { firstButton, modifier ->
                            DevicesPage(services.devices, devices, { connecting = true }, onSwitchProfile, firstButton, modifier)
                        },
                    )
                }
            }
        }
    }
}

/** Fragt beim Start, wer schaut, wenn es mehrere Profile gibt. [content] gilt immer nur fuer ein Profil. */
@Composable
private fun WithProfile(services: AppServices, content: @Composable (Profile, onSwitchProfile: () -> Unit) -> Unit) {
    val scope = rememberCoroutineScope()
    val profiles by services.profiles.profiles.collectAsState(null)
    val active by services.profiles.active.collectAsState(null)
    var chosenId by remember { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf(false) }
    // Die App bleibt auf dem Stick oft tagelang im Speicher. Nach einer langen Pause schaut vielleicht jemand anderes.
    var leftAt by remember { mutableLongStateOf(0) }
    LifecycleStartEffect(Unit) {
        if (leftAt > 0 && SystemClock.elapsedRealtime() - leftAt > ASK_AGAIN_MS) chosenId = null
        onStopOrDispose { leftAt = SystemClock.elapsedRealtime() }
    }
    val all = profiles ?: return
    val current = active ?: return

    // Gibt es das Profil nicht mehr, hat es ein anderes Geraet geloescht.
    val chosen = all.find { it.id == chosenId }
    if (choosing || chosen == null && all.size > 1) {
        ProfileChooser(
            profiles = all,
            activeId = current.id,
            onSelect = { profile ->
                scope.launch {
                    services.profiles.select(profile.id)
                    chosenId = profile.id
                    choosing = false
                    services.scope.launch { services.devices.syncNow() }
                }
            },
            onSave = services::saveProfile,
            onDelete = services.profiles::delete,
            onBack = if (chosen == null) null else ({ choosing = false }),
            photoReceiver = { onImage, onClose -> PhotoReceiver(onImage, onClose) },
        )
    } else if (chosen == null) {
        LaunchedEffect(current.id) { chosenId = current.id }
    } else if (chosen.id == current.id) {
        key(chosen.id) { content(chosen) { choosing = true } }
    }
}

/** Detailseite. */
private sealed interface Title {
    data class OfMovie(val movie: Movie) : Title
    data class OfSeries(val series: Series) : Title
}

private sealed interface Playback {
    data class Live(val channel: Channel, val playlist: List<Channel>) : Playback
    data class Film(val details: MovieDetails, val startMs: Long) : Playback
    data class OfEpisode(val details: SeriesDetails, val episode: Episode, val startMs: Long) : Playback
}

@Composable
private fun SignedIn(
    services: AppServices,
    account: Account,
    catalogVersion: Long?,
    profile: Profile,
    onSwitchProfile: () -> Unit,
    onLogout: () -> Unit,
    devicesPage: @Composable (FocusRequester, Modifier) -> Unit,
) {
    val content = rememberHomeContent(services, catalogVersion) ?: return
    val urls = remember(account) { XtreamUrls(account) }
    val screens = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()
    var section by rememberSaveable { mutableStateOf(Section.Live) }
    var title by remember { mutableStateOf<Title?>(null) }
    var playback by remember { mutableStateOf<Playback?>(null) }
    // Bei jedem Oeffnen des Players wieder die Vorgaben, bei der naechsten Folge nicht.
    val playerPreferences = remember(playback == null) { PlayerPreferences(services.playerDefaults) }
    var returnTo by remember { mutableStateOf<ReturnTo?>(null) }
    var assigning by remember { mutableStateOf<Channel?>(null) }

    fun save(item: WatchItem) {
        services.scope.launch { services.userData.saveWatched(item) }
    }

    fun savedPosition(item: VodItem) = services.userData.history.mapNotNull { history ->
        history.find { it.kind == item.kind && it.id == item.id }
            ?.takeIf { WatchProgress.isResumable(it.positionMs, it.durationMs) }?.positionMs
    }

    fun open(kind: ContentKind, item: BrowseItem) {
        // Vielleicht lief der Titel gerade noch in einem anderen Zimmer.
        services.scope.launch { services.devices.syncNow() }
        scope.launch {
            val byId = TitleFilter.ByIds(listOf(item.id))
            title = if (kind == ContentKind.Movie) {
                Title.OfMovie(services.catalog.movies(byId).firstOrNull() ?: item.toMovie())
            } else {
                Title.OfSeries(services.catalog.series(byId).firstOrNull() ?: item.toSeries())
            }
            returnTo = ReturnTo.ToTitle
        }
    }

    fun closeTitle() {
        title = null
        screens.removeState(TITLE)
    }

    val accountInfo by services.accounts.info.collectAsState(null)
    // Nur ob es etwas gibt, sonst baute jeder Prozentschritt beim Laden hier alles neu auf.
    val updateAvailable by remember { services.updates.state.map { it.release != null }.distinctUntilChanged() }
        .collectAsState(false)

    when (val playing = playback) {
        is Playback.Live -> PlayerScreen(
            channels = playing.playlist,
            startChannelId = playing.channel.id,
            preferences = playerPreferences,
            streamUrl = { urls.live(it.id, liveExtension(accountInfo?.outputFormats.orEmpty())) },
            onChannelChanged = { returnTo = ReturnTo.ToChannel(it.id) },
            onWatched = { save(WatchItem(WatchKind.Channel, it.id, it.name, imageUrl = it.logoUrl)) },
            onExit = { playback = null },
            programmes = content.programmes,
            secondStream = SecondStream(
                content.directory, content.recent, content.favoriteChannels, accountInfo?.maxConnections,
            ),
        )
        is Playback.Film -> {
            val item = playing.details.toVodItem(urls, playing.startMs)
            VodPlayerScreen(
                item = item,
                preferences = playerPreferences,
                onProgress = { position, duration -> save(item.watched(position, duration)) },
                onExit = { playback = null },
                savedPosition = savedPosition(item),
            )
        }
        is Playback.OfEpisode -> {
            val details = playing.details
            val item = playing.episode.toVodItem(details.series, urls, playing.startMs)
            val before = remember(playing) { previousEpisode(details, playing.episode.id) }
            val following = remember(playing) { nextEpisode(details, playing.episode.id) }
            VodPlayerScreen(
                item = item,
                previous = before?.toVodItem(details.series, urls, 0),
                next = following?.toVodItem(details.series, urls, 0),
                preferences = playerPreferences,
                onProgress = { position, duration -> save(item.watched(position, duration)) },
                onSwitch = { target ->
                    val episode = listOfNotNull(before, following).first { it.id == target.id }
                    scope.launch {
                        val start = startOf(episode, services.userData.episodePositions(details.series.id))
                        // Inzwischen kann der Player verlassen sein.
                        if (playback === playing) playback = Playback.OfEpisode(details, episode, start)
                    }
                },
                onExit = { playback = null },
                savedPosition = savedPosition(item),
            )
        }
        null -> assigning?.let { channel ->
            AssignScreen(
                channel = channel,
                assignments = services.assignments,
                epgVersion = services.epg.version,
                sync = services.sync.state,
                reload = services.sync::reloadEpg,
                onBack = { assigning = null },
            )
        } ?: when (val shown = title) {
            is Title.OfMovie -> MovieDetailsScreen(
                movie = shown.movie,
                loadDetails = services.catalog::movieDetails,
                userData = services.userData,
                onPlayMovie = { details, start -> playback = Playback.Film(details, start) },
                onBack = ::closeTitle,
            )
            is Title.OfSeries -> screens.SaveableStateProvider(TITLE) {
                SeriesDetailsScreen(
                    series = shown.series,
                    loadDetails = services.catalog::seriesDetails,
                    userData = services.userData,
                    onPlayEpisode = { details, episode, start ->
                        playback = Playback.OfEpisode(details, episode, start)
                    },
                    onBack = ::closeTitle,
                )
            }
            null -> screens.SaveableStateProvider("home") {
                HomeScreen(
                    content = content,
                    section = section,
                    onSectionChange = { section = it },
                    returnTo = returnTo,
                    onPlay = { channel, list ->
                        returnTo = ReturnTo.ToChannel(channel.id)
                        playback = Playback.Live(channel, list)
                    },
                    onOpenTitle = ::open,
                    onToggleFavorite = { channel ->
                        services.scope.launch {
                            val favorite = channel.id !in content.favoriteChannels
                            services.userData.setFavorite(ContentKind.Live, channel.id, favorite)
                        }
                    },
                    onAssignEpg = { channel ->
                        returnTo = ReturnTo.ToChannel(channel.id)
                        assigning = channel
                    },
                    profile = profile,
                    onSwitchProfile = onSwitchProfile,
                    updateAvailable = updateAvailable,
                    settings = { toApp -> Settings(services, catalogVersion, toApp, onLogout, devicesPage) },
                )
            }
        }
    }
}

/** Aus dem Verlauf, obwohl der Anbieter den Titel nicht mehr fuehrt. Die Detailseite meldet, was noch geht. */
private fun BrowseItem.toMovie() = Movie(id, title, "", image as? String, null, null, 0, "mp4")

private fun BrowseItem.toSeries() = Series(id, title, "", image as? String, null, "", "", null, null, 0)

private fun MovieDetails.toVodItem(urls: XtreamUrls, startMs: Long) = VodItem(
    kind = WatchKind.Movie,
    id = movie.id,
    title = movie.title,
    url = urls.movie(movie),
    imageUrl = backdropUrl ?: movie.posterUrl,
    startPositionMs = startMs,
)

private fun Episode.toVodItem(series: Series, urls: XtreamUrls, startMs: Long) = VodItem(
    kind = WatchKind.Episode,
    id = id,
    title = series.title,
    subtitle = listOf(seasonName(season), "Folge $number", title).distinct().filter { it.isNotBlank() }.joinToString(" · "),
    url = urls.episode(this),
    imageUrl = imageUrl ?: series.backdropUrl ?: series.posterUrl,
    parentId = series.id,
    startPositionMs = startMs,
)

private fun VodItem.watched(positionMs: Long, durationMs: Long) =
    WatchItem(kind, id, title, subtitle, imageUrl, parentId, positionMs, durationMs)

@Composable
private fun Settings(
    services: AppServices,
    catalogVersion: Long?,
    toApp: Boolean,
    onLogout: () -> Unit,
    devicesPage: @Composable (FocusRequester, Modifier) -> Unit,
) {
    val info by services.accounts.info.collectAsState(null)
    val epgRefreshedAt by services.epg.refreshedAtMs.collectAsState(null)
    val sync by services.sync.state.collectAsState()
    val disturbances by playbackDiagnostics.events.collectAsState()
    val totals by playbackDiagnostics.totals.collectAsState()
    SettingsScreen(
        info, catalogVersion, epgRefreshedAt, sync, services.playerDefaults, disturbances, totals,
        { services.sync.start(force = true) }, onLogout, devicesPage,
        appPage = { firstButton, modifier ->
            val update by services.updates.state.collectAsState()
            AppPage(services.updates, update, BuildConfig.VERSION_NAME, firstButton, modifier)
        },
        toApp = toApp,
    )
}
