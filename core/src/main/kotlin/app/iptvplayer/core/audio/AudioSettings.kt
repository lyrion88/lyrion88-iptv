package app.iptvplayer.core.audio

enum class OutputMode { Auto, Stereo }

/** [Bundled]: der mitgelieferte Dekoder statt des Dekoders auf dem Geraet. */
enum class DecoderChoice { Auto, Bundled }

enum class SpeechLevel { Off, Light, Strong }

const val MAX_DELAY_MS = 500
const val DELAY_STEP_MS = 25

/** Die Voreinstellung laesst den Ton unberuehrt. [delayMs] > 0: Ton spaeter. */
data class AudioSettings(
    val output: OutputMode = OutputMode.Auto,
    val speech: SpeechLevel = SpeechLevel.Off,
    val night: Boolean = false,
    val delayMs: Int = 0,
    val decoder: DecoderChoice = DecoderChoice.Auto,
) {
    /** Bearbeitung braucht dekodierten Ton. */
    val processing: Boolean get() = speech != SpeechLevel.Off || night

    /** Dolby usw. wird dann nicht durchgereicht. */
    val forceDecode: Boolean get() = output == OutputMode.Stereo || processing || decoder == DecoderChoice.Bundled

    /** Aendert sich dieser Wert, muss der Ton neu aufgebaut werden, sonst wirkt alles sofort. */
    val path: Any get() = Triple(output, processing, decoder)

    /**
     * Kanalzahl hinter der Bearbeitung, oder null, wenn der Ton unberuehrt bleibt.
     * [deviceChannels] ist, was das angeschlossene Geraet an PCM annimmt.
     */
    fun outputChannels(inputChannels: Int, deviceChannels: Int): Int? {
        if (inputChannels !in 1..MAX_CHANNELS) return null
        val downmix = inputChannels > 2 && (output == OutputMode.Stereo || processing && deviceChannels <= 2)
        val channels = if (downmix) 2 else inputChannels
        return channels.takeIf { processing || downmix }
    }

    fun withDelay(ms: Int): AudioSettings =
        copy(delayMs = (ms / DELAY_STEP_MS * DELAY_STEP_MS).coerceIn(-MAX_DELAY_MS, MAX_DELAY_MS))
}

/**
 * Stelle, die der Player als "gerade zu hoeren" bekommt. Meldet man sie weiter vorn, zeigt er das Bild
 * frueher und der Ton kommt entsprechend spaeter. [speed] rechnet Echtzeit in Filmzeit um.
 */
fun delayedPositionUs(positionUs: Long, delayMs: Int, speed: Float): Long =
    if (delayMs == 0) positionUs else positionUs + (delayMs * 1000L * speed.toDouble()).toLong()
