package app.iptvplayer.core.playback

enum class PlayerPhase { Buffering, Ready, Other }

/** Was sich einmal pro Sekunde am Player ablesen laesst. */
data class PlayerSample(
    val nowMs: Long,
    val phase: PlayerPhase,
    /** false, wenn angehalten oder der Ton gerade anderswo gebraucht wird. */
    val playing: Boolean,
    val positionMs: Long = 0,
    /** 0, wenn unbekannt oder live. */
    val durationMs: Long = 0,
    /** Eine Bildspur ist gewaehlt. Bei reinen Radiosendern false. */
    val videoSelected: Boolean = false,
    /** Vom Dekoder ausgegebene Bilder, fortlaufend. */
    val renderedVideo: Int = 0,
    val audioSelected: Boolean = false,
    val renderedAudio: Int = 0,
)

/** Ein stilles Haengen, das der Player selbst nicht meldet. */
enum class Hang {
    /** Laedt ununterbrochen zu lange. */
    Buffering,

    /** Stockt immer wieder. */
    Stuttering,

    /** Bereit, aber die Wiedergabe kommt nicht voran. */
    Position,

    /** Das Bild steht, waehrend die Wiedergabe weiterlaeuft. */
    Video,

    /** Der Ton steht, waehrend die Wiedergabe weiterlaeuft. */
    Audio,

    /** Nach Aussetzern zu weit hinter der Ausstrahlung. */
    BehindLive,
}

sealed interface Verdict {
    data object None : Verdict

    /** Lange genug sauber gelaufen, kommt einmal je Laufzeit. */
    data object Stable : Verdict

    data class Stuck(val hang: Hang) : Verdict
}

/**
 * Erkennt, was ein Zuschauer als "haengt" sieht. Die Uhr steckt in den Messungen, deshalb ohne Geraet testbar.
 * [reconnected] nach jedem Neuaufbau, [reset] nach Spurwechsel oder Sprung, [newTitle] beim Senderwechsel.
 */
class Watchdog(private val live: Boolean) {
    private var bufferingSince: Long? = null
    private var readySince: Long? = null
    private var healthySince: Long? = null
    private var stableReported = false
    private var positionAt = 0L
    private var position = -1L
    private val video = Output()
    private val audio = Output()

    /** Abschnitte mit Nachladen, fuer die Erkennung von Dauerstocken. */
    private val stutter = ArrayDeque<Pair<Long, Long>>()
    private var lastNow: Long? = null
    private var started = false
    private var lagMs = 0L
    private var quietUntil = 0L

    /** Gibt es je Ausgabe hoechstens zweimal ohne saubere Phase dazwischen, sonst liefert der Sender nichts. */
    private var videoHangs = 0
    private var audioHangs = 0

    private class Output {
        var count = -1
        var changedAt = 0L
        var longestGap = 0L
        var seen = false

        fun clear() {
            count = -1
            longestGap = 0
            seen = false
        }

        /** true, wenn seit zu langer Zeit nichts Neues ausgegeben wurde. */
        fun frozen(now: Long, newCount: Int): Boolean {
            if (count < 0) {
                count = newCount
                changedAt = now
                return false
            }
            if (newCount != count) {
                if (seen) longestGap = maxOf(longestGap, now - changedAt)
                seen = true
                count = newCount
                changedAt = now
                return false
            }
            // Sehr niedrige Bildraten: erst nach dem Dreifachen des bisher laengsten Abstands.
            val limit = if (seen) (3 * longestGap).coerceIn(FROZEN_MS, SLOWEST_MS) else NEVER_STARTED_MS
            return now - changedAt >= limit
        }
    }

    fun newTitle() {
        reset()
        stutter.clear()
        started = false
        lagMs = 0
        quietUntil = 0
        videoHangs = 0
        audioHangs = 0
    }

    /** Neue Quelle: sie beginnt wieder an der Ausstrahlung, ihr erstes Laden ist kein Stocken. */
    fun reconnected() {
        reset()
        // Was schon zum Neuaufbau gefuehrt hat, zaehlt nicht nochmal als Stocken.
        stutter.clear()
        started = false
        lagMs = 0
    }

    fun reset() {
        bufferingSince = null
        readySince = null
        healthySince = null
        stableReported = false
        position = -1
        lastNow = null
        video.clear()
        audio.clear()
    }

