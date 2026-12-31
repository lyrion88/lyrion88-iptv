package app.iptvplayer.tv.ui.profiles

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.iptvplayer.core.Profile
import app.iptvplayer.tv.ui.common.ActionButton
import app.iptvplayer.tv.ui.common.EntryField
import app.iptvplayer.tv.ui.common.allowKeyboard

/** Wohin der Fokus geht, wenn das Formular erscheint. */
internal enum class EditorFocus { Name, Save, Photo, OwnImage }

private val ChoiceSize = 60.dp
private const val FIGURES_PER_ROW = 8

/** Der Stand der Bearbeitung, er übersteht auch den Ausflug zum Bildempfang. [id] null beim Anlegen. */
internal class EditorState(
    val id: String?,
    name: String,
    color: Int,
    avatar: String?,
    hasOwnImage: Boolean,
) {
    var name by mutableStateOf(name)
    var color by mutableIntStateOf(color)
    var avatar by mutableStateOf(avatar)
    var hasOwnImage by mutableStateOf(hasOwnImage)
        private set
    var newImage: ByteArray? = null
        private set
    var newPreview by mutableStateOf<ImageBitmap?>(null)
        private set
    var receiving by mutableStateOf(false)
    var focus = if (id == null) EditorFocus.Name else EditorFocus.Save
    var confirmDelete by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)

    /** Ein neues eigenes Bild. */
    fun choose(preview: ImageBitmap, bytes: ByteArray) {
        newPreview = preview
        newImage = bytes
        hasOwnImage = true
        avatar = Profile.OWN_IMAGE
        message = null
    }

    fun closeReceiver(then: EditorFocus) {
        focus = then
        receiving = false
    }
}

