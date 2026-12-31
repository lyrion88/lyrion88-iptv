package app.iptvplayer.tv.ui.epg

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ColorScheme
import app.iptvplayer.core.Channel
import app.iptvplayer.core.epg.HALF_HOUR_MS
import app.iptvplayer.core.epg.Segment
import app.iptvplayer.core.epg.ceilHalfHour
import app.iptvplayer.core.epg.indexAt
import app.iptvplayer.core.epg.timeToX
import kotlin.math.floor
import kotlin.math.roundToInt

private const val MAX_LAYOUTS = 600
private const val NO_DATA = "Keine Programmdaten"

/** Farbton je Sender, wo es kein Logo gibt. */
internal fun channelColor(channel: Channel): Color =
    Color.hsv(channel.id.hashCode().mod(12) * 30f, 0.55f, 0.45f)

/** Zeichnet Kopfzeile, Senderspalte, Sendungen und Jetzt-Linie in eine Flaeche. */
internal class GridRenderer(
    private val state: GuideState,
    private val cache: ProgrammeCache,
    private val format: EpgFormat,
    private val logos: LogoCache,
    private val measurer: TextMeasurer,
    private val colors: ColorScheme,
    private val titleStyle: TextStyle,
    private val labelStyle: TextStyle,
    private val nameStyle: TextStyle,
) {
    private data class TextKey(val text: String, val width: Int, val style: TextStyle)

    private val layouts = object : LinkedHashMap<TextKey, TextLayoutResult>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TextKey, TextLayoutResult>?) =
            size > MAX_LAYOUTS
    }

    private val cellColor = colors.surfaceVariant
    private val pastColor = colors.surface
    private val runningColor = colors.primaryContainer.copy(alpha = 0.6f).compositeOver(colors.surfaceVariant)
    private val gapColor = colors.surface.copy(alpha = 0.6f)
    private val placeholderColor = colors.surfaceVariant.copy(alpha = 0.35f)

    private fun layout(text: String, width: Int, style: TextStyle, lines: Int = 1): TextLayoutResult {
        val key = TextKey(text, width, style)
        return layouts[key] ?: measurer.measure(
            text = text,
            style = style,
            overflow = TextOverflow.Ellipsis,
            softWrap = lines > 1,
            maxLines = lines,
            constraints = Constraints(maxWidth = width),
        ).also { layouts[key] = it }
    }

    /** [scrollRows] und [viewStartMs] sind die animierten Werte, das Ziel steht in [state]. */
    fun DrawScope.drawGrid(scrollRows: Float, viewStartMs: Long) {
        val headerHeight = 30.dp.toPx()
        val channelWidth = 204.dp.toPx()
        val gridWidth = size.width - channelWidth
        val rowHeight = (size.height - headerHeight) / VISIBLE_ROWS
        val span = state.bounds.spanMs
        val target = state.position
        val now = state.nowMs

        drawHeader(viewStartMs, channelWidth, gridWidth, headerHeight)

        clipRect(top = headerHeight) {
            val first = floor(scrollRows).toInt().coerceAtLeast(0)
            val last = minOf(first + VISIBLE_ROWS, state.channels.lastIndex)
            for (index in first..last) {
                val top = headerHeight + (index - scrollRows) * rowHeight
                val channel = state.channels[index]
                drawChannel(channel, index == state.selectedRow, top, channelWidth, rowHeight)
                clipRect(left = channelWidth) {
                    val segments = cache.row(channel.id, target.viewStartMs)
                    if (segments == null) {
                        drawCellBackground(placeholderColor, channelWidth, size.width, top, rowHeight)
                    } else {
                        val selected = if (index == state.selectedRow) segments.indexAt(target.anchorMs) else -1
                        var i = segments.indexAt(viewStartMs)
                        while (i < segments.size && segments[i].startMs < viewStartMs + span) {
                            drawSegment(segments[i], i == selected, viewStartMs, channelWidth, gridWidth, top, rowHeight, now)
                            i++
                        }
                    }
                }
            }
        }

        val nowX = channelWidth + timeToX(now, viewStartMs, span, gridWidth)
        if (nowX >= channelWidth && nowX <= size.width) {
            drawRect(colors.primary, Offset(nowX - 1.dp.toPx(), headerHeight - 6.dp.toPx()),
                Size(2.dp.toPx(), size.height - headerHeight + 6.dp.toPx()))
            drawCircle(colors.primary, 4.dp.toPx(), Offset(nowX, headerHeight - 6.dp.toPx()))
        }
    }

    private fun DrawScope.drawHeader(viewStartMs: Long, channelWidth: Float, gridWidth: Float, height: Float) {
        val dayLayout = layout(
            format.day(state.position.viewStartMs, state.nowMs),
            (channelWidth - 12.dp.toPx()).toInt(),
            titleStyle,
        )
        drawText(dayLayout, colors.primary, Offset(8.dp.toPx(), (height - dayLayout.size.height) / 2))

        val span = state.bounds.spanMs
        clipRect(left = channelWidth, bottom = height) {
            var mark = ceilHalfHour(viewStartMs) - HALF_HOUR_MS
            while (mark < viewStartMs + span) {
                val x = channelWidth + timeToX(mark, viewStartMs, span, gridWidth)
                drawRect(colors.surfaceVariant, Offset(x, height - 8.dp.toPx()), Size(1.dp.toPx(), 8.dp.toPx()))
                val label = layout(format.time(mark), 80.dp.roundToPx(), labelStyle)
                drawText(label, colors.onSurfaceVariant, Offset(x + 6.dp.toPx(), (height - label.size.height) / 2))
                mark += HALF_HOUR_MS
            }
        }
    }

    private fun DrawScope.drawChannel(channel: Channel, selected: Boolean, top: Float, width: Float, height: Float) {
        val gap = 1.5.dp.toPx()
        if (selected) drawCellBackground(cellColor, 0f, width, top, height)
        val number = layout(channel.number.toString(), 34.dp.roundToPx(), labelStyle)
        drawText(number, colors.onSurfaceVariant, Offset(8.dp.toPx(), top + (height - number.size.height) / 2))

        val tile = height - 4 * gap - 6.dp.toPx()
        val corner = Offset(46.dp.toPx(), top + (height - tile) / 2)
        val logo = logos[channel.id]
        if (logo == null) {
            drawRoundRect(channelColor(channel), corner, Size(tile, tile), CornerRadius(6.dp.toPx()))
        } else {
            val scale = minOf(tile / logo.width, tile / logo.height)
            val width = (logo.width * scale).roundToInt()
            val drawn = (logo.height * scale).roundToInt()
            drawImage(
                logo,
                dstOffset = IntOffset(
                    (corner.x + (tile - width) / 2).roundToInt(),
                    (corner.y + (tile - drawn) / 2).roundToInt(),
                ),
                dstSize = IntSize(width, drawn),
                filterQuality = FilterQuality.Medium,
            )
        }
        val nameX = 46.dp.toPx() + tile + 8.dp.toPx()
        val name = layout(channel.name, (width - nameX - 6.dp.toPx()).toInt(), nameStyle, lines = 2)
        drawText(name, colors.onSurface, Offset(nameX, top + (height - name.size.height) / 2))
    }

    private fun DrawScope.drawCellBackground(color: Color, left: Float, right: Float, top: Float, height: Float) {
        val gap = 1.5.dp.toPx()
        if (right - left <= 2 * gap) return
        drawRoundRect(
            color,
            Offset(left + gap, top + gap),
            Size(right - left - 2 * gap, height - 2 * gap),
            CornerRadius(6.dp.toPx()),
        )
    }

    private fun DrawScope.drawSegment(
        segment: Segment,
        selected: Boolean,
        viewStartMs: Long,
        gridLeft: Float,
        gridWidth: Float,
        top: Float,
        height: Float,
        now: Long,
    ) {
        val span = state.bounds.spanMs
        val left = gridLeft + timeToX(segment.startMs, viewStartMs, span, gridWidth)
        val right = gridLeft + timeToX(segment.endMs, viewStartMs, span, gridWidth)
        // Weit ueberstehende Enden kappen, die runden Ecken liegen ohnehin ausserhalb.
        val drawLeft = maxOf(left, gridLeft - 20.dp.toPx())
        val drawRight = minOf(right, gridLeft + gridWidth + 20.dp.toPx())
        val programme = segment.programme
        val running = programme != null && now >= segment.startMs && now < segment.endMs
        val focused = selected && state.focused

        val background = when {
            focused -> colors.onBackground
            programme == null -> gapColor
            running -> runningColor
            segment.endMs <= now -> pastColor
            else -> cellColor
        }
        drawCellBackground(background, drawLeft, drawRight, top, height)

        val gap = 1.5.dp.toPx()
        if (selected && !state.focused && drawRight - drawLeft > 4 * gap) {
            drawRoundRect(
                colors.onSurfaceVariant,
                Offset(drawLeft + gap, top + gap),
                Size(drawRight - drawLeft - 2 * gap, height - 2 * gap),
                CornerRadius(6.dp.toPx()),
                style = Stroke(2.dp.toPx()),
            )
        }
        if (running && !focused) {
            val progressX = gridLeft + timeToX(now, viewStartMs, span, gridWidth)
            val from = maxOf(drawLeft + 6.dp.toPx(), gridLeft)
            val to = minOf(progressX, drawRight - 6.dp.toPx())
            if (to > from) {
                drawRect(colors.primary, Offset(from, top + height - gap - 3.dp.toPx()), Size(to - from, 2.dp.toPx()))
            }
        }

        // Die Textbreite richtet sich nach dem Zielausschnitt, sonst wuerde jedes Bild neu gemessen.
        val viewStart = state.position.viewStartMs
        var visibleMs = minOf(segment.endMs, viewStart + span) - maxOf(segment.startMs, viewStart)
        if (visibleMs <= 0) visibleMs = minOf(segment.durationMs, span)
        val padding = 8.dp.toPx()
        val textWidth = (visibleMs.toFloat() / span * gridWidth - 2 * padding).roundToInt()
        if (textWidth < 18.dp.toPx()) return

        val color = when {
            focused -> colors.background
            programme == null || segment.endMs <= now -> colors.onSurfaceVariant
            else -> colors.onSurface
        }
        val text = layout(programme?.title ?: NO_DATA, textWidth, titleStyle)
        val textLeft = maxOf(left, gridLeft) + padding
        val textRight = right - padding / 2
        if (textRight <= textLeft) return
        clipRect(left = textLeft, right = textRight) {
            drawText(text, color, Offset(textLeft, top + (height - text.size.height) / 2))
        }
    }
}
