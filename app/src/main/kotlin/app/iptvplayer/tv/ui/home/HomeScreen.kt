package app.iptvplayer.tv.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Tab
import androidx.tv.material3.TabRow
import androidx.tv.material3.Text
import app.iptvplayer.core.Channel
import app.iptvplayer.core.ContentKind
import app.iptvplayer.core.Profile
import app.iptvplayer.tv.ui.browse.BrowseItem
import app.iptvplayer.tv.ui.common.LogoMark
import app.iptvplayer.tv.ui.epg.GuideScreen
import app.iptvplayer.tv.ui.library.LibraryScreen
import app.iptvplayer.tv.ui.live.LiveScreen
import app.iptvplayer.tv.ui.profiles.ProfileAvatar
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.delay

enum class Section(val title: String) {
    Live("Live"),
    Movies("Filme"),
    Series("Serien"),
    Epg("EPG"),
    Settings("Einstellungen"),
}

/** Kommt aus einer Wiedergabe oder Detailseite zurueck. */
sealed interface ReturnTo {
    data class ToChannel(val id: String) : ReturnTo
    data object ToTitle : ReturnTo
}

private const val LEAVE_MS = 3_000L

@Composable
fun HomeScreen(
    content: HomeContent,
    section: Section,
    onSectionChange: (Section) -> Unit,
    returnTo: ReturnTo?,
    onPlay: (Channel, List<Channel>) -> Unit,
    onOpenTitle: (ContentKind, BrowseItem) -> Unit,
    onToggleFavorite: (Channel) -> Unit,
    onAssignEpg: (Channel) -> Unit,
    profile: Profile,
    onSwitchProfile: () -> Unit,
    updateAvailable: Boolean,
    settings: @Composable (toApp: Boolean) -> Unit,
) {
    val tabFocus = remember { FocusRequester() }
    var tabsFocused by remember { mutableStateOf(false) }
    // Nach Player oder Detailseite liegt der Fokus wieder dort, wo er war, sonst startet er in der Navigation.
    // Gilt nur fuer den ersten Bereich danach, spaetere Wechsel lassen den Fokus in der Navigation.
    var pendingReturn by remember { mutableStateOf(returnTo) }
    // Zählt die Drücke auf "Update", damit die Einstellungen jedes Mal neu auf der Seite "App" beginnen.
    var toApp by remember { mutableIntStateOf(0) }
    var updateFocused by remember { mutableStateOf(false) }
    val returnChannelId = (pendingReturn as? ReturnTo.ToChannel)?.id

    LaunchedEffect(Unit) { if (pendingReturn == null) tabFocus.requestFocus() }
    // Zurueck fuehrt erst zur Navigation und verlaesst die App nur von dort.
    BackHandler(enabled = !tabsFocused) { tabFocus.requestFocus() }
    // Aus den Listen ist man mit zweimal Zurueck schnell versehentlich draussen, deshalb hier nachfragen.
    var leaving by remember { mutableStateOf(false) }
    BackHandler(enabled = tabsFocused && !leaving) { leaving = true }
    LaunchedEffect(leaving, tabsFocused) {
        if (leaving && tabsFocused) delay(LEAVE_MS)
        leaving = false
    }

    Box(Modifier.fillMaxSize()) {
        when (section) {
            Section.Live -> LiveScreen(
                directory = content.directory,
                recent = content.recent,
                favorites = content.favoriteChannels,
                programmes = content.programmes,
                returnTo = returnChannelId,
                onPlay = onPlay,
                onToggleFavorite = onToggleFavorite,
                onAssignEpg = onAssignEpg,
            )
            Section.Movies -> key(section) {
                LibraryScreen(
                    "Alle Filme", "In allen Filmen suchen",
                    content.movies, content.recentMovies, content.favoriteMovies, content.movieCategories,
                    content.continueWatching,
                    returning = pendingReturn == ReturnTo.ToTitle,
                    onClick = { onOpenTitle(ContentKind.Movie, it) },
                )
            }
            Section.Series -> key(section) {
                LibraryScreen(
                    "Alle Serien", "In allen Serien suchen",
                    content.series, content.recentSeries, content.favoriteSeries, content.seriesCategories,
                    content.continueWatching,
                    returning = pendingReturn == ReturnTo.ToTitle,
                    onClick = { onOpenTitle(ContentKind.Series, it) },
                )
            }
            Section.Epg -> GuideScreen(
                directory = content.directory,
                favorites = content.favoriteChannels,
                programmes = content.guideProgrammes,
                initialChannelId = returnChannelId,
                onPlay = onPlay,
                modifier = Modifier.padding(top = 72.dp),
            )
            Section.Settings -> key(toApp) { settings(toApp > 0) }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 40.dp, end = 48.dp, top = 24.dp)
                // Rechts am Ende einer Liste oder Reihe spränge sonst hier hinauf.
                .focusProperties { onEnter = { if (requestedFocusDirection == FocusDirection.Right) cancelFocusChange() } }
                .focusGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LogoMark(26.dp, Modifier.padding(end = 14.dp))
            TabRow(
                selectedTabIndex = section.ordinal,
                modifier = Modifier
                    .onFocusChanged { tabsFocused = it.hasFocus }
                    .focusRestorer(tabFocus),
            ) {
                Section.entries.forEach { entry ->
                    key(entry) {
                        Tab(
                            selected = entry == section,
                            onFocus = {
                                if (entry != section) {
                                    pendingReturn = null
                                    toApp = 0
                                    onSectionChange(entry)
                                }
                            },
                            modifier = if (entry == section) Modifier.focusRequester(tabFocus) else Modifier,
                        ) {
                            Text(
                                entry.title,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            // Verschwindet nicht unter dem Fokus, sonst ginge der verloren.
            if (updateAvailable || updateFocused) {
                UpdateButton(
                    onClick = {
                        pendingReturn = null
                        toApp++
                        onSectionChange(Section.Settings)
                    },
                    onFocus = { updateFocused = it },
                    modifier = Modifier.padding(end = 12.dp),
                )
            }
            ProfileButton(profile, onSwitchProfile, Modifier.padding(end = 18.dp))
            Clock()
        }
        if (leaving) {
            Text(
                "Noch einmal Zurück beendet die App",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.background,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 40.dp)
                    .background(MaterialTheme.colorScheme.onBackground, RoundedCornerShape(24.dp))
                    .padding(horizontal = 24.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun UpdateButton(onClick: () -> Unit, onFocus: (Boolean) -> Unit, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    Text(
        "Update",
        style = MaterialTheme.typography.bodyMedium,
        color = if (focused) scheme.background else scheme.primary,
        modifier = modifier
            .onFocusChanged {
                focused = it.isFocused
                onFocus(it.isFocused)
            }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) scheme.onBackground else Color.Transparent, RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun ProfileButton(profile: Profile, onClick: () -> Unit, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .onFocusChanged { focused = it.isFocused }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .background(if (focused) scheme.onBackground else Color.Transparent, RoundedCornerShape(18.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProfileAvatar(profile, 26.dp)
        Text(
            profile.name,
            style = MaterialTheme.typography.bodyMedium,
            color = if (focused) scheme.background else scheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 130.dp),
        )
    }
}

@Composable
private fun Clock() {
    val format = remember { SimpleDateFormat("HH:mm", Locale.GERMANY) }
    val time by produceState("") {
        while (true) {
            val now = System.currentTimeMillis()
            value = format.format(now)
            delay(60_000 - now % 60_000)
        }
    }
    Text(time, style = MaterialTheme.typography.titleMedium)
}
