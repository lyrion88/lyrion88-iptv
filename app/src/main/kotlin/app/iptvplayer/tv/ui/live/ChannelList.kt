package app.iptvplayer.tv.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.core.Channel
import app.iptvplayer.core.Programme
import app.iptvplayer.core.ProgrammeSource
import app.iptvplayer.tv.ui.browse.ProgressLine
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlin.math.abs

private const val PAGE = 8
private const val ROWS_ABOVE = 3

/**
 * Die ganze Liste ist ein einziges Fokusziel und fuehrt die Auswahl selbst. So bleibt gedrueckt gehaltenes
 * Blaettern auch bei tausenden Sendern gleichmaessig. [selected] wird bei jedem Tastendruck frisch gelesen,
 * sonst gingen Schritte verloren, die schneller kommen als das naechste Bild.
 */
@Composable
fun ChannelList(
    channels: List<Channel>,
    selected: () -> Int,
    onIndexChange: (Int) -> Unit,
    onPlay: (Channel) -> Unit,
    onLongPress: (Channel) -> Unit,
    favorites: Set<String>,
    programmes: ProgrammeSource,
    modifier: Modifier = Modifier,
) {
    // OK wirkt erst beim Loslassen, damit langes Druecken unterscheidbar ist.
    var selectPressed by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val index = selected()
    val state = rememberLazyListState((index - ROWS_ABOVE).coerceAtLeast(0))

    LaunchedEffect(index, channels) {
        val target = (index - ROWS_ABOVE).coerceAtLeast(0)
        if (abs(target - state.firstVisibleItemIndex) > 1) state.scrollToItem(target) else state.animateScrollToItem(target)
    }

    LazyColumn(
        state = state,
        userScrollEnabled = false,
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .onFocusChanged {
                focused = it.isFocused
                if (!it.isFocused) selectPressed = false
            }
            .semantics { channels.getOrNull(index)?.let { contentDescription = "${it.number} ${it.name}" } }
            .onKeyEvent { event ->
                if (channels.isEmpty()) return@onKeyEvent false
                val current = selected()
                val repeat = event.nativeKeyEvent.repeatCount
                if (event.key == Key.DirectionCenter || event.key == Key.Enter) {
                    when {
                        event.type == KeyEventType.KeyUp -> if (selectPressed) {
                            selectPressed = false
                            onPlay(channels[current])
                        }
                        repeat == 0 -> selectPressed = true
                        selectPressed -> {
                            selectPressed = false
                            onLongPress(channels[current])
                        }
                    }
                    return@onKeyEvent true
                }
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val step = when {
                    repeat > 40 -> PAGE
                    repeat > 14 -> 3
                    else -> 1
                }
                val move = when (event.key) {
                    Key.DirectionDown -> step
                    Key.DirectionUp -> {
                        // Oben angekommen verlaesst nur ein neuer Tastendruck die Liste.
                        if (current == 0) return@onKeyEvent repeat > 0
                        -step
                    }
                    Key.MediaFastForward, Key.ChannelDown, Key.PageDown -> PAGE
                    Key.MediaRewind, Key.ChannelUp, Key.PageUp -> -PAGE
                    Key.Menu -> {
                        if (repeat == 0) onLongPress(channels[current])
                        return@onKeyEvent true
                    }
                    else -> return@onKeyEvent false
                }
                onIndexChange((current + move).coerceIn(channels.indices))
                true
            }
            // Eine leere Liste zeigt keinen Fokus. Wer schon drin ist, bleibt, bis sie wieder gefuellt ist.
            .focusProperties { canFocus = channels.isNotEmpty() || focused }
            .focusable(),
    ) {
        itemsIndexed(channels, key = { _, it -> it.id }) { i, channel ->
            ChannelRow(
                channel,
                selected = i == index,
                focused = focused && i == index,
                favorite = channel.id in favorites,
                programmes = programmes,
            )
        }
    }
}

@Composable
private fun ChannelRow(
    channel: Channel,
    selected: Boolean,
    focused: Boolean,
    favorite: Boolean,
    programmes: ProgrammeSource,
) {
    val scheme = MaterialTheme.colorScheme
    val current by produceState<Programme?>(null, channel.id, programmes) {
        // Zeilen, die nur durchlaufen, laden nichts.
        delay(80)
        while (true) {
            val now = System.currentTimeMillis()
            value = programmes.load(channel.id, now, now + 1).firstOrNull()
            delay(((value?.endMs ?: 0) - now).coerceIn(60_000L, 600_000L))
        }
    }
    val background = when {
        focused -> scheme.onBackground
        selected -> scheme.surfaceVariant
        else -> scheme.surface
    }
    val strong = if (focused) scheme.background else scheme.onSurface
    val weak = if (focused) scheme.background.copy(alpha = 0.7f) else scheme.onSurfaceVariant

    Row(
        Modifier.fillMaxWidth().height(42.dp).background(background, RoundedCornerShape(8.dp)).padding(end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            channel.number.toString(),
            style = MaterialTheme.typography.bodySmall,
            color = weak,
            modifier = Modifier.width(52.dp).padding(start = 12.dp),
        )
        LogoTile(channel, Modifier.size(42.dp, 28.dp))
        Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    channel.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = strong,
                    maxLines = 1,
                )
                if (favorite) Text("★", style = MaterialTheme.typography.bodySmall, color = weak)
                Text(
                    current?.title.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = weak,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            current?.let { ProgressLine(it.progressNow(), 2.dp, track = weak.copy(alpha = 0.25f)) }
        }
    }
}

/** "DE: " oder "DE | " vor dem eigentlichen Namen. */
private val countryPrefix = Regex("^[A-Z]{2,3} ?[:|] ?")

/** Logo des Anbieters, darunter ein Kuerzel, solange oder falls es keins gibt. */
@Composable
internal fun LogoTile(channel: Channel, modifier: Modifier = Modifier, tinted: Boolean = true) {
    var loaded by remember(channel.logoUrl) { mutableStateOf(false) }
    val tint = remember(channel.name) {
        Color.hsv(channel.name.substringBefore(' ').hashCode().mod(12) * 30f, 0.45f, 0.38f)
    }
    val background = if (!tinted) Color.Transparent else if (loaded) Color.White.copy(alpha = 0.08f) else tint
    Box(modifier.background(background, RoundedCornerShape(5.dp)), contentAlignment = Alignment.Center) {
        if (!loaded) {
            Text(
                channel.name.replace(countryPrefix, "").filter { it.isLetter() }.take(3).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White,
            )
        }
        if (channel.logoUrl != null) {
            AsyncImage(
                model = channel.logoUrl,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                onSuccess = { loaded = true },
                modifier = Modifier.fillMaxSize().padding(2.dp),
            )
        }
    }
}

internal fun Programme.progressNow(): Float =
    (System.currentTimeMillis() - startMs).toFloat() / (endMs - startMs)
