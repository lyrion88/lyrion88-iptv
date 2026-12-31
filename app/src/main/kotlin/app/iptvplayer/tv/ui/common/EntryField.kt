package app.iptvplayer.tv.ui.common

import android.view.Window
import android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private const val HIDE_DELAY_MS = 250L

/**
 * Ausserhalb von Textfeldern hat das Fenster keine Verbindung zur Tastatur. Sonst laeuft jede Taste der Fernbedienung
 * erst durch deren Prozess, und Googles TV-Tastatur verschluckt Pfeile oder oeffnet sich ungefragt.
 */
fun Window.allowKeyboard(allowed: Boolean) {
    if (allowed) clearFlags(FLAG_ALT_FOCUSABLE_IM) else addFlags(FLAG_ALT_FOCUSABLE_IM)
}

private val Mask = OutputTransformation { replace(0, length, "•".repeat(length)) }

/** Zeigt lange Codes in Vierergruppen, so wie sie auf dem anderen Geraet stehen. Der Text selbst bleibt ohne Luecken. */
val GroupsOfFour = OutputTransformation { for (i in (length - 1) / 4 downTo 1) replace(i * 4, i * 4, "  ") }

/**
 * Textfeld fuer die Fernbedienung. Die Tastatur oeffnet erst mit OK, damit das Feld beim Durchsteuern nicht stoert,
 * und die Pfeile verlassen es immer. Den Cursor bewegt die Bildschirmtastatur.
 * [value] ist der Anfangswert, danach fuehrt das Feld den Text selbst und meldet ihn ueber [onValueChange].
 */
@Composable
fun EntryField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    height: Dp = 36.dp,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction,
    hidden: Boolean = false,
    display: OutputTransformation? = null,
    onDone: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    // Ohne Eingabesitzung bleibt keyboard.show() wirkungslos, und die beginnt nur mit showKeyboardOnFocus.
    var editing by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val scheme = MaterialTheme.colorScheme
    val textStyle = MaterialTheme.typography.bodyMedium
    val shape = RoundedCornerShape(8.dp)

    val state = rememberTextFieldState(value)
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    LaunchedEffect(state) { snapshotFlow { state.text.toString() }.drop(1).collect { currentOnValueChange(it) } }

    LaunchedEffect(editing) {
        if (editing) {
            withFrameNanos { }
            keyboard?.show()
        }
    }

    BasicTextField(
        state = state,
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = textStyle.copy(color = scheme.onSurface),
        cursorBrush = SolidColor(scheme.primary),
        outputTransformation = if (hidden) Mask else display,
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            keyboardType = keyboardType,
            imeAction = imeAction,
            showKeyboardOnFocus = editing,
        ),
        onKeyboardAction = {
            keyboard?.hide()
            scope.launch {
                delay(HIDE_DELAY_MS)
                onDone()
            }
        },
        decorator = { field ->
            Box(contentAlignment = Alignment.CenterStart, modifier = Modifier.fillMaxSize()) {
                if (state.text.isEmpty()) Text(hint, style = textStyle, color = scheme.onSurfaceVariant)
                field()
            }
        },
        modifier = modifier
            .onFocusChanged {
                if (it.isFocused != focused) activity?.window?.allowKeyboard(it.isFocused)
                focused = it.isFocused
                if (!focused) editing = false
            }
            .onPreviewKeyEvent { event ->
                val direction = when (event.key) {
                    Key.DirectionUp -> FocusDirection.Up
                    Key.DirectionDown -> FocusDirection.Down
                    Key.DirectionLeft -> FocusDirection.Left
                    Key.DirectionRight -> FocusDirection.Right
                    Key.DirectionCenter -> {
                        if (event.type == KeyEventType.KeyUp) {
                            if (editing) keyboard?.show() else editing = true
                        }
                        return@onPreviewKeyEvent true
                    }
                    else -> return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) focusManager.moveFocus(direction)
                true
            }
            .height(height)
            .border(2.dp, if (focused) scheme.border else Color.Transparent, shape)
            .background(scheme.surfaceVariant, shape)
            .padding(horizontal = 14.dp),
    )
}
