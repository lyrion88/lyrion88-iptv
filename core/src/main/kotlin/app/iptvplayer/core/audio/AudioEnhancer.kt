package app.iptvplayer.core.audio

import kotlin.math.abs

/** Anteil des Praesenzfilters je Stufe: ohne, etwa +3 dB, +6 dB. */
private val PRESENCE = floatArrayOf(0f, 0.42f, 1f)

/**
 * Mischen, Sprachanhebung, Nachtmodus und Begrenzer auf Float-PCM (-1..1, verschraenkt).
 * [outputChannels] ist [inputChannels] oder 2. Aenderungen an [speech] und [night] werden ueber 20 ms
 * ueberblendet. [process] legt keinen Speicher an.
 */
class AudioEnhancer(sampleRate: Int, val inputChannels: Int, val outputChannels: Int) {
    private val matrices = SpeechLevel.entries.map { mixMatrix(inputChannels, outputChannels, it) }
    private val matrix = matrices[0].copyOf()
    private val matrixStep = FloatArray(matrix.size)

    // Bei Mehrkanal uebernimmt der Center die Sprachanhebung.
    private val filter = if (inputChannels <= 2) PresenceFilter(sampleRate, outputChannels) else null
    private val compressor = NightCompressor(sampleRate, outputChannels)
    private val limiter = Limiter(sampleRate)
    private val frame = FloatArray(outputChannels)

    private val rampFrames = maxOf(1, sampleRate / 50)
    private var ramp = 0
    private var presence = 0f
    private var presenceStep = 0f
    private var nightAmount = 0f
    private var nightStep = 0f

    var speech = SpeechLevel.Off
        set(value) {
            if (field == value) return
            field = value
            retarget()
        }

    var night = false
        set(value) {
            if (field == value) return
            field = value
            retarget()
        }

    private fun retarget() {
        val target = matrices[speech.ordinal]
        for (i in matrix.indices) matrixStep[i] = (target[i] - matrix[i]) / rampFrames
        presenceStep = (PRESENCE[speech.ordinal] - presence) / rampFrames
        nightStep = ((if (night) 1f else 0f) - nightAmount) / rampFrames
        ramp = rampFrames
    }

    /** Neuer Datenstrom: Gedaechtnis leeren, Einstellungen ohne Uebergang uebernehmen. */
    fun reset() {
        matrices[speech.ordinal].copyInto(matrix)
        presence = PRESENCE[speech.ordinal]
        nightAmount = if (night) 1f else 0f
        ramp = 0
        filter?.reset()
        compressor.reset()
        limiter.reset()
    }

    fun process(input: FloatArray, output: FloatArray, frames: Int) {
        for (f in 0 until frames) {
            if (ramp > 0) advance()
            val from = f * inputChannels
            var m = 0
            for (o in 0 until outputChannels) {
                var sum = 0f
                for (i in 0 until inputChannels) sum += matrix[m++] * input[from + i]
                if (filter != null) sum += presence * (filter.filter(o, sum) - sum)
                frame[o] = sum
            }
            // Laeuft auch ausgeschaltet mit, damit das Einschalten nicht mit leerem Pegel beginnt.
            val level = compressor.next(frame)
            val boost = 1f + nightAmount * (level - 1f)
            var peak = 0f
            for (o in 0 until outputChannels) {
                frame[o] *= boost
                peak = maxOf(peak, abs(frame[o]))
            }
            val limit = limiter.next(peak)
            val to = f * outputChannels
            for (o in 0 until outputChannels) output[to + o] = frame[o] * limit
        }
    }

    private fun advance() {
        ramp--
        if (ramp == 0) {
            matrices[speech.ordinal].copyInto(matrix)
            presence = PRESENCE[speech.ordinal]
            nightAmount = if (night) 1f else 0f
            return
        }
        for (i in matrix.indices) matrix[i] += matrixStep[i]
        presence += presenceStep
        nightAmount += nightStep
    }
}
