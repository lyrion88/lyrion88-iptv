package app.iptvplayer.tv.ui.browse

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage

private val CardCorner = RoundedCornerShape(8.dp)

@Composable
internal fun BrowseCard(
    item: BrowseItem,
    shape: CardShape,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fillWidth: Boolean = false,
    caption: Boolean = shape == CardShape.Landscape && item.image != null,
) {
    val width = if (shape == CardShape.Poster) 124.dp else 196.dp
    val height = if (shape == CardShape.Poster) 186.dp else 110.dp
    var focused by remember { mutableStateOf(false) }
    Column(if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(width)) {
        Card(
            onClick = onClick,
            modifier = modifier
                .then(if (fillWidth) Modifier.fillMaxWidth().aspectRatio(width / height) else Modifier.size(width, height))
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) onFocus()
                },
            shape = CardDefaults.shape(CardCorner),
            colors = CardDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurface,
                focusedContentColor = MaterialTheme.colorScheme.onSurface,
                pressedContentColor = MaterialTheme.colorScheme.onSurface,
            ),
            scale = CardDefaults.scale(focusedScale = 1.06f),
            border = CardDefaults.border(
                focusedBorder = Border(
                    BorderStroke(2.5.dp, MaterialTheme.colorScheme.border),
                    inset = (-3).dp,
                    shape = RoundedCornerShape(11.dp),
                ),
            ),
        ) {
            Box(Modifier.fillMaxSize()) {
                // Liegt unter dem Bild und bleibt stehen, wenn der Anbieter keins hat oder es nicht laedt.
                Text(
                    item.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.Center).padding(10.dp),
                )
                if (item.image != null) {
                    AsyncImage(
                        model = item.image,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                item.progress?.let {
                    ProgressLine(
                        it,
                        3.dp,
                        Modifier.align(Alignment.BottomCenter).padding(horizontal = 8.dp, vertical = 8.dp),
                    )
                }
            }
        }
        if (caption) {
            Text(
                item.title,
                style = MaterialTheme.typography.bodySmall,
                color = if (focused) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 9.dp).then(if (focused) Modifier.basicMarquee() else Modifier),
            )
        }
    }
}

@Composable
internal fun ProgressLine(
    progress: Float,
    height: Dp,
    modifier: Modifier = Modifier,
    track: Color = Color.White.copy(alpha = 0.28f),
) {
    Box(modifier.fillMaxWidth().height(height).clip(CircleCorner).background(track)) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}

private val CircleCorner = RoundedCornerShape(50)
