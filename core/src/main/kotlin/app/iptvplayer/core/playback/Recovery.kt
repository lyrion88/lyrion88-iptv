package app.iptvplayer.core.playback

/** Woran die Wiedergabe gescheitert ist, unabhaengig vom Player. */
enum class FailureKind {
    Network,
    Server,

    /** Der Server hat einen Stream beendet, der weiterlaufen sollte. */
    EndOfStream,

    /** Zu lange keine Daten. */
    Stall,

    /** Verbindungslimit, abgelaufener oder gesperrter Zugang. */
    Denied,
    NotFound,

    /** Container oder Wiedergabeliste nicht lesbar. */
    Format,

    /** Das Geraet kann das Format nicht dekodieren. */
    Unsupported,

    /** Stilles Haengen: Bild, Ton oder Wiedergabe stehen ohne Fehlermeldung. */
    Frozen,
    Decoder,
    AudioOutput,

    /** Zu weit hinter der Ausstrahlung. */
    Behind,
    Other,
}

/** Wie gruendlich neu aufgebaut wird. */
enum class RestartLevel {
    /** Nur an die Live-Stelle springen, die Quelle bleibt. */
    LiveEdge,

    /** Wie weg- und zurueckschalten: Verbindung zu, neue Quelle, neue Dekoder. */
    Restart,

    /** Zusaetzlich den Player selbst neu erzeugen. */
    NewPlayer,
}

/** [attempts] sind die Versuche seit der letzten stabilen Wiedergabe, vor diesem. */
fun restartLevel(kind: FailureKind, attempts: Int, hls: Boolean): RestartLevel = when {
    hls && attempts == 0 && (kind == FailureKind.Behind || kind == FailureKind.Stall || kind == FailureKind.Frozen) ->
        RestartLevel.LiveEdge
    // Haengt das Geraet nach einem Neuaufbau wieder, ist vermutlich der Player selbst verklemmt.
    kind == FailureKind.Frozen || kind == FailureKind.Decoder || kind == FailureKind.AudioOutput ->
        if (attempts == 0) RestartLevel.Restart else RestartLevel.NewPlayer
    kind == FailureKind.Stall && attempts % 3 == 2 -> RestartLevel.NewPlayer
    else -> RestartLevel.Restart
}

fun failureForHttpStatus(status: Int): FailureKind = when (status) {
    404, 410 -> FailureKind.NotFound
    408 -> FailureKind.Network
    // Viele Panels melden ein erreichtes Verbindungslimit mit eigenen Codes wie 456 oder 458.
    in 400..499 -> FailureKind.Denied
    in 500..599 -> FailureKind.Server
    else -> FailureKind.Other
}

data class RecoveryState(
    /** Versuche seit der letzten stabilen Wiedergabe, bestimmt die Wartezeit. */
    val attempts: Int = 0,
    val deniedAttempts: Int = 0,
    val formatFailures: Int = 0,
    /** Die andere Endung (.m3u8 statt .ts oder umgekehrt) wird benutzt. */
    val useAlternate: Boolean = false,
    val alternateTried: Boolean = false,
    val alternateWorked: Boolean = false,
    /** Lief schon einmal. Dann ist ein spaeteres 404 eher eine Stoerung als ein fehlender Sender. */
    val played: Boolean = false,
) {
    /** Das Bild laeuft. */
    fun playing(): RecoveryState = copy(played = true, alternateWorked = alternateWorked || useAlternate)

    /** Lange genug ohne Stoerung: Wartezeiten beginnen von vorn. */
    fun stable(): RecoveryState = copy(attempts = 0, deniedAttempts = 0, formatFailures = 0)

    /** Neuer Anlauf auf Wunsch, nach Rueckkehr des Netzes oder aus dem Hintergrund. */
    fun restarted(): RecoveryState = RecoveryState(
        useAlternate = useAlternate && alternateWorked,
        alternateTried = alternateWorked,
        alternateWorked = alternateWorked,
        played = played,
    )
}

