package app.iptvplayer.tv.ui.player

import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.SubtitleView
import androidx.media3.ui.compose.modifiers.resizeWithContentScale
import androidx.media3.ui.compose.state.rememberPresentationState
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.core.Channel
import app.iptvplayer.core.playback.FailureKind

/** Ein Bild: seine Wiedergabe und die Liste, in der es umschaltet. */
internal class Pane(val id: Int, val session: PlaybackSession, val playlist: List<Channel>, startIndex: Int) {
    var index by mutableIntStateOf(startIndex)
    val channel: Channel get() = playlist[index]

    /** Nur im geteilten Bild, dort muss die Balkensuche die eigene Flaeche treffen. */
    var surface by mutableStateOf<SurfaceView?>(null)
}

/**
 * Ein Bild in einem Teil des Fernsehers. [crop] erlaubt das eingestellte Bildformat, das ueber den Rand
 * hinausragen kann: nur, wenn es den Fernseher fuellt. [marked]: beide sind zu sehen, dann zeigen Symbol und
 * Rahmen, welches den Ton hat.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun PaneView(
    pane: Pane,
    media: PlayerMedia,
    preferences: PlayerPreferences,
    crop: Boolean,
    active: Boolean,
    marked: Boolean,
    framed: Boolean,
    modifier: Modifier = Modifier,
) {
    val session = pane.session
    val player = session.player
    val mode = preferences.pictureMode
    val zoom = preferences.zoomPercent
    val scale = when {
        crop -> remember(mode, zoom, media.picture.aspect, media.picture.area) { media.picture.scale(mode, zoom) }
        mode == PictureMode.Wide -> ContentScale.FillBounds
        else -> ContentScale.Fit
    }
    Box(modifier.background(Color.Black).clipToBounds(), contentAlignment = Alignment.Center) {
        val presentation = rememberPresentationState(player)
        PaneSurface(pane, player, Modifier.resizeWithContentScale(scale, presentation.videoSizeDp))
        if (presentation.coverSurface) Box(Modifier.fillMaxSize().background(Color.Black))
        if (crop) {
            WatchPicture(
                player,
                media.picture,
                active = mode == PictureMode.Auto || mode == PictureMode.Zoom,
                ownSurface = { pane.surface },
            )
        }
        if (active) {
            AndroidView(
                factory = { SubtitleView(it) },
                update = { it.setCues(media.cues) },
                modifier = Modifier.fillMaxSize(),
            )
        }

        val status = session.status
        val message = when {
            status is PlaybackStatus.Failed -> status.paneMessage(session.probing)
            status != PlaybackStatus.Ok -> status.hint()
            session.paused -> STOPPED_MESSAGE
            session.loadingNoticeably() -> "Lädt …"
            media.audioUnsupported && active -> "Tonformat wird von diesem Gerät nicht unterstützt."
            else -> null
        }
        message?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(12.dp).background(Color.Black.copy(alpha = 0.75f)).padding(8.dp),
            )
        }
        // Oben links, dort liegt die Senderinfo nicht darueber.
        Row(
            Modifier.align(Alignment.TopStart).padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (active && marked) SpeakerMark()
            if (framed) {
                Text(
                    "${pane.channel.number}  ${pane.channel.name}",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.7f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        if (framed && marked && active) Box(Modifier.fillMaxSize().border(4.dp, Color.White))
    }
}

/** Kennzeichnet das Bild mit dem Ton und bleibt auch ohne Rahmen stehen. */
@Composable
private fun SpeakerMark() {
    Canvas(
        Modifier
            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
            .padding(4.dp)
            .size(14.dp),
    ) {
        val u = size.width / 14f
        val cone = Path().apply {
            moveTo(u, 5 * u)
            lineTo(4 * u, 5 * u)
            lineTo(7.5f * u, 2 * u)
            lineTo(7.5f * u, 12 * u)
            lineTo(4 * u, 9 * u)
            lineTo(u, 9 * u)
            close()
        }
        drawPath(cone, Color.White)
        for (radius in listOf(2.5f, 5f)) {
            drawArc(
                Color.White,
                startAngle = -50f,
                sweepAngle = 100f,
                useCenter = false,
                topLeft = Offset((8 - radius) * u, (7 - radius) * u),
                size = Size(2 * radius * u, 2 * radius * u),
                style = Stroke(1.3f * u, cap = StrokeCap.Round),
            )
        }
    }
}

@Composable
private fun PaneSurface(pane: Pane, player: Player, modifier: Modifier) {
    var view by remember { mutableStateOf<SurfaceView?>(null) }
    AndroidView(
        factory = { context ->
            SurfaceView(context).also {
                view = it
                pane.surface = it
            }
        },
        modifier = modifier,
    )
    val shown = view ?: return
    DisposableEffect(shown, player) {
        player.setVideoSurfaceView(shown)
        onDispose { player.clearVideoSurfaceView(shown) }
    }
}

private fun PlaybackStatus.Failed.paneMessage(second: Boolean): String = when {
    !second -> message(live = true)
    reason == FailureKind.Denied ->
        "Der Anbieter lehnt den zweiten Stream ab, wahrscheinlich ist das Verbindungslimit erreicht. " +
            "OK zum erneuten Versuch."

    reason == FailureKind.Decoder || reason == FailureKind.Unsupported ->
        "Dieses Gerät kann das zweite Bild nicht zusätzlich dekodieren. OK zum erneuten Versuch."

    else -> message(live = true)
}
