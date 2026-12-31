package app.iptvplayer.tv.ui.profiles

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.iptvplayer.core.Profile
import app.iptvplayer.tv.R
import app.iptvplayer.tv.ui.common.ActionButton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val NOTICE_MS = 5_000L

private val AvatarSize = 104.dp
private val TileWidth = 128.dp
private val TileGap = 16.dp
private val RowInset = 48.dp

/** Die Reihe rollt selbst, siehe unten. */
@OptIn(ExperimentalFoundationApi::class)
private val NoAutoScroll = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = 0f
}

/** Ein gerade angelegtes Profil, das noch nicht in der Liste steht. */
private data class Created(val knownIds: Set<String>, val name: String, val color: Int)

/** Was beim Speichern gilt. [ownImage] nur, wenn gerade ein neues eigenes Bild gewählt wurde (fertiges WebP). */
class ProfileDraft(val name: String, val color: Int, val avatar: String?, val ownImage: ByteArray?)

/**
 * "Wer schaut?", deckt den ganzen Bildschirm. [onSave] mit id null legt an. [onBack] null: Zurück nicht abfangen.
 * [photoReceiver] ist ein Vollbild, das ein Bild vom Handy annimmt.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProfileChooser(
    profiles: List<Profile>,
    activeId: String,
    onSelect: (Profile) -> Unit,
    onSave: suspend (id: String?, draft: ProfileDraft) -> Unit,
    onDelete: suspend (id: String) -> Unit,
    onBack: (() -> Unit)?,
    photoReceiver: @Composable (onImage: (ByteArray) -> Unit, onBack: () -> Unit) -> Unit,
) {
    val ids = profiles.map { it.id }
    val showNew = profiles.size < MAX_PROFILES
    val currentProfiles by rememberUpdatedState(profiles)
    var managing by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf<EditorState?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    // Fokus: [last] folgt dem Nutzer, [wanted] setzt ein Ziel, sobald die Auswahl wieder steht.
    var last by remember { mutableStateOf<String?>(null) }
    var lastIndex by remember { mutableStateOf(0) }
    var lastTile by remember { mutableStateOf<String?>(null) }
    var wanted by remember { mutableStateOf<String?>(null) }
    var created by remember { mutableStateOf<Created?>(null) }
    // Vor dem ersten Tastendruck gilt das aktive Profil, auch wenn es erst nach der Liste bekannt wird.
    var touched by remember { mutableStateOf(false) }
    // Zu dieser Liste ist der Fokus gesetzt. Solange eine neuere noch nicht so weit ist, zählt kein Fokuswechsel:
    // Verschwindet das fokussierte Ziel, schiebt Compose ihn sonst an den Anfang und wir merkten uns das.
    var settled by remember { mutableStateOf(emptyList<String>()) }
    val latestIds by rememberUpdatedState(ids)
    var hasFocus by remember { mutableStateOf(false) }
    val requesters = remember { HashMap<String, FocusRequester>() }
    fun requester(key: String) = requesters.getOrPut(key) { FocusRequester() }

    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val images = LocalProfileImages.current
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val backDown = remember { BooleanArray(1) }

    fun back() {
        val open = editor
        when {
            open != null && open.receiving -> open.closeReceiver(EditorFocus.Photo)
            open != null -> if (!open.busy) {
                wanted = open.id ?: NEW_KEY
                editor = null
            }
            managing -> managing = false
            onBack != null -> onBack()
            // Sonst nähme Compose den ersten Druck, um den Fokus zu lösen.
            else -> backDispatcher?.onBackPressed()
        }
    }

    fun open(profile: Profile?) {
        notice = null
        created = null
        editor = if (profile == null) {
            EditorState(null, "", freeColor(currentProfiles), freeFigure(currentProfiles), hasOwnImage = false)
        } else {
            val hasOwnImage = profile.avatar == Profile.OWN_IMAGE || profile.id in images
            EditorState(profile.id, profile.name, profile.color, profile.avatar, hasOwnImage)
        }
    }

    /** Darf von jedem Faden kommen, der Empfang läuft womöglich im Netzwerk. */
    fun receive(state: EditorState, bytes: ByteArray) {
        scope.launch {
            val image = withContext(Dispatchers.Default) {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }
            if (editor !== state || !state.receiving) return@launch
            if (image == null) {
                state.message = "Das Bild ließ sich nicht lesen."
                state.closeReceiver(EditorFocus.Photo)
            } else {
                state.choose(image, bytes)
                state.closeReceiver(EditorFocus.OwnImage)
            }
        }
    }

    /** Führt eine Änderung aus und kehrt bei Erfolg zur Auswahl zurück. */
    fun change(state: EditorState, failure: String, action: suspend () -> Unit) {
        state.busy = true
        state.message = null
        scope.launch {
            try {
                action()
                managing = false
                editor = null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                state.message = failure
            } finally {
                state.busy = false
            }
        }
    }

    fun save(state: EditorState) {
        if (state.busy) return
        val name = state.name.trim()
        if (name.isEmpty()) {
            state.message = "Bitte einen Namen eingeben."
            return
        }
        if (name.length > Profile.MAX_NAME) {
            state.message = "Der Name darf höchstens ${Profile.MAX_NAME} Zeichen haben."
            return
        }
        val id = state.id
        val image = state.newImage.takeIf { state.avatar == Profile.OWN_IMAGE }
        val draft = ProfileDraft(name, state.color, state.avatar, image)
        val failure =
            if (id == null) "Das Profil ließ sich nicht anlegen." else "Die Änderungen ließen sich nicht speichern."
        change(state, failure) {
            val known = currentProfiles.mapTo(HashSet()) { it.id }
            onSave(id, draft)
            if (id != null) {
                wanted = id
            } else {
                wanted = NEW_KEY
                created = Created(known, name, draft.color)
            }
        }
    }

    fun delete(state: EditorState) {
        val id = state.id ?: return
        if (state.busy) return
        change(state, "Das Profil ließ sich nicht löschen.") {
            onDelete(id)
            wanted = currentProfiles.firstOrNull { it.id != id }?.id
        }
    }

    // Kommen die Tasten schneller als die Bilder, verfällt das Ins-Bild-Rollen des Fokus, und er stünde unsichtbar
    // daneben. Deshalb rollt die Reihe hier zum zuletzt fokussierten Profil, möglichst in die Mitte.
    val density = LocalDensity.current
    val tileIndex = if (lastTile == NEW_KEY) ids.size else ids.indexOf(lastTile)
    LaunchedEffect(tileIndex, scroll.maxValue, scroll.viewportSize, editor == null) {
        if (editor != null || tileIndex < 0) return@LaunchedEffect
        val center = with(density) { (RowInset + (TileWidth + TileGap) * tileIndex + TileWidth / 2).roundToPx() }
        scroll.animateScrollTo((center - scroll.viewportSize / 2).coerceIn(0, scroll.maxValue))
    }

    // Auf einem anderen Gerät gelöscht, während es hier bearbeitet wird.
    LaunchedEffect(ids, editor?.busy) {
        val state = editor ?: return@LaunchedEffect
        val id = state.id ?: return@LaunchedEffect
        if (state.busy || ids.isEmpty() || id in ids) return@LaunchedEffect
        wanted = id
        editor = null
        notice = "Das Profil wurde auf einem anderen Gerät gelöscht."
    }
    LaunchedEffect(notice) {
        if (notice == null) return@LaunchedEffect
        delay(NOTICE_MS)
        notice = null
    }

    LaunchedEffect(ids, activeId, editor == null, hasFocus, wanted, created) {
        if (editor != null) return@LaunchedEffect
        created?.let { new ->
            val arrived = profiles.firstOrNull {
                it.id !in new.knownIds && it.name == new.name && it.color == new.color
            }
            if (arrived != null) {
                created = null
                wanted = arrived.id
                return@LaunchedEffect
            }
        }
        val target = focusTarget(ids, wanted ?: last.takeIf { touched }, lastIndex, activeId)
        if (target != null) {
            withFrameNanos { }
            requesters[target]?.requestFocus()
            last = target
            if (target != MANAGE_KEY) lastTile = target
            ids.indexOf(target).let { if (it >= 0) lastIndex = it }
            wanted = null
        }
        settled = ids
    }

    // Greift nur, wenn nichts den Fokus hat.
    BackHandler(enabled = editor != null || managing || onBack != null) { back() }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown) {
                    touched = true
                    // Wer schon weitersteuert, dem springt der Fokus nicht mehr weg.
                    created = null
                }
                false
            }
            .onKeyEvent {
                if (it.key != Key.Back) return@onKeyEvent false
                // Nur ein Zurück, das hier gedrückt wurde, gilt.
                if (it.type == KeyEventType.KeyDown) {
                    backDown[0] = true
                } else if (it.type == KeyEventType.KeyUp && backDown[0]) {
                    backDown[0] = false
                    back()
                }
                true
            }
            .onFocusChanged { hasFocus = it.hasFocus }
            // Liegt die Auswahl über einem anderen Bildschirm, dürfen die Pfeile nicht dorthin.
            .focusProperties {
                onExit = {
                    when (requestedFocusDirection) {
                        FocusDirection.Up, FocusDirection.Down,
                        FocusDirection.Left, FocusDirection.Right,
                        -> cancelFocusChange()
                        else -> Unit
                    }
                }
            }
            .focusGroup(),
    ) {
        val state = editor
        if (state != null && state.receiving) {
            photoReceiver({ receive(state, it) }, { state.closeReceiver(EditorFocus.Photo) })
            return@Box
        }
        if (state != null) {
            ProfileEditor(
                state = state,
                canDelete = state.id != null && profiles.size > 1,
                onSave = { save(state) },
                onDelete = { delete(state) },
                onCancel = ::back,
            )
            return@Box
        }

        Image(
            painterResource(R.drawable.logo),
            contentDescription = null,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 40.dp).height(56.dp),
        )
        Column(
            Modifier.fillMaxWidth().align(Alignment.Center).padding(top = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                if (managing) "Profile bearbeiten" else "Wer schaut?",
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(24.dp))
            // Bis die Liste da ist, gibt es nichts zu wählen.
            if (profiles.isEmpty()) return@Column

            fun Modifier.target(key: String, index: Int) = focusRequester(requester(key)).onFocusChanged {
                if (it.isFocused && settled == latestIds) {
                    last = key
                    if (key != MANAGE_KEY) lastTile = key
                    if (index >= 0) lastIndex = index
                }
            }

            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CompositionLocalProvider(LocalBringIntoViewSpec provides NoAutoScroll) {
                    Row(
                        Modifier
                            .horizontalScroll(scroll)
                            .focusProperties {
                                // Von unten zurück auf das Profil, von dem man kam.
                                onEnter = {
                                    if (requestedFocusDirection == FocusDirection.Up) {
                                        val previous = lastTile.takeIf { it in ids || it == NEW_KEY && showNew }
                                            ?: ids.getOrNull(lastIndex) ?: ids.last()
                                        requesters[previous]?.requestFocus()
                                    }
                                }
                            }
                            .focusGroup()
                            // Platz für die Vergrößerung, der Rollbereich schneidet sonst ab.
                            .padding(horizontal = RowInset, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(TileGap),
                    ) {
                        profiles.forEachIndexed { index, profile ->
                            key(profile.id) {
                                Tile(
                                    label = profile.name,
                                    onClick = { if (managing) open(profile) else onSelect(profile) },
                                    modifier = Modifier.target(profile.id, index),
                                ) {
                                    ProfileAvatar(profile, AvatarSize)
                                    if (managing) PencilBadge(Modifier.align(Alignment.BottomEnd).padding(6.dp))
                                }
                            }
                        }
                        if (showNew) {
                            key(NEW_KEY) {
                                Tile("Neues Profil", { open(null) }, Modifier.target(NEW_KEY, -1)) { PlusTile() }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(28.dp))
            ActionButton(
                if (managing) "Fertig" else "Profile bearbeiten",
                { managing = !managing },
                Modifier.target(MANAGE_KEY, -1),
            )
        }
        notice?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 40.dp),
            )
        }
    }
}

