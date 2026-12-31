package app.iptvplayer.core.playback

/** Vorschau waehrend des Spulens. Gesprungen wird erst, wenn die Geste zu Ende ist. */
data class SeekState(
    val targetMs: Long,
    val pressedAtMs: Long,
    val steppedAtMs: Long,
    val released: Boolean = false,
    /** Zaehlt jedes Tastenereignis, damit die Wartezeit bis zum Sprung neu beginnt. */
    val events: Int = 0,
)

/** Tastenwiederholungen kommen schneller, als man Schritte verfolgen kann. */
private const val REPEAT_STEP_MS = 200L

/** Hinter diesem Abstand zum Ende wird nicht gesprungen. */
private const val END_GUARD_MS = 5_000L

/**
 * Ein Tastendruck oder eine Wiederholung. Liefert null, wenn die Laenge unbekannt ist.
 * Gehaltene Tasten beschleunigen: nach 1,5 s doppelt, nach 3,5 s vierfach, nach 6 s sechsfach.
 */
fun seekPress(
    previous: SeekState?,
    positionMs: Long,
    durationMs: Long,
    baseStepMs: Long,
    direction: Int,
    isRepeat: Boolean,
    nowMs: Long,
): SeekState? {
    if (durationMs <= 0) return null
    val max = (durationMs - END_GUARD_MS).coerceAtLeast(0)
    fun move(from: Long, step: Long): Long {
        val target = from + direction * step
        // Vorwaerts nie zurueckspringen, auch wenn die Stelle schon hinter der Grenze liegt.
        return if (direction > 0) target.coerceAtMost(maxOf(max, from)) else target.coerceAtLeast(0)
    }

    if (previous == null || !isRepeat) {
        return SeekState(
            targetMs = move(previous?.targetMs ?: positionMs, baseStepMs),
            pressedAtMs = nowMs,
            steppedAtMs = nowMs,
            events = (previous?.events ?: 0) + 1,
        )
    }
    if (nowMs - previous.steppedAtMs < REPEAT_STEP_MS) {
        return previous.copy(released = false, events = previous.events + 1)
    }
    val held = nowMs - previous.pressedAtMs
    val factor = when {
        held < 1_500 -> 1
        held < 3_500 -> 2
        held < 6_000 -> 4
        else -> 6
    }
    val step = (baseStepMs * factor).coerceAtMost(maxOf(baseStepMs, durationMs / 50))
    return previous.copy(
        targetMs = move(previous.targetMs, step),
        steppedAtMs = nowMs,
        released = false,
        events = previous.events + 1,
    )
}

/** "4:07" oder "1:04:07". */
fun formatClock(ms: Long): String {
    val total = ms.coerceAtLeast(0) / 1000
    val hours = total / 3600
    val minutes = total / 60 % 60
    val seconds = (total % 60).toString().padStart(2, '0')
    return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$seconds" else "$minutes:$seconds"
}
