package app.iptvplayer.tv.ui.player

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.core.WatchKind
import app.iptvplayer.core.playback.SCAN_SPEEDS
import app.iptvplayer.core.playback.SeekState
import app.iptvplayer.core.playback.formatClock
import app.iptvplayer.core.playback.nextEpisodeCountdown
import app.iptvplayer.core.playback.scanPress
import app.iptvplayer.core.playback.scanStep
import app.iptvplayer.core.playback.seekPress
import app.iptvplayer.data.user.WatchProgress
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlin.math.abs

private const val CONTROLS_MS = 4_000L

/** Mit offener Knopfleiste braucht man laenger zum Lesen und Waehlen. */
private const val BAR_MS = 8_000L

/** So hoch reicht die Zeitleiste, Untertitel ruecken darueber. */
private val CONTROLS_HEIGHT = 132.dp

private const val PROGRESS_MS = 10_000L
private const val TICK_MS = 250L
private const val STEP_MS = 10_000L

/** So oft rueckt die Stelle beim Spulen weiter. */
private const val SCAN_TICK_MS = 100L

/** Pause nach dem Loslassen, in der weitere Druecke noch zur selben Geste zaehlen. */
private const val SEEK_APPLY_MS = 600L

/** Falls das Loslassen nie ankommt. Laenger als die Pause bis zur ersten Tastenwiederholung. */
private const val SEEK_LOST_KEY_MS = 1_500L

/** Ein Film oder eine Folge. [url] enthaelt Zugangsdaten. */
data class VodItem(
    val kind: WatchKind,
    val id: String,
    val title: String,
    val subtitle: String = "",
    val url: String,
    val imageUrl: String? = null,
    val parentId: String? = null,
    val startPositionMs: Long = 0,
) {
    override fun toString() = "VodItem($kind, $id)"
}

/** Die Knoepfe unter der Zeitleiste, von links nach rechts. */
private enum class BarAction(val title: String) {
    Restart("Von vorn"),
    Previous("‹ Vorige Folge"),
    PlayPause("Pause"),
    Next("Nächste Folge ›"),
    Options("Ton, Untertitel, Bild"),
}

/** Meldet die Stelle eines Titels. Behaelt dessen Empfaenger, auch wenn schon der naechste laeuft. */
private class Progress(private val session: PlaybackSession) {
    var sink: (Long, Long) -> Unit = { _, _ -> }
    private var last = -1L
    private var finished = false
    private val reported = HashSet<Long>()

    /** Von vorn gewuenscht: dann gilt auch der Anfang als Stelle. */
    var restarted = false

    fun save() {
        val duration = session.durationMs
        val reached = session.positionMs.coerceAtLeast(0)
        // Manche Dateien nennen nie eine Laenge. Eine 0 ohne Laenge heisst dagegen, dass noch nichts lief, und
        // wuerde die gemerkte Stelle ueberschreiben.
        if (finished || duration <= 0 && reached == 0L) return
        // Beim Durchblaettern der Folgen soll ein kurzer Blick nicht loeschen, was schon gesehen ist.
        if (last < 0 && !restarted && !WatchProgress.isStarted(reached)) return
        val position = if (duration > 0) reached.coerceAtMost(duration) else reached
        if (position != last) {
            last = position
            reported += position
            sink(position, duration)
        }
    }

    fun isOwn(position: Long) = position in reported

    /** Springt dorthin, wo ein anderes Geraet aufgehoert hat. Die Stelle ist schon gespeichert. */
    fun moveTo(position: Long) {
        last = position
        session.seekTo(position)
    }

    fun finish() {
        val duration = if (session.durationMs > 0) session.durationMs else session.positionMs
        if (finished || duration <= 0) return
        finished = true
        sink(duration, duration)
    }
}

/**
 * [previous] und [next] sind die Nachbarfolgen, [onSwitch] bekommt eine davon. Am Ende geht es von selbst zu
 * [next]. [onProgress] kommt etwa alle 10 s, beim Anhalten, beim Verlassen und am Ende (dann Stelle gleich Laenge).
 * Er gilt immer fuer das [item], mit dem er uebergeben wurde. Nach [onSwitch] soll der Aufrufer [item]
 * austauschen.
 *
 * [savedPosition] ist die gespeicherte Stelle des [item]. Aendert ein anderes Geraet sie, waehrend hier angehalten ist,
 * geht es dort weiter.
 */