@Composable
private fun Tile(label: String, onClick: () -> Unit, modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.width(TileWidth), horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            onClick = onClick,
            modifier = modifier.size(AvatarSize).onFocusChanged { focused = it.isFocused },
            shape = ClickableSurfaceDefaults.shape(AvatarShape),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.12f),
            border = ClickableSurfaceDefaults.border(
                focusedBorder = Border(BorderStroke(3.dp, scheme.border), shape = AvatarShape),
            ),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent,
                focusedContainerColor = Color.Transparent,
                pressedContainerColor = Color.Transparent,
            ),
            content = content,
        )
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (focused) FontWeight.Bold else FontWeight.Normal,
            color = if (focused) scheme.onBackground else scheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
        )
    }
}

@Composable
private fun PlusTile() {
    val scheme = MaterialTheme.colorScheme
    Canvas(Modifier.size(AvatarSize).background(scheme.surfaceVariant, AvatarShape)) {
        val arm = size.width * 0.16f
        val width = 4.dp.toPx()
        drawLine(scheme.onSurfaceVariant, center - Offset(arm, 0f), center + Offset(arm, 0f), width, StrokeCap.Round)
        drawLine(scheme.onSurfaceVariant, center - Offset(0f, arm), center + Offset(0f, arm), width, StrokeCap.Round)
    }
}

/** Hinweis, dass OK hier bearbeitet. Gezeichnet, weil nicht jede Schrift auf dem Stick einen Stift kennt. */
@Composable
private fun PencilBadge(modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Canvas(modifier.size(30.dp).background(scheme.onBackground, CircleShape).padding(7.dp)) {
        val side = size.width
        val body = Path().apply {
            moveTo(side * 0.66f, 0f)
            lineTo(side, side * 0.34f)
            lineTo(side * 0.36f, side * 0.98f)
            lineTo(0f, side)
            lineTo(side * 0.02f, side * 0.64f)
            close()
        }
        drawPath(body, scheme.background)
    }
}