@Composable
internal fun ProfileEditor(
    state: EditorState,
    canDelete: Boolean,
    onSave: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    val nameFocus = remember { FocusRequester() }
    val saveFocus = remember { FocusRequester() }
    val photoFocus = remember { FocusRequester() }
    // Hängt am gerade gewählten Bild, dorthin führt der Weg ins Raster.
    val chosenFocus = remember { FocusRequester() }
    var hasFocus by remember { mutableStateOf(false) }
    val deletable by rememberUpdatedState(canDelete)
    val deleteHadFocus = remember { BooleanArray(1) }
    val scheme = MaterialTheme.colorScheme
    val activity = LocalActivity.current
    val keyboard = LocalSoftwareKeyboardController.current
    // Die Kennung, unter der die Vorschau und die Kachel das eigene Bild finden.
    val key = state.id.orEmpty()
    val stored = LocalProfileImages.current
    val images = state.newPreview?.let { stored + (key to it) } ?: stored
    val avatar = state.avatar

    // Am Anfang und falls das fokussierte Ziel verschwindet, etwa "Profil löschen" nach einem Abgleich.
    LaunchedEffect(hasFocus) {
        if (hasFocus) return@LaunchedEffect
        withFrameNanos { }
        when (state.focus) {
            EditorFocus.Name -> nameFocus.requestFocus()
            EditorFocus.Save -> saveFocus.requestFocus()
            EditorFocus.Photo -> photoFocus.requestFocus()
            EditorFocus.OwnImage -> chosenFocus.requestFocus()
        }
        state.focus = EditorFocus.Save
    }
    // Sind die anderen Profile inzwischen weg, verschwindet "Profil löschen" auch unter dem Fokus.
    LaunchedEffect(canDelete) {
        if (canDelete || !deleteHadFocus[0]) return@LaunchedEffect
        deleteHadFocus[0] = false
        withFrameNanos { }
        saveFocus.requestFocus()
    }
    // Verschwindet das Feld mit Fokus, meldet es sich nicht mehr von der Tastatur ab.
    DisposableEffect(Unit) {
        onDispose {
            keyboard?.hide()
            activity?.window?.allowKeyboard(false)
        }
    }

    fun Modifier.ifChosen(chosen: Boolean) = if (chosen) focusRequester(chosenFocus) else this

    CompositionLocalProvider(LocalProfileImages provides images) {
        Column(
            Modifier.fillMaxSize().onFocusChanged { hasFocus = it.hasFocus }.padding(top = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                if (state.id == null) "Neues Profil" else "Profil bearbeiten",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                Column(
                    Modifier
                        .width(220.dp)
                        .focusProperties {
                            onEnter = {
                                if (requestedFocusDirection == FocusDirection.Left) saveFocus.requestFocus()
                            }
                        }
                        .focusGroup(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ProfileAvatar(Profile(key, state.name, state.color, avatar), 136.dp)
                    // Das Feld führt den Text selbst, nach dem Bildempfang beginnt es mit dem bisherigen.
                    val typed = remember { state.name }
                    EntryField(
                        typed,
                        {
                            state.name = it
                            state.message = null
                        },
                        "Name",
                        Modifier.padding(top = 16.dp).fillMaxWidth().focusRequester(nameFocus)
                            .focusProperties { down = saveFocus },
                        height = 44.dp,
                        imeAction = ImeAction.Done,
                        onDone = { saveFocus.requestFocus() },
                    )
                    val full = Modifier.padding(top = 8.dp).fillMaxWidth()
                    ActionButton("Speichern", onSave, full.padding(top = 8.dp).focusRequester(saveFocus))
                    ActionButton("Abbrechen", onCancel, full)
                    if (canDelete) {
                        ActionButton(
                            if (state.confirmDelete) "Wirklich löschen?" else "Profil löschen",
                            { if (state.confirmDelete) onDelete() else state.confirmDelete = true },
                            full.onFocusChanged {
                                if (!it.isFocused) state.confirmDelete = false
                                // Beim Verschwinden bleibt der Merker stehen.
                                if (it.isFocused || deletable) deleteHadFocus[0] = it.isFocused
                            },
                        )
                    }
                    val warning = "Verlauf und Favoriten dieses Profils gehen auf allen Geräten verloren."
                    Text(
                        state.message ?: if (state.confirmDelete && canDelete) warning else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.primary,
                        modifier = Modifier.padding(top = 12.dp).fillMaxWidth(),
                    )
                }

                val figure = ProfileFigure.of(avatar)
                // Eine Figur aus einer neueren Fassung hat hier keine Kachel.
                val hasChosen = avatar == null || figure != null || avatar == Profile.OWN_IMAGE && state.hasOwnImage
                Column(
                    Modifier
                        .focusProperties {
                            onEnter = {
                                if (hasChosen && requestedFocusDirection == FocusDirection.Right) {
                                    chosenFocus.requestFocus()
                                }
                            }
                        }
                        .focusGroup(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        // Mit und ohne eigenes Bild gleich hoch, sonst springt das Raster.
                        Modifier.height(ChoiceSize),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (state.hasOwnImage) {
                            val chosen = avatar == Profile.OWN_IMAGE
                            Choice(
                                "Eigenes Bild",
                                chosen,
                                { state.avatar = Profile.OWN_IMAGE },
                                Modifier.ifChosen(chosen),
                            ) {
                                ProfileAvatar(Profile(key, state.name, state.color, Profile.OWN_IMAGE), ChoiceSize)
                            }
                        }
                        ActionButton(
                            if (state.hasOwnImage) "Neues Bild vom Handy" else "Eigenes Bild vom Handy",
                            {
                                if (!state.busy) {
                                    state.message = null
                                    state.receiving = true
                                }
                            },
                            Modifier.focusRequester(photoFocus),
                        )
                    }
                    Caption("Figuren")
                    ProfileFigure.entries.chunked(FIGURES_PER_ROW).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { entry ->
                                val chosen = entry == figure
                                Choice(
                                    "Figur ${entry.ordinal + 1}",
                                    chosen,
                                    { state.avatar = entry.id },
                                    Modifier.ifChosen(chosen),
                                ) {
                                    ProfileAvatar(Profile(key, state.name, state.color, entry.id), ChoiceSize)
                                }
                            }
                        }
                    }
                    Caption("Buchstabe")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        repeat(Profile.COLORS) { color ->
                            val chosen = avatar == null && color == state.color
                            Choice(
                                "Farbe ${color + 1}",
                                chosen,
                                {
                                    state.color = color
                                    state.avatar = null
                                },
                                Modifier.ifChosen(chosen),
                            ) {
                                ProfileAvatar(Profile(key, state.name, color), ChoiceSize)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Caption(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/** Eine Kachel im Raster. Der Fokus ist der weiße Rahmen, die Wahl der Haken. */
@Composable
private fun Choice(
    label: String,
    chosen: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier.size(ChoiceSize).semantics {
            contentDescription = label
            selected = chosen
        },
        shape = ClickableSurfaceDefaults.shape(AvatarShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.18f),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(3.dp, scheme.border), shape = AvatarShape),
        ),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = Color.Transparent,
            pressedContainerColor = Color.Transparent,
        ),
    ) {
        content()
        if (chosen) CheckBadge(Modifier.align(Alignment.BottomEnd).padding(3.dp))
    }
}

@Composable
private fun CheckBadge(modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(modifier.size(22.dp).background(scheme.onBackground, CircleShape), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(12.dp)) {
            val width = 2.5.dp.toPx()
            val bottom = Offset(size.width * 0.38f, size.height * 0.82f)
            drawLine(scheme.background, Offset(0f, size.height * 0.48f), bottom, width, StrokeCap.Round)
            drawLine(scheme.background, bottom, Offset(size.width, size.height * 0.2f), width, StrokeCap.Round)
        }
    }
}