@Composable
fun VodPlayerScreen(
    item: VodItem,
    preferences: PlayerPreferences,
    onProgress: (positionMs: Long, durationMs: Long) -> Unit,
    onExit: () -> Unit,
    previous: VodItem? = null,
    next: VodItem? = null,
    onSwitch: (VodItem) -> Unit = {},
    savedPosition: Flow<Long> = emptyFlow(),
    userAgent: String = DEFAULT_USER_AGENT,
) {
    val session = rememberPlaybackSession(live = false, userAgent = userAgent)
    val media = rememberPlayerMedia(session.player)
    val progress = remember(item.kind, item.id) { Progress(session) }
    progress.sink = onProgress
    val upNext = next.takeIf { item.kind == WatchKind.Episode }

    var position by remember(progress) { mutableLongStateOf(item.startPositionMs) }
    var seek by remember(progress) { mutableStateOf<SeekState?>(null) }
    // Beim Spulen steht das Bild, danach laeuft es nur weiter, wenn es vorher lief.
    var resumeAfterScan by remember(progress) { mutableStateOf(false) }
    var nextCancelled by remember(progress) { mutableStateOf(false) }
    var optionsOpen by remember { mutableStateOf(false) }
    // Der gewaehlte Knopf, null bei geschlossener Leiste. Er bleibt beim Wechsel der Folge, zum Weiterblaettern.
    var bar by remember { mutableStateOf<BarAction?>(null) }
    var controlsVisible by remember(progress) { mutableStateOf(true) }
    var controlsTrigger by remember { mutableIntStateOf(0) }
    val pressed = remember { HashSet<Key>() }
    val focus = remember { FocusRequester() }
    val status = session.status
    val loading = status == PlaybackStatus.Ok && session.buffering

    fun countdown() =
        if (upNext == null || nextCancelled || session.status != PlaybackStatus.Ok) {
            null
        } else {
            nextEpisodeCountdown(position, session.durationMs)
        }

    DisposableEffect(progress) {
        session.open(item.url, item.startPositionMs)
        session.player.resetTracksFor(preferences)
        session.player.setPlaybackSpeed(preferences.playbackSpeed)
        onDispose { progress.save() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        seek = null
        resumeAfterScan = false
        controlsVisible = true
        progress.save()
    }

    LaunchedEffect(progress) {
        var played = 0L
        while (true) {
            delay(TICK_MS)
            position = session.positionMs
            // Zurueckgespult: der Countdown darf beim naechsten Mal wieder erscheinen.
            if (nextEpisodeCountdown(position, session.durationMs) == null) nextCancelled = false
            if (session.status == PlaybackStatus.Ok && !session.paused && !session.buffering) {
                played += TICK_MS
                if (played >= PROGRESS_MS) {
                    played = 0
                    progress.save()
                }
            }
        }
    }
    LaunchedEffect(progress, session.paused) {
        if (session.paused) {
            progress.save()
            controlsVisible = true
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var elsewhere by remember(progress) { mutableStateOf<Long?>(null) }
    LaunchedEffect(progress) {
        // Der erste Wert ist der Stand beim Oeffnen, und den kennt startPositionMs schon.
        savedPosition.distinctUntilChanged().drop(1).collect {
            val watching = (!session.paused || seek != null) && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (!watching && !progress.isOwn(it)) elsewhere = it
        }
    }
    LaunchedEffect(elsewhere, session.paused) {
        val target = elsewhere ?: return@LaunchedEffect
        if (!session.paused) return@LaunchedEffect
        elsewhere = null
        seek = null
        progress.moveTo(target)
        position = target
        controlsVisible = true
    }

    val exit by rememberUpdatedState(onExit)
    val playNext by rememberUpdatedState(onSwitch)
    LaunchedEffect(session.ended) {
        if (!session.ended) return@LaunchedEffect
        progress.finish()
        if (upNext != null && !nextCancelled) playNext(upNext) else exit()
    }

    LaunchedEffect(progress, controlsTrigger, session.paused, seek == null, loading, bar == null) {
        if (session.paused || seek != null || loading) return@LaunchedEffect
        delay(if (bar == null) CONTROLS_MS else BAR_MS)
        controlsVisible = false
        bar = null
    }
    LaunchedEffect(session.player, media.tracks) { session.player.preferAudioByLabel(media.tracks, preferences) }
    LaunchedEffect(status) { if (status is PlaybackStatus.Failed) optionsOpen = false }
    LaunchedEffect(optionsOpen) { if (!optionsOpen) focus.requestFocus() }

    fun showControls() {
        controlsVisible = true
        controlsTrigger++
    }

    fun endSeek() {
        seek = null
        if (resumeAfterScan) session.setPlaying(true)
        resumeAfterScan = false
    }

    fun applySeek() {
        val target = seek?.targetMs ?: return
        session.seekTo(target)
        position = target
        endSeek()
        showControls()
    }

    LaunchedEffect(seek) {
        val current = seek ?: return@LaunchedEffect
        if (current.scan != 0) {
            delay(SCAN_TICK_MS)
            val moved = scanStep(seek ?: return@LaunchedEffect, session.durationMs, SystemClock.uptimeMillis())
            seek = moved
            if (moved.scan < 0 && moved.targetMs == 0L) applySeek()
            return@LaunchedEffect
        }
        delay(if (current.released) SEEK_APPLY_MS else SEEK_LOST_KEY_MS)
        applySeek()
    }

    fun step(direction: Int, repeat: Boolean) {
        if (session.status is PlaybackStatus.Failed) return
        seek = seekPress(
            seek,
            session.positionMs,
            session.durationMs,
            STEP_MS,
            direction,
            repeat,
            SystemClock.uptimeMillis(),
        ) ?: return
        showControls()
    }

    fun scan(direction: Int, repeat: Boolean) {
        if (session.status is PlaybackStatus.Failed) return
        seek = scanPress(
            seek,
            session.positionMs,
            session.durationMs,
            direction,
            repeat,
            SystemClock.uptimeMillis(),
        ) ?: return
        if (!session.paused) {
            resumeAfterScan = true
            session.setPlaying(false)
        }
        bar = null
        optionsOpen = false
        showControls()
    }

    fun setPlaying(playing: Boolean) {
        applySeek()
        session.setPlaying(playing)
        showControls()
    }

    fun available(action: BarAction) = when (action) {
        BarAction.Previous -> previous != null
        BarAction.Next -> next != null
        BarAction.Options -> session.status == PlaybackStatus.Ok
        else -> true
    }

    /** Fehlt der gewaehlte Knopf bei der neuen Folge, gilt der mittlere. */
    fun chosen() = bar?.let { if (available(it)) it else BarAction.PlayPause }

    fun moveBar(direction: Int) {
        val actions = BarAction.entries.filter(::available)
        bar = actions[(actions.indexOf(chosen()) + direction).coerceIn(actions.indices)]
        showControls()
    }

    fun restart() {
        seek = null
        progress.restarted = true
        session.seekTo(0)
        position = 0
        if (session.status is PlaybackStatus.Failed) session.retry() else session.setPlaying(true)
        showControls()
    }

    fun switchTo(target: VodItem?) {
        if (target == null) return
        seek = null
        onSwitch(target)
    }

    fun run(action: BarAction) {
        when (action) {
            BarAction.Restart -> restart()
            BarAction.Previous -> switchTo(previous)
            BarAction.Next -> switchTo(next)
            BarAction.PlayPause ->
                if (session.status is PlaybackStatus.Failed) session.retry() else setPlaying(session.paused)
            BarAction.Options -> {
                bar = null
                optionsOpen = true
            }
        }
    }

    fun ok() {
        val action = chosen()
        when {
            action != null -> run(action)
            session.status is PlaybackStatus.Failed -> session.retry()
            seek != null -> applySeek()
            countdown() != null -> {
                progress.finish()
                upNext?.let(onSwitch)
            }

            else -> setPlaying(session.paused)
        }
    }

    fun back() {
        when {
            optionsOpen -> optionsOpen = false
            seek != null -> endSeek()
            bar != null -> bar = null
            countdown() != null -> nextCancelled = true
            controlsVisible && session.status !is PlaybackStatus.Failed -> controlsVisible = false
            else -> onExit()
        }
    }
    BackHandler { back() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onKeyEvent { event ->
                val key = event.key
                val confirm = key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter
                val seekKey = key == Key.DirectionLeft || key == Key.DirectionRight ||
                    key == Key.MediaRewind || key == Key.MediaFastForward
                val repeat = event.nativeKeyEvent.repeatCount > 0
                if (event.type == KeyEventType.KeyUp) {
                    if (seekKey && seek != null) {
                        seek = seek?.copy(released = true)
                        return@onKeyEvent true
                    }
                    if (!pressed.remove(key)) return@onKeyEvent false
                    if (key == Key.Back) back() else ok()
                    return@onKeyEvent true
                }
                if (key == Key.Back || confirm && !optionsOpen) {
                    if (!repeat) pressed.add(key)
                    return@onKeyEvent true
                }
                when (key) {
                    Key.Menu -> if (!repeat) {
                        applySeek()
                        bar = null
                        optionsOpen = !optionsOpen
                    }

                    Key.MediaPlayPause -> if (!repeat) setPlaying(session.paused)
                    Key.MediaPlay -> setPlaying(true)
                    Key.MediaPause -> setPlaying(false)
                    Key.MediaNext -> if (!repeat) switchTo(next)
                    Key.MediaPrevious -> if (!repeat) switchTo(previous)
                    Key.MediaRewind -> scan(-1, repeat)
                    Key.MediaFastForward -> scan(1, repeat)
                    else -> {
                        if (optionsOpen) return@onKeyEvent false
                        when (key) {
                            Key.DirectionLeft ->
                                if (bar != null) moveBar(-1) else step(-1, repeat)
                            Key.DirectionRight ->
                                if (bar != null) moveBar(1) else step(1, repeat)
                            Key.DirectionDown -> if (!repeat) {
                                applySeek()
                                if (bar == null) bar = BarAction.PlayPause
                                showControls()
                            }
                            Key.DirectionUp -> if (!repeat) {
                                if (bar != null) {
                                    bar = null
                                    showControls()
                                } else if (session.status == PlaybackStatus.Ok) {
                                    applySeek()
                                    optionsOpen = true
                                }
                            }

                            else -> return@onKeyEvent false
                        }
                    }
                }
                true
            }
            .focusRequester(focus)
            .focusable(),
    ) {
        // Angehalten darf der Bildschirmschoner kommen.
        if (!session.paused || seek != null) Box(Modifier.keepScreenOn())
        val countdown = countdown()
        val showControls = !optionsOpen && (controlsVisible || seek != null)
        VideoLayer(
            session.player,
            item.id,
            media,
            preferences,
            Modifier.padding(
                bottom = if (showControls) CONTROLS_HEIGHT else 0.dp,
                end = if (optionsOpen) OptionsWidth else 0.dp,
            ),
            session.startGate,
        )
        if (showControls) {
            TitleBar(item, Modifier.align(Alignment.TopStart))
            Timeline(position, session.durationMs, seek, Modifier.align(Alignment.BottomStart)) {
                val actions = BarAction.entries.filter {
                    item.kind == WatchKind.Episode || it != BarAction.Previous && it != BarAction.Next
                }
                ButtonBar(actions, chosen(), session.paused || status is PlaybackStatus.Failed, ::available)
            }
        }

        when {
            status is PlaybackStatus.Failed -> CenterText(status.message(live = false))
            loading -> CenterText("Lädt …")
            session.paused && seek == null && !optionsOpen && status == PlaybackStatus.Ok -> PauseSign()
        }
        status.hint()?.let { StatusChip(it, Modifier.align(Alignment.TopEnd)) }
        if (media.audioUnsupported && showControls) {
            StatusChip("Tonformat wird von diesem Gerät nicht unterstützt.", Modifier.align(Alignment.TopEnd))
        }

        if (countdown != null && upNext != null && !optionsOpen) {
            NextCard(
                upNext,
                countdown,
                Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = CONTROLS_HEIGHT + 12.dp),
            )
        }

        if (optionsOpen) {
            val player = session.player
            OptionsPanel(
                steady(
                    remember(
                        player, media.tracks, media.trackParameters,
                        preferences.pictureMode, preferences.zoomPercent, media.picture.aspect, media.picture.area,
                        preferences.playbackSpeed,
                    ) {
                        buildOptions(player, media.tracks, preferences, media.picture, withSpeed = true)
                    },
                    current = status == PlaybackStatus.Ok && !media.tracks.isEmpty,
                ) + audioGroups(LocalContext.current, player, media.tracks, session.audioRoute),
                Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

@Composable
private fun TitleBar(item: VodItem, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.85f), Color.Transparent)))
            .padding(start = 48.dp, end = 48.dp, top = 32.dp, bottom = 56.dp),
    ) {
        Text(
            item.title,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (item.subtitle.isNotEmpty()) {
            Text(
                item.subtitle,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Timeline(
    positionMs: Long,
    durationMs: Long,
    seek: SeekState?,
    modifier: Modifier = Modifier,
    buttons: @Composable () -> Unit,
) {
    fun fraction(ms: Long) = if (durationMs > 0) (ms.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val shown = seek?.targetMs ?: positionMs
    Column(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f))))
            .padding(start = 48.dp, end = 48.dp, top = 56.dp, bottom = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (seek != null) {
            val delta = seek.targetMs - positionMs
            Row(
                Modifier.padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(32.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${formatClock(seek.targetMs)}   ${if (delta < 0) "−" else "+"}${formatClock(abs(delta))}",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                )
                if (seek.scan != 0) ScanSpeeds(seek)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(formatClock(shown), style = MaterialTheme.typography.bodyLarge, color = Color.White)
            Box(Modifier.weight(1f).height(16.dp), contentAlignment = Alignment.CenterStart) {
                val bar = Modifier.height(6.dp).clip(RoundedCornerShape(3.dp))
                Box(bar.fillMaxWidth().background(Color.White.copy(alpha = 0.25f)))
                if (seek != null) Box(bar.fillMaxWidth(fraction(shown)).background(Color.White.copy(alpha = 0.5f)))
                Box(bar.fillMaxWidth(fraction(positionMs)).background(MaterialTheme.colorScheme.primary))
                Box(Modifier.fillMaxWidth(fraction(shown)).fillMaxHeight()) {
                    Box(Modifier.align(Alignment.CenterEnd).size(14.dp).background(Color.White, CircleShape))
                }
            }
            Text(
                if (durationMs > 0) "−${formatClock(durationMs - shown)}" else "–:––",
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White,
            )
        }
        Box(Modifier.padding(top = 10.dp).height(36.dp), contentAlignment = Alignment.Center) {
            if (seek == null) {
                buttons()
            } else {
                Text(
                    (if (seek.scan != 0) "Nochmal drücken: schneller · " else "") +
                        "OK: hierhin springen · Zurück: abbrechen",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ScanSpeeds(seek: SeekState) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (seek.scan < 0) "Zurück" else "Vor",
            Modifier.padding(end = 6.dp),
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
        )
        for (speed in SCAN_SPEEDS) {
            val selected = speed == seek.speed
            Text(
                "$speed×",
                Modifier
                    .background(if (selected) Color.White else Color.Transparent, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                style = MaterialTheme.typography.titleMedium,
                color = if (selected) Color.Black else Color.White.copy(alpha = 0.75f),
            )
        }
    }
}

/** Den Fokus behaelt der Player, sonst gingen Tasten verloren, waehrend die Leiste kommt und geht. */
@Composable
private fun ButtonBar(
    actions: List<BarAction>,
    chosen: BarAction?,
    paused: Boolean,
    available: (BarAction) -> Boolean,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        for (action in actions) {
            val selected = action == chosen
            Text(
                if (action == BarAction.PlayPause && paused) "Weiter" else action.title,
                Modifier
                    .background(
                        if (selected) Color.White else Color.Black.copy(alpha = 0.6f),
                        RoundedCornerShape(18.dp),
                    )
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = when {
                    selected -> Color.Black
                    available(action) -> Color.White
                    else -> Color.White.copy(alpha = 0.35f)
                },
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun BoxScope.CenterText(text: String) {
    Text(
        text,
        Modifier
            .align(Alignment.Center)
            .padding(horizontal = 96.dp)
            .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
            .padding(horizontal = 24.dp, vertical = 12.dp),
        style = MaterialTheme.typography.titleMedium,
        color = Color.White,
    )
}

@Composable
private fun BoxScope.PauseSign() {
    Row(
        Modifier.align(Alignment.Center).size(80.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(2) { Box(Modifier.size(9.dp, 32.dp).background(Color.White, RoundedCornerShape(2.dp))) }
    }
}

@Composable
private fun NextCard(next: VodItem, seconds: Int, modifier: Modifier = Modifier) {
    Row(
        modifier
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.92f), RoundedCornerShape(12.dp))
            .border(2.dp, Color.White, RoundedCornerShape(12.dp))
            .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (next.imageUrl != null) {
            AsyncImage(
                next.imageUrl,
                contentDescription = null,
                modifier = Modifier.size(128.dp, 72.dp).clip(RoundedCornerShape(6.dp)),
                contentScale = ContentScale.Crop,
            )
        }
        Column(Modifier.width(260.dp)) {
            Text(
                "Nächste Folge in $seconds s",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
            )
            Text(
                next.subtitle.ifEmpty { next.title },
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "OK: jetzt · Zurück: abbrechen",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
