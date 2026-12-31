package app.iptvplayer.tv.ui.details

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.core.ContentKind
import app.iptvplayer.core.Movie
import app.iptvplayer.core.MovieDetails
import app.iptvplayer.core.ProviderException
import app.iptvplayer.core.UserDataRepository
import app.iptvplayer.core.WatchKind
import app.iptvplayer.data.user.WatchProgress
import app.iptvplayer.tv.ui.browse.BrowseItem
import app.iptvplayer.tv.ui.browse.Hero
import kotlinx.coroutines.launch

/**
 * Detailseite eines Films. Titel und Cover aus [movie] stehen sofort da, abspielen geht auch ohne Details.
 *
 * Zum Abspielen nimmt der Aufrufer die Seite aus der Komposition; kommt sie zurück, liest sie den Fortschritt
 * neu und legt den Fokus auf den Hauptknopf.
 */
@Composable
fun MovieDetailsScreen(
    movie: Movie,
    loadDetails: suspend (movieId: String) -> MovieDetails,
    userData: UserDataRepository,
    onPlayMovie: (MovieDetails, startPositionMs: Long) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val load by rememberUpdatedState(loadDetails)
    val scope = rememberCoroutineScope()
    val mainFocus = remember { FocusRequester() }
    var attempt by remember { mutableIntStateOf(0) }
    var details by remember(movie.id) { mutableStateOf<MovieDetails?>(null) }
    var error by remember(movie.id) { mutableStateOf<ProviderException?>(null) }
    var position by remember(movie.id) { mutableLongStateOf(0L) }
    var savedDuration by remember(movie.id) { mutableLongStateOf(0L) }
    var starting by remember { mutableStateOf(false) }

    LaunchedEffect(movie.id, attempt) {
        try {
            details = load(movie.id)
        } catch (e: ProviderException) {
            error = e
        }
    }
    LaunchedEffect(movie.id, userData) {
        // Der Verlauf meldet jedes Speichern, auch wenn die Seite unter dem Player stehen bleibt.
        userData.history.collect { history ->
            position = userData.position(WatchKind.Movie, movie.id)
            savedDuration = history.firstOrNull { it.kind == WatchKind.Movie && it.id == movie.id }?.durationMs ?: 0
        }
    }
    LaunchedEffect(movie.id) {
        withFrameNanos { }
        mainFocus.requestFocus()
    }

    fun play(fromStart: Boolean) {
        if (starting) return
        starting = true
        scope.launch {
            try {
                // Frisch gelesen, sonst würde ein schnelles OK die gemerkte Stelle übergehen.
                val start = if (fromStart) 0L else userData.position(WatchKind.Movie, movie.id)
                onPlayMovie(details ?: MovieDetails(movie, "", null, null, "", "", ""), start)
            } finally {
                starting = false
            }
        }
    }

    val info = details
    DetailsPage(onBack, modifier) {
        Hero(
            BrowseItem(
                id = movie.id,
                title = movie.title,
                meta = movieMeta(movie.year, info?.durationMs, info?.genre.orEmpty(), movie.rating),
                description = info?.description.orEmpty(),
                image = movie.posterUrl,
                backdrop = info?.backdropUrl,
            ),
            startInset = HeroInset,
        )
        Column(
            Modifier.padding(start = PageStart, top = ButtonsTop),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DetailsButton(
                    if (position > 0) "Fortsetzen ab ${formatTimecode(position)}" else "▶  Abspielen",
                    onClick = { play(fromStart = false) },
                    modifier = Modifier.focusRequester(mainFocus),
                    progress = WatchProgress.fraction(position, info?.durationMs ?: savedDuration),
                )
                if (position > 0) DetailsButton("Von vorn", onClick = { play(fromStart = true) })
                FavoriteButton(userData, ContentKind.Movie, movie.id)
                if (error != null) {
                    DetailsButton(
                        "Erneut versuchen",
                        onClick = {
                            // Der Knopf verschwindet gleich, der Fokus muss vorher weg.
                            mainFocus.requestFocus()
                            error = null
                            attempt++
                        },
                    )
                }
            }
            val failure = error
            if (failure != null) {
                Note(errorText(failure))
            } else if (info == null) {
                Note("Lädt …")
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (info.director.isNotBlank()) Note("Regie: ${info.director}")
                    if (info.cast.isNotBlank()) Note("Mit: ${info.cast}")
                }
            }
        }
    }
}

@Composable
internal fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.width(390.dp),
    )
}
