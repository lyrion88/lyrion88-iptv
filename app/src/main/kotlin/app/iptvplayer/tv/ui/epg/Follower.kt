package app.iptvplayer.tv.ui.epg

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.exp

private const val TIME_CONSTANT_MS = 55f

/**
 * Laeuft einem Ziel nach. Ein neues Ziel lenkt die laufende Bewegung um, bei schnellen
 * Tastenwiederholungen stauen sich keine Animationen.
 */
internal class Follower(initial: Float) {
    var value by mutableFloatStateOf(initial)
        private set

    /** Weiter als [maxLag] bleibt der Wert nie zurueck, grosse Spruenge werden verkuerzt. */
    suspend fun follow(maxLag: Float, target: () -> Float) {
        var last = 0L
        while (true) {
            if (value == target()) {
                snapshotFlow(target).first { it != value }
                last = 0L
            }
            withFrameNanos { now ->
                val elapsed = if (last == 0L) 16f else (now - last) / 1_000_000f
                last = now
                val goal = target()
                val start = value.coerceIn(goal - maxLag, goal + maxLag)
                val next = start + (goal - start) * (1f - exp(-elapsed / TIME_CONSTANT_MS))
                value = if (abs(goal - next) < 0.005f) goal else next
            }
        }
    }
}
