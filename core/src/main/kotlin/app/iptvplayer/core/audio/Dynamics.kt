package app.iptvplayer.core.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/** Anhebung um 6 dB rund um 2,5 kHz, dort sitzen die Konsonanten. Je Kanal gleich, L und R bleiben getrennt. */
internal class PresenceFilter(sampleRate: Int, channels: Int) {
    private val b0: Float
    private val b1: Float
    private val b2: Float
    private val a1: Float
    private val a2: Float
    private val z = FloatArray(channels * 2)

    init {
        // Peaking-EQ nach dem "Audio EQ Cookbook" von R. Bristow-Johnson.
        val w = 2 * PI * minOf(2500.0, sampleRate * 0.4) / sampleRate
        val a = 10.0.pow(6.0 / 40)
        val alpha = sin(w) / (2 * 0.7)
        val a0 = 1 + alpha / a
        b0 = ((1 + alpha * a) / a0).toFloat()
        b1 = (-2 * cos(w) / a0).toFloat()
        b2 = ((1 - alpha * a) / a0).toFloat()
        a1 = b1
        a2 = ((1 - alpha / a) / a0).toFloat()
    }

    fun filter(channel: Int, x: Float): Float {
        val i = channel * 2
        val y = b0 * x + z[i]
        z[i] = flush(b1 * x - a1 * y + z[i + 1])
        z[i + 1] = flush(b2 * x - a2 * y)
        return y
    }

    fun reset() = z.fill(0f)

    // Ausklingende Werte nahe null rechnen manche Prozessoren sehr langsam.
    private fun flush(v: Float) = if (abs(v) < 1e-20f) 0f else v
}

/**
 * Nachtmodus: hebt Leises an und daempft Lautes, fuer alle Kanaele gemeinsam. Gemessen wird in Bloecken
 * von 1 ms am lautesten Kanal. Daempfen geht schnell, Anheben erst nach einer Haltezeit und langsam,
 * sonst pumpt es in jeder Sprechpause.
 */
internal class NightCompressor(sampleRate: Int, private val channels: Int) {
    private val block = maxOf(1, sampleRate / 1000)
    private val energy = FloatArray(channels)
    private val blockMs = block * 1000.0 / sampleRate
    private val levelAttack = coefficient(5.0)
    private val levelRelease = coefficient(200.0)
    private val gainAttack = coefficient(15.0)
    private val gainRelease = coefficient(1_500.0)
    private val holdBlocks = (500 / blockMs).toInt()
    private var level = 0.0
    private var gainDb = 0.0
    private var hold = 0
    private var count = 0
    private var gain = 1f
    private var step = 0f

    private fun coefficient(ms: Double) = 1 - exp(-blockMs / ms)

    /** Nimmt einen Frame auf und liefert den Faktor dafuer. */
    fun next(frame: FloatArray): Float {
        for (c in 0 until channels) energy[c] += frame[c] * frame[c]
        gain += step
        val result = gain
        if (++count == block) update()
        return result
    }

    private fun update() {
        var loudest = 0f
        for (c in 0 until channels) {
            loudest = maxOf(loudest, energy[c])
            energy[c] = 0f
        }
        count = 0
        val mean = loudest.toDouble() / block
        level += (mean - level) * if (mean > level) levelAttack else levelRelease
        val target = curveDb(10 * log10(level + 1e-12))
        if (target < gainDb) {
            gainDb += (target - gainDb) * gainAttack
            hold = holdBlocks
        } else if (hold > 0) {
            hold--
        } else {
            gainDb += (target - gainDb) * gainRelease
        }
        step = (10.0.pow(gainDb / 20).toFloat() - gain) / block
    }

    fun reset() {
        energy.fill(0f)
        level = 0.0
        gainDb = 0.0
        hold = 0
        count = 0
        gain = 1f
        step = 0f
    }

    companion object {
        /**
         * Verstaerkung in dB zu einem Pegel in dBFS (RMS). Um -24 (Sendenorm) bleibt alles gleich, darunter
         * bis +8, darueber 3:1. Unter -50 nimmt die Anhebung ab, damit Rauschen und Stille nicht mitkommen.
         */
        fun curveDb(levelDb: Double): Double = when {
            levelDb <= -65 -> 0.0
            levelDb < -50 -> 8 * (levelDb + 65) / 15
            levelDb <= -36 -> 8.0
            else -> 8 - (levelDb + 36) * 2 / 3
        }
    }
}

/** Haelt die Spitzen unter [CEILING]. Greift sofort (ohne Verzoegerung) und laesst langsam los. */
internal class Limiter(sampleRate: Int) {
    private val release = (1 - exp(-1.0 / (0.08 * sampleRate))).toFloat()
    private var gain = 1f

    /** [peak] ist der groesste Betrag ueber alle Kanaele eines Frames. */
    fun next(peak: Float): Float {
        gain += (1f - gain) * release
        if (peak * gain > CEILING) gain = CEILING / peak
        return gain
    }

    fun reset() {
        gain = 1f
    }

    companion object {
        /** -0,26 dBFS. */
        const val CEILING = 0.97f
    }
}
