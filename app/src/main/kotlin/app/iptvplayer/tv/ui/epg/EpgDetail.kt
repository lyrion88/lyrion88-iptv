package app.iptvplayer.tv.ui.epg

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.iptvplayer.core.Channel
import app.iptvplayer.core.epg.Segment

internal data class Selection(val channel: Channel, val segment: Segment?, val nowMs: Long)

internal fun Selection.title(): String = when {
    segment == null -> "Wird geladen …"
    else -> segment.programme?.title ?: "Keine Programmdaten"
}

internal fun Selection.timeRange(format: EpgFormat): String {
    val programme = segment?.programme ?: return ""
    return "${format.day(programme.startMs, nowMs)} · " +
        "${format.time(programme.startMs)} bis ${format.time(programme.endMs)} Uhr"
}

@Composable
internal fun EpgDetail(selection: State<Selection>, format: EpgFormat, modifier: Modifier = Modifier) {
    val current by selection
    val channel = current.channel
    val minutesLeft = current.segment?.programme
        ?.takeIf { current.nowMs >= it.startMs && current.nowMs < it.endMs }
        ?.let { (it.endMs - current.nowMs + 59_999) / 60_000 }

    Row(modifier, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        val artwork = remember(channel.id) {
            val color = channelColor(channel)
            Brush.linearGradient(listOf(color, lerp(color, Color.Black, 0.65f)))
        }
        Box(
            Modifier.fillMaxHeight().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(artwork),
            contentAlignment = Alignment.BottomStart,
        ) {
            Text(
                channel.name,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(12.dp),
            )
        }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                current.title(),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                current.timeRange(format) + if (minutesLeft == null) "" else " · noch $minutesLeft Min.",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
            )
            Text(
                current.segment?.programme?.description.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
