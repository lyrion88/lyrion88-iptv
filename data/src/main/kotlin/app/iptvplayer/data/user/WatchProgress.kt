package app.iptvplayer.data.user

/**
 * Ab wann etwas als angefangen oder zu Ende gesehen gilt. Eine Dauer von 0 (oder weniger) heißt unbekannt,
 * dann gibt es kein "zu Ende".
 */
object WatchProgress {
    private const val START_MS = 10_000L
    private const val END_PERCENT = 95
    private const val END_MS = 120_000L

    /** Nur ein versehentliches Öffnen zählt nicht. Wer länger schaut, erwartet den Titel unter „Weiterschauen“. */
    fun isStarted(positionMs: Long): Boolean = positionMs >= START_MS

    /** Ab 95 % oder mit weniger als zwei Minuten Rest. */
    fun isFinished(positionMs: Long, durationMs: Long): Boolean {
        if (durationMs <= 0) return false
        if (positionMs * 100 >= durationMs * END_PERCENT) return true
        // Bei sehr kurzen Folgen wäre sonst schon der Anfang "fertig".
        return positionMs * 2 >= durationMs && durationMs - positionMs < END_MS
    }

    fun isResumable(positionMs: Long, durationMs: Long): Boolean =
        isStarted(positionMs) && !isFinished(positionMs, durationMs)

    /** Stelle, an der weitergespielt wird. */
    fun resumePosition(positionMs: Long, durationMs: Long): Long =
        if (isResumable(positionMs, durationMs)) positionMs else 0

    /** Anteil für den Fortschrittsbalken, null wenn es nichts anzuzeigen gibt. */
    fun fraction(positionMs: Long, durationMs: Long): Float? =
        if (durationMs > 0 && isResumable(positionMs, durationMs)) positionMs.toFloat() / durationMs else null
}
