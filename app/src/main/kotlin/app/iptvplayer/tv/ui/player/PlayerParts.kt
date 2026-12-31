package app.iptvplayer.tv.ui.player

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.SubtitleView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.ContentFrame
import androidx.media3.ui.compose.SURFACE_TYPE_SURFACE_VIEW
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.core.playback.FailureKind
import kotlinx.coroutines.delay

/** Spuren und Untertitel des laufenden Players. */
internal class PlayerMedia(player: Player) : Player.Listener {
    var tracks by mutableStateOf(player.currentTracks)
        private set
    var trackParameters by mutableStateOf(player.trackSelectionParameters)
        private set
    var cues by mutableStateOf(emptyList<Cue>())
        private set
    val picture = PictureState(player)

    val audioUnsupported: Boolean
        get() = tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO)

    override fun onTracksChanged(tracks: Tracks) {
        this.tracks = tracks
    }

    override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) {
        trackParameters = parameters
    }

    override fun onVideoSizeChanged(videoSize: VideoSize) = picture.onSize(videoSize)

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = picture.onItem(mediaItem)

    override fun onCues(cueGroup: CueGroup) {
        cues = cueGroup.cues
    }
}

@Composable
internal fun rememberPlayerMedia(player: Player): PlayerMedia {
    val media = remember(player) { PlayerMedia(player) }
    DisposableEffect(media) {
        player.addListener(media)
        onDispose { player.removeListener(media) }
    }
    return media
}

@OptIn(UnstableApi::class)
@Composable
internal fun VideoLayer(
    player: ExoPlayer,
    item: Any,
    media: PlayerMedia,
    preferences: PlayerPreferences,
    subtitles: Modifier = Modifier,
    /** Nur bei Dateien. */
    gate: StartGate? = null,
) {
    val mode = preferences.pictureMode
    val zoom = preferences.zoomPercent
    ContentFrame(
        player = player,
        modifier = Modifier.fillMaxSize(),
        surfaceType = SURFACE_TYPE_SURFACE_VIEW,
        contentScale = remember(mode, zoom, media.picture.aspect, media.picture.area) { media.picture.scale(mode, zoom) },
    )
    MatchScreenRate(player, item, preferences.matchScreenRate, gate)
    WatchPicture(player, media.picture, active = mode == PictureMode.Auto || mode == PictureMode.Zoom)
    AndroidView(
        factory = { SubtitleView(it) },
        update = { it.setCues(media.cues) },
        modifier = subtitles.fillMaxSize(),
    )
}

/** Unaufdringlicher Hinweis, das Bild bleibt frei. */
@Composable
internal fun StatusChip(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .padding(horizontal = 48.dp, vertical = 27.dp)
            .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(20.dp))
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Color.White)
    }
}

internal const val STOPPED_MESSAGE = "Angehalten, eine andere App hat den Ton übernommen. OK: weiter"

/** Hinweis waehrend der Wiederverbindung, sonst null. */
internal fun PlaybackStatus.hint(): String? = when (this) {
    PlaybackStatus.Reconnecting -> "Verbindung wird wiederhergestellt …"
    PlaybackStatus.Offline -> "Keine Netzwerkverbindung. Es geht weiter, sobald sie zurück ist."
    else -> null
}

/** Meldung, wenn nicht weiter versucht wird. */
internal fun PlaybackStatus.Failed.message(live: Boolean): String {
    val text = when (reason) {
        FailureKind.Denied ->
            "Zugriff abgelehnt. Wahrscheinlich ist das Verbindungslimit erreicht oder der Zugang abgelaufen."
        FailureKind.NotFound ->
            if (live) "Dieser Sender ist nicht verfügbar." else "Dieser Titel ist nicht verfügbar."
        FailureKind.Unsupported -> "Dieses Videoformat kann das Gerät nicht abspielen."
        FailureKind.Format -> "Die Datei lässt sich nicht lesen."
        else -> "Wiedergabe nicht möglich."
    }
    return "$text OK zum erneuten Versuch."
}

/** Ein Tonwechsel laesst den Player fuer einen Augenblick "laden". Das soll keine Meldung aufblitzen lassen. */
@Composable
internal fun PlaybackSession.loadingNoticeably(): Boolean {
    var lasting by remember(this) { mutableStateOf(false) }
    LaunchedEffect(this, buffering) {
        lasting = false
        if (buffering) {
            delay(400)
            lasting = true
        }
    }
    return lasting && buffering
}
