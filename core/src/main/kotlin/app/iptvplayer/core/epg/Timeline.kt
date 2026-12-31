package app.iptvplayer.core.epg

import app.iptvplayer.core.Programme

const val MINUTE_MS = 60_000L
const val HALF_HOUR_MS = 30 * MINUTE_MS
const val HOUR_MS = 60 * MINUTE_MS
const val DAY_MS = 24 * HOUR_MS

/** Ein Abschnitt einer Senderzeile: Sendung oder Luecke ([programme] == null). */
data class Segment(val startMs: Long, val endMs: Long, val programme: Programme?) {
    val durationMs: Long get() = endMs - startMs
}

/**
 * Lueckenlose Zerlegung von [fromMs, toMs). [programmes] ist nach Startzeit sortiert.
 * Ueberlappungen werden hinten abgeschnitten, Luecken unter einer Minute geschluckt,
 * weil man sie weder sehen noch sinnvoll anwaehlen kann.
 */
fun timeline(programmes: List<Programme>, fromMs: Long, toMs: Long): List<Segment> {
    require(toMs > fromMs)
    val result = ArrayList<Segment>(programmes.size + 4)
    var cursor = fromMs
    for (programme in programmes) {
        var start = maxOf(programme.startMs, cursor)
        val end = minOf(programme.endMs, toMs)
        if (end <= start) continue
        if (start - cursor >= MINUTE_MS) result.add(Segment(cursor, start, null)) else start = cursor
        result.add(Segment(start, end, programme))
        cursor = end
    }
    if (cursor < toMs) {
        if (result.isEmpty() || toMs - cursor >= MINUTE_MS) {
            result.add(Segment(cursor, toMs, null))
        } else {
            result[result.lastIndex] = result.last().copy(endMs = toMs)
        }
    }
    return result
}

/** Index des Abschnitts, der [timeMs] enthaelt. Zeiten ausserhalb treffen den ersten bzw. letzten. */
fun List<Segment>.indexAt(timeMs: Long): Int {
    var low = 0
    var high = lastIndex
    while (low < high) {
        val mid = (low + high) ushr 1
        if (timeMs < this[mid].endMs) high = mid else low = mid + 1
    }
    return low
}

fun List<Segment>.segmentAt(timeMs: Long): Segment = this[indexAt(timeMs)]