    fun sample(s: PlayerSample): Verdict {
        val step = lastNow?.let { (s.nowMs - it).coerceIn(0, MAX_STEP_MS) } ?: 0
        lastNow = s.nowMs
        if (started && (!s.playing || s.phase == PlayerPhase.Buffering)) lagMs += step

        if (!s.playing || s.phase != PlayerPhase.Ready) {
            readySince = null
            healthySince = null
            position = -1
            video.clear()
            audio.clear()
        }
        if (!s.playing) {
            bufferingSince = null
            return Verdict.None
        }
        return when (s.phase) {
            PlayerPhase.Buffering -> buffering(s.nowMs, step)
            PlayerPhase.Ready -> ready(s)
            PlayerPhase.Other -> {
                bufferingSince = null
                Verdict.None
            }
        }
    }

    private fun buffering(now: Long, step: Long): Verdict {
        val since = bufferingSince ?: now.also { bufferingSince = it }
        if (now - since >= BUFFERING_MS) return stuck(Hang.Buffering)
        if (started) stutter.addLast(now to step)
        while (stutter.isNotEmpty() && now - stutter.first().first > STUTTER_WINDOW_MS) stutter.removeFirst()
        if (live && now >= quietUntil && stutter.sumOf { it.second } >= STUTTER_TOTAL_MS) {
            stutter.clear()
            quietUntil = now + COOLDOWN_MS
            return stuck(Hang.Stuttering)
        }
        return Verdict.None
    }

    private fun ready(s: PlayerSample): Verdict {
        val now = s.nowMs
        bufferingSince = null
        started = true
        val since = readySince ?: now.also { readySince = it }
        if (position < 0 || kotlin.math.abs(s.positionMs - position) >= MOVED_MS) {
            position = s.positionMs
            positionAt = now
        }
        // Kurz nach dem Start und kurz vor dem Ende einer Datei ist Stillstand normal.
        if (now - since < GRACE_MS) return Verdict.None
        if (s.durationMs > 0 && s.positionMs >= s.durationMs - END_MS) return Verdict.None

        if (now - positionAt >= FROZEN_MS) return stuck(Hang.Position)
        if (now - positionAt >= MOVING_MS) return Verdict.None

        if (!s.videoSelected) {
            video.clear()
        } else if (videoHangs < MAX_OUTPUT_HANGS && video.frozen(now, s.renderedVideo)) {
            videoHangs++
            return stuck(Hang.Video)
        }
        if (!s.audioSelected) {
            audio.clear()
        } else if (audioHangs < MAX_OUTPUT_HANGS && audio.frozen(now, s.renderedAudio)) {
            audioHangs++
            return stuck(Hang.Audio)
        }

        if (live && lagMs >= MAX_LAG_MS && now >= quietUntil) {
            lagMs = 0
            quietUntil = now + COOLDOWN_MS
            return stuck(Hang.BehindLive)
        }

        val healthy = healthySince ?: now.also { healthySince = it }
        if (!stableReported && now - healthy >= STABLE_MS) {
            stableReported = true
            videoHangs = 0
            audioHangs = 0
            return Verdict.Stable
        }
        return Verdict.None
    }

    private fun stuck(hang: Hang): Verdict {
        val previous = lastNow
        reset()
        lastNow = previous
        // Ein Neuaufbau holt die Ausstrahlung wieder ein.
        if (hang != Hang.BehindLive) lagMs = 0
        return Verdict.Stuck(hang)
    }

    companion object {
        const val BUFFERING_MS = 12_000L
        const val FROZEN_MS = 5_000L

        /** So lange darf das erste Bild nach dem Start auf sich warten lassen. */
        const val NEVER_STARTED_MS = 10_000L
        private const val SLOWEST_MS = 30_000L
        private const val GRACE_MS = 2_000L
        private const val MOVING_MS = 2_000L
        private const val MOVED_MS = 250L
        private const val END_MS = 3_000L
        const val STABLE_MS = 30_000L
        private const val STUTTER_WINDOW_MS = 60_000L
        private const val STUTTER_TOTAL_MS = 25_000L
        const val MAX_LAG_MS = 30_000L

        /** Gegen Schleifen: Nachholen und Dauerstocken loesen hoechstens alle 5 Minuten aus. */
        private const val COOLDOWN_MS = 300_000L
        private const val MAX_OUTPUT_HANGS = 2

        /** Groessere Luecken zwischen zwei Messungen (Geraet schlief) zaehlen nicht. */
        private const val MAX_STEP_MS = 5_000L
    }
}
