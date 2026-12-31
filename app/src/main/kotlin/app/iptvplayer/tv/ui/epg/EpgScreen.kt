package app.iptvplayer.tv.ui.epg

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.core.Channel
import app.iptvplayer.core.ProgrammeSource
import app.iptvplayer.core.epg.MINUTE_MS
import app.iptvplayer.core.epg.guideBounds
import app.iptvplayer.core.epg.segmentAt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private const val SPAN_MS = 150 * MINUTE_MS
private const val LOAD_MARGIN_ROWS = 3
private const val LOGO_DELAY_MS = 120L

@Composable
fun EpgScreen(
    channels: List<Channel>,
    programmes: ProgrammeSource,
    initialChannelId: String?,
    onChannelSelected: (Channel) -> Unit,
    onMenu: () -> Unit,
    focus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    if (channels.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Keine Sender vorhanden.") }
        return
    }
    val scope = rememberCoroutineScope()
    // Bei anderer Kategorie oder frischer Senderliste bleibt der Sender gewaehlt, wenn es ihn dort gibt.
    val previous = remember { arrayOfNulls<GuideState>(1) }
    val state = remember(channels) {
        val now = System.currentTimeMillis()
        val wanted = previous[0]?.channel?.id ?: initialChannelId
        val initialRow = channels.indexOfFirst { it.id == wanted }.coerceAtLeast(0)
        GuideState(channels, guideBounds(now, SPAN_MS), now, initialRow).also { previous[0] = it }
    }
    val cache = remember(state, programmes) { ProgrammeCache(programmes, state.bounds, scope) }
    val format = remember { EpgFormat() }
    val selection = remember(state, cache) {
        derivedStateOf {
            val channel = state.channel
            val position = state.position
            val segment = cache.row(channel.id, position.viewStartMs)?.segmentAt(position.anchorMs)
            Selection(channel, segment, state.nowMs)
        }
    }

    LaunchedEffect(state) {
        while (true) {
            state.nowMs = System.currentTimeMillis()
            delay(15_000)
        }
    }
    LaunchedEffect(state, cache) {
        snapshotFlow { Triple(state.firstRow, state.selectedRow, cache.wantedBlocks(state.position.viewStartMs)) }
            .distinctUntilChanged()
            .collect { (first, selected, range) ->
                val from = (first - LOAD_MARGIN_ROWS).coerceAtLeast(0)
                val to = (first + VISIBLE_ROWS + LOAD_MARGIN_ROWS).coerceAtMost(channels.lastIndex)
                // Gewaehlte und sichtbare Zeilen zuerst.
                val rows = (from..to).sortedBy { if (it == selected) -1 else if (it in first until first + VISIBLE_ROWS) 0 else 1 }
                cache.request(rows.map { channels[it].id }, range)
            }
    }
    LaunchedEffect(Unit) { if (initialChannelId != null) focus.requestFocus() }

    Column(modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, bottom = 16.dp)) {
        EpgDetail(selection, format, Modifier.fillMaxWidth().height(100.dp))
        EpgGrid(
            state,
            cache,
            format,
            selection,
            focus,
            onChannelSelected,
            onMenu,
            Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp),
        )
    }
}

@Composable
private fun EpgGrid(
    state: GuideState,
    cache: ProgrammeCache,
    format: EpgFormat,
    selection: State<Selection>,
    focus: FocusRequester,
    onChannelSelected: (Channel) -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val colors = MaterialTheme.colorScheme
    val titleStyle = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium)
    val labelStyle = MaterialTheme.typography.labelLarge
    val nameStyle = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium)
    val context = LocalContext.current
    val logos = remember { LogoCache(context) }
    val renderer = remember(state, cache, measurer, colors, titleStyle, labelStyle) {
        GridRenderer(state, cache, format, logos, measurer, colors, titleStyle, labelStyle, nameStyle)
    }
    LaunchedEffect(state) {
        // Nur, wo man stehen bleibt: beim schnellen Blaettern laedt nichts.
        snapshotFlow { state.firstRow }.collectLatest { first ->
            delay(LOGO_DELAY_MS)
            logos.load(state.channels.subList(first, (first + VISIBLE_ROWS + 1).coerceAtMost(state.channels.size)))
        }
    }

    // Die Zeit wird in Minuten ab Fensterbeginn animiert, Millisekunden passen nicht in Float.
    fun minutes(timeMs: Long) = ((timeMs - state.bounds.startMs) / MINUTE_MS).toFloat()
    val scroll = remember(state) { Follower(state.firstRow.toFloat()) }
    val pan = remember(state) { Follower(minutes(state.position.viewStartMs)) }
    LaunchedEffect(state) {
        launch { scroll.follow(maxLag = 2f) { state.firstRow.toFloat() } }
        launch { pan.follow(maxLag = (SPAN_MS / MINUTE_MS).toFloat()) { minutes(state.position.viewStartMs) } }
    }

    // OK wirkt erst beim Loslassen, damit der Player kein verirrtes Ereignis bekommt.
    var selectPressed by remember { mutableStateOf(false) }

    // Der Fokus meldet sich nur, wenn er sich aendert, nicht bei einem neuen Zustand fuer dasselbe Raster.
    var focused by remember { mutableStateOf(false) }
    val nowFocused = focused
    SideEffect { state.focused = nowFocused }

    fun onKey(event: KeyEvent): Boolean {
        val down = event.type == KeyEventType.KeyDown
        val repeated = event.nativeKeyEvent.repeatCount > 0
        when (event.key) {
            Key.DirectionUp -> {
                if (!down) return false
                // Am ersten Sender geht es zur Navigation, aber nicht durch bloßes Festhalten.
                return state.moveRows(-1) || repeated
            }
            Key.DirectionDown -> if (down) state.moveRows(1)
            Key.DirectionLeft -> if (down) state.moveTime(cache, forward = false)
            Key.DirectionRight -> if (down) state.moveTime(cache, forward = true)
            Key.Menu -> if (down && !repeated) onMenu()
            Key.MediaRewind -> if (down) state.jump(-1)
            Key.MediaFastForward -> if (down) state.jump(1)
            Key.MediaPlayPause, Key.MediaPlay -> if (down) state.jumpToNow()
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                if (down) {
                    if (!repeated) selectPressed = true
                } else if (selectPressed) {
                    selectPressed = false
                    onChannelSelected(state.channel)
                }
            }
            else -> return false
        }
        return true
    }

    val current by selection
    val description = "Programmübersicht. Sender ${current.channel.number} ${current.channel.name}. " +
        "${current.title()}. ${current.timeRange(format)}"

    Canvas(
        modifier
            .semantics { contentDescription = description }
            .onKeyEvent(::onKey)
            .focusRequester(focus)
            .onFocusChanged {
                focused = it.isFocused
                if (!it.isFocused) selectPressed = false
            }
            .focusable()
            .graphicsLayer(),
    ) {
        val viewStart = state.bounds.startMs + (pan.value.toDouble() * MINUTE_MS).toLong()
        with(renderer) { drawGrid(scroll.value, viewStart) }
    }
}
