package app.iptvplayer.tv.ui.epg

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.iptvplayer.core.Channel
import app.iptvplayer.core.epg.GuideBounds
import app.iptvplayer.core.epg.GuidePosition
import app.iptvplayer.core.epg.HOUR_MS
import app.iptvplayer.core.epg.firstVisibleRow
import app.iptvplayer.core.epg.jumpDays
import app.iptvplayer.core.epg.moveLeft
import app.iptvplayer.core.epg.moveRight
import app.iptvplayer.core.epg.positionAt

internal const val VISIBLE_ROWS = 7
private const val ROW_MARGIN = 2

/** Auswahl und Ausschnitt. Alle Zeilen teilen sich dieselbe Zeitposition. */
@Stable
internal class GuideState(
    val channels: List<Channel>,
    val bounds: GuideBounds,
    nowMs: Long,
    initialRow: Int,
) {
    var selectedRow by mutableIntStateOf(initialRow)
        private set
    var firstRow by mutableIntStateOf(
        firstVisibleRow(initialRow - ROW_MARGIN - 1, initialRow, VISIBLE_ROWS, channels.size, ROW_MARGIN),
    )
        private set
    var position by mutableStateOf(bounds.positionAt(nowMs))
        private set
    var nowMs by mutableLongStateOf(nowMs)

    var focused by mutableStateOf(false)

    val channel: Channel get() = channels[selectedRow]

    /** false am oberen oder unteren Ende. */
    fun moveRows(delta: Int): Boolean {
        val target = (selectedRow + delta).coerceIn(0, channels.lastIndex)
        if (target == selectedRow) return false
        selectedRow = target
        firstRow = firstVisibleRow(firstRow, target, VISIBLE_ROWS, channels.size, ROW_MARGIN)
        return true
    }

    fun moveTime(cache: ProgrammeCache, forward: Boolean) {
        // Mit Rand, sonst sieht ein noch ladender Nachbarblock wie eine Luecke aus.
        val row = cache.row(channel.id, position.viewStartMs, marginMs = 3 * HOUR_MS) ?: return
        position = if (forward) bounds.moveRight(row, position) else bounds.moveLeft(row, position)
    }

    fun jumpToNow() {
        position = bounds.positionAt(nowMs)
    }

    fun jump(days: Int) {
        position = bounds.jumpDays(position, days)
    }
}
