package app.iptvplayer.tv.ui.browse

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage

private val HeroHeight = 372.dp

@Composable
internal fun Hero(item: BrowseItem, startInset: Dp) {
    val background = MaterialTheme.colorScheme.background
    Box(Modifier.fillMaxWidth().height(HeroHeight)) {
        val art = HeroArt(item.backdrop, item.image.takeIf { item.backdrop == null }, item.id.takeIf { item.image == null })
        Crossfade(art, animationSpec = tween(350), label = "hero") { current ->
            HeroImage(
                current,
                Modifier.fillMaxSize().drawWithCache {
                    val side = Brush.horizontalGradient(
                        0.26f to background,
                        0.58f to background.copy(alpha = 0.25f),
                        0.78f to Color.Transparent,
                    )
                    val bottom = Brush.verticalGradient(
                        0f to background.copy(alpha = 0.45f),
                        0.25f to Color.Transparent,
                        0.55f to Color.Transparent,
                        1f to background,
                    )
                    onDrawWithContent {
                        drawContent()
                        drawRect(side)
                        drawRect(bottom)
                    }
                },
            )
        }

        Column(
            Modifier.padding(start = startInset + ScreenPadding, top = 96.dp).width(390.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item.badge?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            // Lange Titel werden kleiner und zweizeilig, der Platz bleibt gleich.
            BasicText(
                item.title,
                style = MaterialTheme.typography.displaySmall.copy(
                    color = MaterialTheme.colorScheme.onBackground,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 1.15.em,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(minFontSize = 17.sp, maxFontSize = 36.sp, stepSize = 1.sp),
                modifier = Modifier.height(46.dp),
            )
            if (item.meta.isNotEmpty()) {
                Text(
                    item.meta,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (item.description.isNotEmpty()) {
                Text(
                    item.description,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            item.progress?.let { ProgressLine(it, 3.dp, Modifier.padding(top = 6.dp).width(260.dp)) }
        }
    }
}

private data class HeroArt(val backdrop: Any?, val poster: Any?, val glowId: String?)

@Composable
private fun HeroImage(art: HeroArt, modifier: Modifier) {
    Box(modifier) {
        val imageModifier = Modifier.align(Alignment.TopEnd).fillMaxHeight().fillMaxWidth(0.76f)
        when {
            art.backdrop != null -> AsyncImage(
                model = art.backdrop,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = imageModifier,
            )
            // Kein Titelbild vom Anbieter: Ausschnitt aus dem Cover, abgedunkelt.
            art.poster != null -> AsyncImage(
                model = art.poster,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.7f,
                modifier = imageModifier,
            )
            else -> Box(
                Modifier.fillMaxSize().drawWithCache {
                    val glow = Brush.radialGradient(
                        listOf(glowColor(art.glowId), Color.Transparent),
                        center = Offset(size.width * 0.82f, size.height * 0.30f),
                        radius = size.width * 0.48f,
                    )
                    onDrawBehind { drawRect(glow) }
                },
            )
        }
    }
}

private fun glowColor(id: String?): Color = Color.hsv(id.hashCode().mod(12) * 30f, 0.50f, 0.34f)
