package app.iptvplayer.tv.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

/** Ein Eintrag im Kontextmenue eines Senders. */
class MenuAction(val title: String, val run: () -> Unit)

/**
 * Kleines Menue ueber der Senderliste, ein einziges Fokusziel. Der erste Eintrag ist vorgewaehlt. OK zaehlt nur,
 * wenn auch der Druck hier ankam: das Loslassen des langen OK, das das Menue geoeffnet hat, tut nichts.
 */
@Composable
fun ChannelMenu(title: String, actions: List<MenuAction>, onDismiss: () -> Unit) {
    var selected by remember { mutableIntStateOf(0) }
    var pressed by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val scheme = MaterialTheme.colorScheme
    LaunchedEffect(Unit) {
        withFrameNanos { }
        focus.requestFocus()
    }

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.65f)), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(340.dp)
                .focusRequester(focus)
                .semantics { contentDescription = actions.getOrNull(selected)?.title.orEmpty() }
                .onKeyEvent { event ->
                    val down = event.type == KeyEventType.KeyDown
                    val first = down && event.nativeKeyEvent.repeatCount == 0
                    when (event.key) {
                        Key.DirectionUp -> if (down) selected = (selected - 1).coerceAtLeast(0)
                        Key.DirectionDown -> if (down) selected = (selected + 1).coerceAtMost(actions.lastIndex)
                        Key.DirectionCenter, Key.Enter -> if (first) {
                            pressed = true
                        } else if (!down && pressed) {
                            pressed = false
                            actions[selected].run()
                        }
                        Key.Back, Key.Menu -> if (first) onDismiss()
                        Key.DirectionLeft, Key.DirectionRight -> Unit
                        else -> return@onKeyEvent false
                    }
                    true
                }
                .focusable()
                .background(scheme.surface, RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
            actions.forEachIndexed { i, action ->
                val active = i == selected
                Text(
                    action.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (active) scheme.background else scheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (active) scheme.onBackground else scheme.surfaceVariant, RoundedCornerShape(8.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
    }
}