sealed interface RecoveryAction {
    /** Verbindung schliessen und nach [delayMs] neu aufbauen. */
    data class Retry(val delayMs: Long) : RecoveryAction

    data object WaitForNetwork : RecoveryAction

    data class GiveUp(val reason: FailureKind) : RecoveryAction
}

data class RecoveryStep(val state: RecoveryState, val action: RecoveryAction)

class RecoveryRules(
    private val live: Boolean,
    /** Es gibt eine zweite Adresse in anderem Container. */
    private val hasAlternate: Boolean = false,
) {
    fun onFailure(state: RecoveryState, kind: FailureKind, online: Boolean): RecoveryStep {
        // Ohne Netz sind weitere Versuche sinnlos und zaehlen auch nicht.
        if (!online) return RecoveryStep(state, RecoveryAction.WaitForNetwork)

        // Die andere Endung war nur ein Versuch. Klappt er nicht, zurueck zur gelieferten Adresse.
        if (state.useAlternate && !state.alternateWorked) return retry(state.copy(useAlternate = false))

        return when (kind) {
            FailureKind.Denied ->
                if (state.deniedAttempts >= deniedTries(state)) {
                    giveUp(state, kind)
                } else {
                    RecoveryStep(
                        state.copy(deniedAttempts = state.deniedAttempts + 1, attempts = state.attempts + 1),
                        RecoveryAction.Retry(DENIED_DELAYS_MS[state.deniedAttempts]),
                    )
                }

            FailureKind.NotFound -> if (state.played) retry(state) else giveUp(state, kind)

            FailureKind.Unsupported -> if (state.attempts >= 1) giveUp(state, kind) else retry(state)

            FailureKind.Format -> {
                val failed = state.copy(formatFailures = state.formatFailures + 1)
                when {
                    hasAlternate && !failed.alternateTried && failed.formatFailures >= FORMAT_BEFORE_ALTERNATE ->
                        retry(failed.copy(useAlternate = true, alternateTried = true))
                    // Eine kaputte Datei wird nicht besser, ein Live-Signal schon.
                    !live && failed.formatFailures >= FORMAT_FILE_LIMIT -> giveUp(failed, kind)
                    else -> retry(failed)
                }
            }

            else -> retry(state)
        }
    }

    private fun deniedTries(state: RecoveryState) =
        if (state.played) DENIED_DELAYS_MS.size else DENIED_DELAYS_MS.size - 1

    private fun retry(state: RecoveryState) = RecoveryStep(
        state.copy(attempts = state.attempts + 1),
        RecoveryAction.Retry(BACKOFF_MS[state.attempts.coerceAtMost(BACKOFF_MS.lastIndex)]),
    )

    private fun giveUp(state: RecoveryState, kind: FailureKind) =
        RecoveryStep(state, RecoveryAction.GiveUp(kind))

    companion object {
        val BACKOFF_MS = listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L)

        /**
         * Der Anbieter braucht oft einige Sekunden, um die vorige Verbindung freizugeben. Die letzte
         * Wartezeit gibt es nur, wenn das Bild schon lief: Nach einem Netzausfall haelt der Server die
         * alte Verbindung noch eine Weile fuer offen.
         */
        val DENIED_DELAYS_MS = listOf(2_000L, 5_000L, 10_000L, 15_000L)

        private const val FORMAT_BEFORE_ALTERNATE = 2
        private const val FORMAT_FILE_LIMIT = 3
    }
}

/** Dieselbe Adresse mit der anderen Live-Endung, null wenn sie weder auf .ts noch auf .m3u8 endet. */
fun alternateContainerUrl(url: String): String? {
    val end = url.indexOfAny(charArrayOf('?', '#')).let { if (it < 0) url.length else it }
    val path = url.substring(0, end)
    val swapped = when {
        path.endsWith(".ts", ignoreCase = true) -> path.dropLast(3) + ".m3u8"
        path.endsWith(".m3u8", ignoreCase = true) -> path.dropLast(5) + ".ts"
        else -> return null
    }
    return swapped + url.substring(end)
}
