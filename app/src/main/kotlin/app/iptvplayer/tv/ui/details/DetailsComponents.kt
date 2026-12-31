package app.iptvplayer.tv.ui.details

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.iptvplayer.core.ContentKind
import app.iptvplayer.core.UserDataRepository
import app.iptvplayer.tv.ui.browse.ProgressLine
import app.iptvplayer.tv.ui.browse.ScreenPadding
import kotlinx.coroutines.launch

/** Zusammen mit dem Rand von [app.iptvplayer.tv.ui.browse.Hero] ergibt das den Seitenrand von 40 dp. */
internal val HeroInset = 16.dp
internal val PageStart = HeroInset + ScreenPadding
internal val ButtonsTop = 262.dp

/** Rahmen einer Detailseite. Zurück verlässt sie schon beim ersten Druck. */
@Composable
internal fun DetailsPage(onBack: () -> Unit, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    // Nur ein Zurück, das hier gedrückt wurde, gilt. Sonst zählt das Loslassen aus dem Bildschirm davor mit.
    val backDown = remember { BooleanArray(1) }
    // Greift nur, wenn nichts den Fokus hat.
    BackHandler(onBack = onBack)
    Box(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onKeyEvent {
                if (it.key != Key.Back) return@onKeyEvent false
                if (it.type == KeyEventType.KeyDown) {
                    backDown[0] = true
                } else if (it.type == KeyEventType.KeyUp && backDown[0]) {
                    backDown[0] = false
                    onBack()
                }
                true
            },
    ) {
        content()
        BackButton(onBack, Modifier.padding(start = PageStart - BackInset, top = 24.dp))
    }
}

private val BackInset = 12.dp

/** Die Taste genügt, aber was nach einem Knopf aussieht, muss auch einer sein. */
@Composable
private fun BackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    Text(
        "‹  Zurück",
        style = MaterialTheme.typography.bodyMedium,
        color = if (focused) scheme.background else scheme.onSurfaceVariant,
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .background(if (focused) scheme.onBackground else Color.Transparent, RoundedCornerShape(8.dp))
            .clickable(interactionSource = null, indication = null, onClick = onClick)
            .padding(horizontal = BackInset, vertical = 6.dp),
    )
}

@Composable
internal fun DetailsButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    icon: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier.height(36.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.White.copy(alpha = 0.18f),
            contentColor = scheme.onSurface,
            focusedContainerColor = scheme.onBackground,
            focusedContentColor = scheme.background,
            pressedContainerColor = scheme.onBackground,
            pressedContentColor = scheme.background,
        ),
    ) {
        Row(
            Modifier.fillMaxHeight().padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(text, style = MaterialTheme.typography.titleSmall)
            icon?.invoke()
        }
        if (progress != null) {
            // matchParentSize, damit der Balken den Knopf nicht verbreitert.
            Box(Modifier.matchParentSize()) {
                ProgressLine(
                    progress,
                    3.dp,
                    Modifier.align(Alignment.BottomCenter).padding(start = 6.dp, end = 6.dp, bottom = 2.dp),
                    track = LocalContentColor.current.copy(alpha = 0.18f),
                )
            }
        }
    }
}

/** "Merken" oder "Gemerkt". */
@Composable
internal fun FavoriteButton(userData: UserDataRepository, kind: ContentKind, id: String, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var favorite by remember(kind, id) { mutableStateOf(false) }
    LaunchedEffect(userData, kind, id) { userData.favorites(kind).collect { favorite = id in it } }
    DetailsButton(
        if (favorite) "Gemerkt" else "Merken",
        onClick = {
            // Sofort umschalten: ein zweiter Druck kann vor der Antwort der Datenbank kommen.
            val next = !favorite
            favorite = next
            scope.launch { userData.setFavorite(kind, id, next) }
        },
        modifier = modifier,
        icon = { if (favorite) CheckMark() else PlusMark() },
    )
}

@Composable
internal fun CheckMark(modifier: Modifier = Modifier) {
    val color = LocalContentColor.current
    Canvas(modifier.size(11.dp)) {
        val path = Path().apply {
            moveTo(size.width * 0.06f, size.height * 0.55f)
            lineTo(size.width * 0.38f, size.height * 0.84f)
            lineTo(size.width * 0.94f, size.height * 0.20f)
        }
        drawPath(path, color, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun PlusMark() {
    val color = LocalContentColor.current
    Canvas(Modifier.size(11.dp)) {
        val stroke = 1.6.dp.toPx()
        drawLine(color, Offset(0f, center.y), Offset(size.width, center.y), stroke, StrokeCap.Round)
        drawLine(color, Offset(center.x, 0f), Offset(center.x, size.height), stroke, StrokeCap.Round)
    }
}
