package app.iptvplayer.core.playback

import app.iptvplayer.core.Programme

data class NowNext(val now: Programme? = null, val next: Programme? = null)

/** [programmes] ist aufsteigend nach Startzeit sortiert. */
fun nowAndNext(programmes: List<Programme>, timeMs: Long): NowNext {
    val now = programmes.lastOrNull { it.startMs <= timeMs && timeMs < it.endMs }
    val next = programmes.firstOrNull { it.startMs >= (now?.endMs ?: (timeMs + 1)) }
    return NowNext(now, next)
}

private const val NEXT_EPISODE_WINDOW_MS = 30_000L

/** Sekunden bis zur naechsten Folge, null ausserhalb der letzten 30 Sekunden. */
fun nextEpisodeCountdown(positionMs: Long, durationMs: Long): Int? {
    if (durationMs <= 0) return null
    val remaining = durationMs - positionMs
    if (remaining > NEXT_EPISODE_WINDOW_MS) return null
    return ((remaining.coerceAtLeast(0) + 999) / 1000).toInt()
}

private const val EARLY_END_MS = 15_000L

/** Eine Datei, die lange vor ihrem Ende "fertig" ist, wurde abgebrochen. */
fun endedEarly(positionMs: Long, durationMs: Long): Boolean =
    durationMs > 0 && positionMs < durationMs - EARLY_END_MS
