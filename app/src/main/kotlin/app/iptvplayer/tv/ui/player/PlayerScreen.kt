package app.iptvplayer.tv.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.core.Channel
import app.iptvplayer.core.ProgrammeSource
import app.iptvplayer.core.playback.DualCommand
import app.iptvplayer.core.playback.DualKey
import app.iptvplayer.core.playback.DualLayout
import app.iptvplayer.core.playback.DualState
import app.iptvplayer.core.playback.NowNext
import app.iptvplayer.core.playback.allowsSecondStream
import app.iptvplayer.core.playback.dualCommand
import app.iptvplayer.core.playback.zapIndex
import app.iptvplayer.core.playback.nowAndNext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val OVERLAY_MS = 4_000L

private const val SOUND_HANDOVER_MS = 150L

/** So hoch reicht die Senderinfo, Untertitel ruecken darueber. */
private val OVERLAY_HEIGHT = 150.dp

/** Breite des gewaehlten Bildes neben dem kleinen. Zusammen fuellen sie die Breite. */
private const val FOCUS_SHARE = 0.75f

/** Kuerzer angesehene Sender zaehlen als Durchschalten und kommen nicht in den Verlauf. */
private const val WATCHED_MS = 10_000L

/** [streamUrl] liefert Adressen mit Zugangsdaten, sie werden nirgends gespeichert oder protokolliert. */
@Composable
fun PlayerScreen(
    channels: List<Channel>,
    startChannelId: String?,
    preferences: PlayerPreferences,
    streamUrl: (Channel) -> String,
    onChannelChanged: (Channel) -> Unit,
    onWatched: (Channel) -> Unit,
    onExit: () -> Unit,
    programmes: ProgrammeSource? = null,
    userAgent: String = DEFAULT_USER_AGENT,
    secondStream: SecondStream? = null,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    // Reihenfolge der Liste ist die auf dem Bildschirm: links zuerst.
    val panes = remember {
        val session = PlaybackSession(StreamPlayer(context, userAgent, live = true), scope, live = true)
        val start = channels.indexOfFirst { it.id == startChannelId }.coerceAtLeast(0)
        mutableStateListOf(Pane(0, session, channels, start))
    }
    var activeId by remember { mutableIntStateOf(0) }
    var lastId by remember { mutableIntStateOf(0) }
    var layout by remember { mutableStateOf(DualLayout.Equal) }
    // Gerade vergroessert: das Bild soll ohne Infoleiste erscheinen.
    val quiet = remember { booleanArrayOf(false) }
    // Erst ab dem ersten zweiten Bild wird Ton und Groesse verwaltet, sonst bleibt alles wie mit einem Sender.
    var shared by remember { mutableStateOf(false) }
    var pickerOpen by remember { mutableStateOf(false) }
    var optionsOpen by remember { mutableStateOf(false) }
    var overlayTrigger by remember { mutableIntStateOf(0) }
    var overlayVisible by remember { mutableStateOf(true) }
    // Tasten wirken beim Loslassen, aber nur, wenn auch das Druecken hier ankam.
    val pressed = remember { HashSet<Key>() }
    val focus = remember { FocusRequester() }
    val watched by rememberUpdatedState(onWatched)

    val medias = HashMap<Int, PlayerMedia>()
    for (pane in panes.sortedBy { it.id }) {
        key(pane.id) {
            SessionEffects(pane.session)
            val paneMedia = rememberPlayerMedia(pane.session.player)
            medias[pane.id] = paneMedia
            // Auch fuer das stumme Bild, damit beim Wechsel schon die richtige Tonspur gewaehlt ist.
            LaunchedEffect(pane.session.player, paneMedia.tracks) {
                pane.session.player.preferAudioByLabel(paneMedia.tracks, preferences)
            }
            val channel = pane.channel
            LaunchedEffect(channel.id) {
                // Schliesst zuerst die Verbindung zum alten Sender, viele Anbieter erlauben nur eine.
                pane.session.open(streamUrl(channel))
                pane.session.player.resetTracksFor(preferences)
                delay(WATCHED_MS)
                watched(channel)
            }
        }
    }

    fun activePane() = panes.firstOrNull { it.id == activeId } ?: panes.first()
    val active = activePane()
    val channel = active.channel
    val session = active.session
    val media = medias.getValue(active.id)
    val dual = panes.size > 1

    LaunchedEffect(channel.id) { onChannelChanged(channel) }

    if (shared) {
        LaunchedEffect(active.id, panes.size) {
            panes.filter { it.id != active.id }.forEach { it.session.setAudible(false) }
            // Erst wenn der andere den Ausgang freigegeben hat: fuer durchgereichten Ton gibt es nur einen.
            delay(SOUND_HANDOVER_MS)
            active.session.setAudible(true)
        }
        // Gilt fuer jede Anordnung gleich: eine geaenderte Grenze verwirft bei HLS den Puffer.
        LaunchedEffect(panes.size) {
            val (width, height) = if (panes.size == 1) 0 to 0 else 1280 to 720
            panes.forEach { it.session.setMaxVideoSize(width, height) }
        }
    }

    LaunchedEffect(active.id, channel.id, overlayTrigger) {
        if (quiet[0]) {
            quiet[0] = false
            overlayVisible = false
            return@LaunchedEffect
        }
        overlayVisible = true
        delay(OVERLAY_MS)
        overlayVisible = false
    }
    val status = session.status
    LaunchedEffect(status) { if (status is PlaybackStatus.Failed && panes.size == 1) optionsOpen = false }
    // Auch nach dem Schliessen von Menue oder Senderwahl gehoeren die Tasten wieder dem Player.
    LaunchedEffect(optionsOpen, pickerOpen) { if (!optionsOpen && !pickerOpen) focus.requestFocus() }

    fun zap(step: Int) {
        val pane = activePane()
        val taken = panes.firstOrNull { it !== pane }?.channel?.id
        pane.index = zapIndex(pane.index, step, pane.playlist.size) { pane.playlist[it].id == taken }
    }

    /** Die andere Verbindung schliesst, die behaltene laeuft ohne Unterbrechung weiter. */
    fun keep(position: Int) {
        val kept = panes.getOrNull(position) ?: return
        activeId = kept.id
        panes.removeAll { it !== kept }
        kept.session.setShared(false)
        kept.surface = null
        layout = DualLayout.Equal
        optionsOpen = false
        overlayTrigger++
    }

    fun addSecond(picked: Channel, list: List<Channel>) {
        if (panes.size > 1) return
        // Vor dem Schliessen der Senderwahl, damit ein Suchfeld die Tastatur abgibt.
        focus.requestFocus()
        pickerOpen = false
        panes.first().session.setShared(true)
        val second = PlaybackSession(
            StreamPlayer(context, userAgent, live = true, second = true), scope, live = true, second = true,
        )
        lastId++
        shared = true
        // Zwei gleich grosse Bilder sind auf Abstand schwer zu erkennen, deshalb nicht damit anfangen.
        layout = DualLayout.Focus
        panes.add(Pane(lastId, second, list, list.indexOfFirst { it.id == picked.id }.coerceAtLeast(0)))
        overlayTrigger++
    }

    fun show(next: DualLayout) {
        layout = next
        if (next == DualLayout.Full) {
            quiet[0] = true
            overlayVisible = false
        }
        overlayTrigger++
    }

    /** Klick oder Tippen auf ein Bild, etwa mit der Maus: waehlen und vergroessern. */
    fun tap(pane: Pane) {
        if (pickerOpen || panes.size < 2) return
        focus.requestFocus()
        // Der Klick nimmt dem Menue den Fokus, Pfeiltasten holen ihn nicht zurueck: nur schliessen.
        if (optionsOpen) {
            optionsOpen = false
            return
        }
        val selected = pane.id == activeId
        activeId = pane.id
        when (layout) {
            DualLayout.Equal -> show(DualLayout.Focus)
            DualLayout.Focus -> if (selected) show(DualLayout.Full) else overlayTrigger++
            DualLayout.Full -> overlayTrigger++
        }
    }

    fun dualState() = DualState(
        active = panes.indexOfFirst { it.id == activeId },
        menuOpen = optionsOpen,
        infoVisible = overlayVisible,
        failed = panes.map { it.session.status is PlaybackStatus.Failed },
        layout = layout,
    )

    fun run(command: DualCommand) {
        when (command) {
            is DualCommand.Select -> {
                activeId = panes[command.position].id
                overlayTrigger++
            }

            is DualCommand.Zap -> zap(command.step)
            DualCommand.ShowInfo -> {
                overlayVisible = true
                overlayTrigger++
            }

            is DualCommand.Show -> show(command.layout)
            DualCommand.OpenMenu -> optionsOpen = true
            DualCommand.CloseMenu -> optionsOpen = false
            DualCommand.Retry -> {
                activePane().session.retry()
                overlayTrigger++
            }

            is DualCommand.Keep -> keep(command.position)
        }
    }

    fun back() {
        when {
            pickerOpen -> {
                focus.requestFocus()
                pickerOpen = false
            }

            panes.size > 1 -> dualCommand(DualKey.Back, dualState())?.let(::run)
            optionsOpen -> optionsOpen = false
            else -> onExit()
        }
    }
    BackHandler { back() }

    /** Live haelt nur an, wenn eine andere App den Ton uebernimmt. Der Neustart springt an die aktuelle Stelle. */
    fun resumeStopped(): Boolean {
        val current = activePane().session
        if (!current.paused || optionsOpen) return false
        current.retry()
        overlayTrigger++
        return true
    }

    // Zustand hier frisch lesen, Tasten kommen schneller als Bilder.
    fun ok() {
        if (resumeStopped()) return
        if (panes.size > 1) {
            dualCommand(DualKey.Ok, dualState())?.let(::run)
            return
        }
        val current = activePane().session
        when {
            current.status is PlaybackStatus.Failed -> current.retry()
            overlayVisible && current.status == PlaybackStatus.Ok -> optionsOpen = true
        }
        overlayTrigger++
    }

    val screenWidth = LocalConfiguration.current.screenWidthDp.dp

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .keepScreenOn()
            .onKeyEvent { event ->
                val key = event.key
                val confirm = key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter
                if (event.type == KeyEventType.KeyUp) {
                    if (!pressed.remove(key)) return@onKeyEvent false
                    if (key == Key.Back) back() else ok()
                    return@onKeyEvent true
                }
                // Compose naehme sonst das erste Zurueck, um nur den Fokus zu loesen.
                if (key == Key.Back || confirm && !optionsOpen && !pickerOpen) {
                    if (event.nativeKeyEvent.repeatCount == 0) pressed.add(key)
                    return@onKeyEvent true
                }
                // Die Senderwahl fuehrt ihre Tasten selbst.
                if (pickerOpen) return@onKeyEvent false
                if (key == Key.MediaPlayPause || key == Key.MediaPlay) return@onKeyEvent resumeStopped()
                if (panes.size > 1) {
                    val command = dualKey(key)?.let { dualCommand(it, dualState()) } ?: return@onKeyEvent false
                    run(command)
                    return@onKeyEvent true
                }
                if (key == Key.Menu) {
                    optionsOpen = !optionsOpen
                    return@onKeyEvent true
                }
                if (optionsOpen) return@onKeyEvent false
                when (key) {
                    Key.DirectionUp, Key.ChannelUp -> zap(1)
                    Key.DirectionDown, Key.ChannelDown -> zap(-1)
                    else -> return@onKeyEvent false
                }
                true
            }
            .focusRequester(focus)
            .focusable(),
    ) {
        if (!dual) {
            val message = status is PlaybackStatus.Failed || session.paused || media.audioUnsupported
            VideoLayer(
                session.player,
                channel.id,
                media,
                preferences,
                Modifier.padding(
                    bottom = if (!optionsOpen && (overlayVisible || message)) OVERLAY_HEIGHT else 0.dp,
                    end = if (optionsOpen) OptionsWidth else 0.dp,
                ),
            )
            status.hint()?.let { StatusChip(it, Modifier.align(Alignment.TopEnd)) }
        } else {
            // Feste Reihenfolge in der Komposition, die Plaetze bestimmt nur die Anordnung.
            for (pane in panes.sortedBy { it.id }) {
                key(pane.id) {
                    val position = panes.indexOf(pane)
                    val full = layout == DualLayout.Full
                    val big = full && pane.id == active.id
                    // Nebeneinander statt uebereinander: nichts ist verdeckt, und das gewaehlte Bild waechst auf
                    // seiner Seite, ohne dass eine Videoflaeche neu angelegt werden muss.
                    val share = when {
                        layout == DualLayout.Equal -> 0.5f
                        pane.id == active.id -> FOCUS_SHARE
                        else -> 1 - FOCUS_SHARE
                    }
                    val place = Modifier
                        .align(if (position == 0) Alignment.CenterStart else Alignment.CenterEnd)
                        .fillMaxWidth(share)
                        .aspectRatio(16f / 9f)
                    // Das verdeckte Bild wandert unveraendert neben den Bildschirm: die Reihenfolge zweier
                    // Videoflaechen laesst sich nachtraeglich nicht aendern, ohne eine neu anzulegen.
                    val placement = when {
                        big -> Modifier.fillMaxSize()
                        full -> place.offset(x = screenWidth)
                        else -> place
                    }
                    PaneView(
                        pane,
                        medias.getValue(pane.id),
                        preferences,
                        crop = big,
                        active = pane.id == active.id,
                        marked = !full,
                        framed = overlayVisible && !pickerOpen,
                        modifier = placement.pointerInput(pane.id) { detectTapGestures { tap(pane) } },
                    )
                }
            }
        }

        if (pickerOpen && secondStream != null) {
            ChannelPicker(secondStream, channel.id, programmes ?: ProgrammeSource { _, _, _ -> emptyList() }, ::addSecond)
        } else if (optionsOpen) {
            val tracks = steady(
                remember(
                    session.player, media.tracks, media.trackParameters, preferences.pictureMode,
                    preferences.zoomPercent, media.picture.aspect, media.picture.area,
                ) {
                    buildOptions(session.player, media.tracks, preferences, media.picture)
                },
                current = status == PlaybackStatus.Ok && !media.tracks.isEmpty,
            )
            val groups = if (dual) {
                val arrangement = OptionGroup(
                    "Zwei Sender",
                    listOf(
                        DualLayout.Equal to "Beide gleich groß",
                        DualLayout.Focus to "Eins groß, eins klein",
                        DualLayout.Full to "Ganzer Bildschirm",
                    ).map { (choice, title) ->
                        PlayerOption(title, layout == choice) {
                            optionsOpen = false
                            show(choice)
                        }
                    } + listOfNotNull(
                        PlayerOption("Anderen Sender beenden", false) {
                            keep(panes.indexOfFirst { it.id == activeId })
                        },
                        PlayerOption("Seiten tauschen", false) {
                            panes.add(panes.removeAt(0))
                            optionsOpen = false
                            overlayTrigger++
                        }.takeUnless { layout == DualLayout.Full },
                    ),
                )
                listOf(arrangement) + tracks.filter { it.title == "Ton" || it.title == "Untertitel" }
            } else {
                listOfNotNull(secondStream?.let { offer(it) { optionsOpen = false; pickerOpen = true } }) +
                    tracks + audioGroups(LocalContext.current, session.player, media.tracks, session.audioRoute)
            }
            OptionsPanel(
                groups,
                Modifier.align(Alignment.CenterEnd).zIndex(2f),
                // Der zusaetzliche Eintrag steht oben, der Fokus startet wie ohne ihn.
                focusGroup = if (!dual && secondStream != null) 1 else 0,
            )
        } else {
            val message = when {
                dual -> null
                status is PlaybackStatus.Failed -> status.message(live = true)
                status != PlaybackStatus.Ok -> null
                session.paused -> STOPPED_MESSAGE
                session.loadingNoticeably() -> "Lädt …"
                media.audioUnsupported -> "Tonformat wird von diesem Gerät nicht unterstützt."
                else -> null
            }
            if (overlayVisible || message != null) {
                ChannelOverlay(
                    channel = channel,
                    programmes = rememberProgrammes(programmes, channel.id),
                    message = message,
                    hint = when {
                        !dual -> "OK: Ton, Untertitel und Bild"
                        layout == DualLayout.Full -> "OK: Menü · Links/Rechts: anderer Sender · Zurück: beide Bilder"
                        layout == DualLayout.Focus ->
                            "OK: ganzer Bildschirm · Links/Rechts: anderes Bild groß · Zurück: beide gleich groß"
                        else -> "OK: größer · Links/Rechts: Bild wählen · Menü: Optionen · Zurück: nur dieses Bild"
                    },
                    modifier = Modifier.align(Alignment.BottomStart).zIndex(2f),
                )
            }
        }
    }
}

