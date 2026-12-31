package app.iptvplayer.tv.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text

internal val OptionsWidth = 300.dp
private const val MAX_START_ROW = 6

/**
 * Beim Neuverbinden fehlen die Spuren kurz. Ohne die alten Zeilen verloere das Menue den Fokus, und die
 * naechste Taste schaltete den Sender um. Bis dahin bewirken sie nichts, ihr Player gilt vielleicht nicht mehr.
 */
@Composable
internal fun steady(groups: List<OptionGroup>, current: Boolean): List<OptionGroup> {
    val last = remember { arrayOf(groups) }
    if (current) last[0] = groups
    return if (current) {
        groups
    } else {
        last[0].map { group -> group.copy(options = group.options.map { it.copy(step = null, apply = {}) }) }
    }
}

@Composable
fun OptionsPanel(groups: List<OptionGroup>, modifier: Modifier = Modifier, focusGroup: Int = 0) {
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstFocus.requestFocus() }
    // Beim Oeffnen auf dem, was gerade gilt. Weiter unten waere die Zeile noch nicht aufgebaut.
    val start = remember {
        groups.getOrNull(focusGroup)?.options?.indexOfFirst { it.selected }?.takeIf { it in 0..MAX_START_ROW } ?: 0
    }

    OptionList(
        groups,
        firstFocus,
        modifier
            .width(OptionsWidth)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.92f)),
        PaddingValues(horizontal = 20.dp, vertical = 28.dp),
        focusGroup,
        start,
    )
}

/** [firstFocus] haengt an der Zeile [focusRow] der Gruppe [focusGroup]. */
@Composable
internal fun OptionList(
    groups: List<OptionGroup>,
    firstFocus: FocusRequester,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    focusGroup: Int = 0,
    focusRow: Int = 0,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        groups.forEachIndexed { g, group ->
            item(key = group.title) {
                Text(
                    group.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp, top = if (g == 0) 0.dp else 14.dp, bottom = 4.dp),
                )
            }
            group.note?.let { note ->
                item(key = "${group.title}-note") {
                    Text(
                        note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 4.dp),
                    )
                }
            }
            group.options.forEachIndexed { i, option ->
                item(key = "${group.title}-$i") {
                    OptionRow(option, if (g == focusGroup && i == focusRow) Modifier.focusRequester(firstFocus) else Modifier)
                }
            }
        }
    }
}

@Composable
private fun OptionRow(option: PlayerOption, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = { if (option.enabled) option.apply() },
        modifier = modifier.fillMaxWidth().height(36.dp).onKeyEvent { event ->
            val step = option.step ?: return@onKeyEvent false
            val direction = when (event.key) {
                Key.DirectionLeft -> -1
                Key.DirectionRight -> 1
                else -> return@onKeyEvent false
            }
            // Gedrueckt halten wiederholt und kommt so zuegig voran.
            if (event.type == KeyEventType.KeyDown) step(direction)
            true
        },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = if (option.enabled) scheme.onSurface else scheme.onSurfaceVariant.copy(alpha = 0.6f),
            focusedContainerColor = scheme.onBackground,
            focusedContentColor = scheme.background,
            pressedContainerColor = scheme.onBackground,
            pressedContentColor = scheme.background,
        ),
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(if (option.selected) "✓" else "", Modifier.width(16.dp), fontWeight = FontWeight.Bold)
            Text(
                if (option.enabled) option.title else "${option.title} (nicht unterstützt)",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (option.selected) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
