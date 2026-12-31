package app.iptvplayer.core.epg

/** Zeitfenster des Rasters. Alle Grenzen liegen auf halben Stunden. */
data class GuideBounds(val startMs: Long, val endMs: Long, val spanMs: Long) {
    init {
        require(endMs - startMs >= spanMs && spanMs > HALF_HOUR_MS)
    }

    val maxViewStartMs: Long get() = endMs - spanMs

    /** Schrittweite beim Blaettern. Eine halbe Stunde bleibt zur Orientierung stehen. */
    val pageMs: Long get() = spanMs - HALF_HOUR_MS

    fun clampView(timeMs: Long): Long = timeMs.coerceIn(startMs, maxViewStartMs)

    fun clampTime(timeMs: Long): Long = timeMs.coerceIn(startMs, endMs - 1)
}

/**
 * [anchorMs] bestimmt die Auswahl in jeder Zeile und aendert sich beim Zeilenwechsel nicht.
 * [viewStartMs] ist der linke Rand des sichtbaren Ausschnitts.
 */
data class GuidePosition(val anchorMs: Long, val viewStartMs: Long)

fun floorHalfHour(timeMs: Long): Long = Math.floorDiv(timeMs, HALF_HOUR_MS) * HALF_HOUR_MS

fun ceilHalfHour(timeMs: Long): Long = floorHalfHour(timeMs + HALF_HOUR_MS - 1)

/** Von gestern bis in sieben Tagen. */
fun guideBounds(nowMs: Long, spanMs: Long): GuideBounds =
    GuideBounds(floorHalfHour(nowMs - DAY_MS), ceilHalfHour(nowMs + 7 * DAY_MS), spanMs)

fun GuideBounds.positionAt(timeMs: Long): GuidePosition =
    GuidePosition(clampTime(timeMs), clampView(floorHalfHour(timeMs)))

/** [row] ist die Zeitleiste des gewaehlten Senders ueber das ganze Fenster. */
fun GuideBounds.moveRight(row: List<Segment>, position: GuidePosition): GuidePosition {
    val index = row.indexAt(position.anchorMs)
    val current = row[index]
    val view = position.viewStartMs
    val viewEnd = view + spanMs

    if (current.durationMs > spanMs && current.endMs > viewEnd) {
        val paged = clampView(view + pageMs)
        return GuidePosition(maxOf(paged, current.startMs), paged)
    }
    val next = row.getOrNull(index + 1) ?: return position

    val target = when {
        next.endMs <= viewEnd -> view
        next.durationMs <= spanMs -> ceilHalfHour(next.endMs - spanMs)
            .let { if (it > next.startMs) floorHalfHour(next.startMs) else it }
        next.startMs <= viewEnd - HALF_HOUR_MS -> view
        else -> floorHalfHour(next.startMs)
    }
    val newView = clampView(maxOf(target, view))
    return GuidePosition(clampTime(maxOf(next.startMs, newView)), newView)
}

fun GuideBounds.moveLeft(row: List<Segment>, position: GuidePosition): GuidePosition {
    val index = row.indexAt(position.anchorMs)
    val current = row[index]
    val view = position.viewStartMs

    if (current.durationMs > spanMs && current.startMs < view) {
        val paged = clampView(view - pageMs)
        return GuidePosition(maxOf(paged, current.startMs), paged)
    }
    val previous = row.getOrNull(index - 1) ?: return position

    val target = when {
        previous.startMs >= view -> view
        previous.durationMs <= spanMs -> floorHalfHour(previous.startMs)
        previous.endMs >= view + HALF_HOUR_MS -> view
        else -> ceilHalfHour(previous.endMs) - spanMs
    }
    val newView = clampView(minOf(target, view))
    return GuidePosition(clampTime(maxOf(previous.startMs, newView)), newView)
}

/** Springt um ganze Tage und behaelt die Stelle innerhalb des Ausschnitts. */
fun GuideBounds.jumpDays(position: GuidePosition, days: Int): GuidePosition {
    val view = clampView(position.viewStartMs + days * DAY_MS)
    return GuidePosition(clampTime(view + position.anchorMs - position.viewStartMs), view)
}

/** Erste sichtbare Zeile, sodass um die Auswahl [margin] Zeilen Vorschau bleiben. */
fun firstVisibleRow(first: Int, selected: Int, visible: Int, count: Int, margin: Int): Int {
    var result = first
    if (selected - margin < result) result = selected - margin
    if (selected + margin > result + visible - 1) result = selected + margin - visible + 1
    return result.coerceIn(0, maxOf(0, count - visible))
}

fun timeToX(timeMs: Long, viewStartMs: Long, spanMs: Long, width: Float): Float =
    (timeMs - viewStartMs).toFloat() / spanMs * width

fun xToTime(x: Float, viewStartMs: Long, spanMs: Long, width: Float): Long =
    viewStartMs + (x.toDouble() / width * spanMs).toLong()

/** Nummern der festen Zeitbloecke, die [fromMs, toMs) beruehren. */
fun blockRange(fromMs: Long, toMs: Long, blockMs: Long): LongRange =
    Math.floorDiv(fromMs, blockMs)..Math.floorDiv(toMs - 1, blockMs)