private fun offer(secondStream: SecondStream, open: () -> Unit): OptionGroup {
    val allowed = allowsSecondStream(secondStream.maxConnections)
    return OptionGroup(
        "Zwei Sender",
        listOf(PlayerOption("Zweiten Sender dazu", false, apply = open)),
        // Nur ein Hinweis: Manche Anbieter nennen eine Verbindung und lassen trotzdem zwei zu.
        note = if (allowed) null else "Dein Anbieter nennt nur eine Verbindung. Lehnt er die zweite ab, steht das im Bild.",
    )
}

private fun dualKey(key: Key): DualKey? = when (key) {
    Key.DirectionLeft -> DualKey.Left
    Key.DirectionRight -> DualKey.Right
    Key.DirectionUp, Key.ChannelUp -> DualKey.Up
    Key.DirectionDown, Key.ChannelDown -> DualKey.Down
    Key.Menu -> DualKey.Menu
    else -> null
}

private data class Programmes(val items: NowNext, val timeMs: Long)

@Composable
private fun rememberProgrammes(source: ProgrammeSource?, channelId: String): Programmes {
    var result by remember(channelId) { mutableStateOf(Programmes(NowNext(), 0)) }
    LaunchedEffect(source, channelId) {
        if (source == null) return@LaunchedEffect
        while (true) {
            val now = System.currentTimeMillis()
            val list = try {
                source.load(channelId, now, now + 12 * 3_600_000L)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            result = Programmes(nowAndNext(list, now), now)
            delay(30_000)
        }
    }
    return result
}

@Composable
private fun ChannelOverlay(
    channel: Channel,
    programmes: Programmes,
    message: String?,
    hint: String,
    modifier: Modifier = Modifier,
) {
    val time = remember { SimpleDateFormat("HH:mm", Locale.GERMANY) }
    fun clock(ms: Long) = time.format(Date(ms))
    val gray = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.35f to Color.Black.copy(alpha = 0.75f),
                    1f to Color.Black.copy(alpha = 0.92f),
                ),
            )
            .padding(start = 48.dp, end = 48.dp, top = 72.dp, bottom = 36.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Text(channel.number.toString(), style = MaterialTheme.typography.displaySmall, color = gray)
        Column {
            Text(
                channel.name,
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            programmes.items.now?.let { now ->
                Text(
                    now.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${clock(now.startMs)} – ${clock(now.endMs)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = gray,
                    )
                    val done = (programmes.timeMs - now.startMs).toFloat() / (now.endMs - now.startMs)
                    Box(
                        Modifier
                            .width(280.dp)
                            .height(4.dp)
                            .background(Color.White.copy(alpha = 0.25f), RoundedCornerShape(2.dp)),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(done.coerceIn(0f, 1f))
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
                        )
                    }
                }
            }
            programmes.items.next?.let { next ->
                Text(
                    "Danach ${clock(next.startMs)}  ${next.title}",
                    Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = gray,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                message ?: hint,
                style = MaterialTheme.typography.bodyLarge,
                color = if (message == null) gray else Color.White,
            )
        }
    }
}
