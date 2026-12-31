package app.iptvplayer.core.audio

const val MAX_CHANNELS = 8

internal enum class Role { FrontLeft, FrontRight, Center, Lfe, BackLeft, BackRight, BackCenter, SideLeft, SideRight }

/** Reihenfolge, in der Android PCM liefert (nach den Bits der Kanalmaske). */
internal fun layout(channels: Int): List<Role> = with(Role.entries) {
    when (channels) {
        1 -> listOf(Role.Center)
        2 -> listOf(Role.FrontLeft, Role.FrontRight)
        3 -> listOf(Role.FrontLeft, Role.FrontRight, Role.Center)
        4 -> listOf(Role.FrontLeft, Role.FrontRight, Role.BackLeft, Role.BackRight)
        5 -> listOf(Role.FrontLeft, Role.FrontRight, Role.Center, Role.BackLeft, Role.BackRight)
        6 -> take(6)
        7 -> take(7)
        8 -> take(6) + listOf(Role.SideLeft, Role.SideRight)
        else -> throw IllegalArgumentException("Kanalzahl $channels")
    }
}

/* Je Stufe: Aus, Leicht, Stark. */

/** Abmischen auf Stereo: Center von -3 dB (ITU) auf 0 und +3 dB, der Rest tritt zurueck. */
private val DOWN_FRONT = floatArrayOf(1f, 0.891f, 0.794f)
private val DOWN_CENTER = floatArrayOf(0.707f, 1f, 1.413f)
private val DOWN_SURROUND = floatArrayOf(0.707f, 0.562f, 0.447f)

/** Etwas Abstand nach oben, den Rest faengt der Begrenzer ab. */
private const val DOWN_GAIN = 0.707f

/** Mehrkanal bleibt Mehrkanal: Center +3 und +6 dB, alle anderen -1,5 und -3 dB. */
private val KEEP_CENTER = floatArrayOf(1f, 1.413f, 1.995f)
private val KEEP_OTHER = floatArrayOf(1f, 0.841f, 0.708f)

/** Zeile fuer Zeile je Ausgangskanal ein Faktor je Eingangskanal. [outputs] ist [inputs] oder 2. */
internal fun mixMatrix(inputs: Int, outputs: Int, speech: SpeechLevel): FloatArray {
    val level = speech.ordinal
    val matrix = FloatArray(outputs * inputs)
    if (inputs == outputs) {
        layout(inputs).forEachIndexed { i, role ->
            // Bei Mono und Stereo gibt es keinen Center zum Anheben, nur Luft fuer den Praesenzfilter.
            val gain = if (inputs > 2 && role == Role.Center) KEEP_CENTER[level] else KEEP_OTHER[level]
            matrix[i * inputs + i] = gain
        }
        return matrix
    }
    require(outputs == 2 && inputs > 2) { "Nur Abmischen auf Stereo" }
    val front = DOWN_FRONT[level] * DOWN_GAIN
    val center = DOWN_CENTER[level] * DOWN_GAIN
    val surround = DOWN_SURROUND[level] * DOWN_GAIN
    // Der LFE bleibt nach ITU-R BS.775 weg, kleine Lautsprecher verzerren sonst.
    layout(inputs).forEachIndexed { i, role ->
        val (left, right) = when (role) {
            Role.FrontLeft -> front to 0f
            Role.FrontRight -> 0f to front
            Role.Center -> center to center
            Role.Lfe -> 0f to 0f
            Role.BackLeft, Role.SideLeft -> surround to 0f
            Role.BackRight, Role.SideRight -> 0f to surround
            Role.BackCenter -> surround * 0.707f to surround * 0.707f
        }
        matrix[i] = left
        matrix[inputs + i] = right
    }
    return matrix
}
