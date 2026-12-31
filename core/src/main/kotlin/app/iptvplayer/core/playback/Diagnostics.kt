package app.iptvplayer.core.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

/** Wer schuld war, damit sich "der Anbieter ruckelt" von "das Geraet haengt" trennen laesst. */
enum class DiagnosticOrigin(val title: String) { Provider("Anbieter/Netz"), Device("Gerät/App") }

enum class DiagnosticCause(val origin: DiagnosticOrigin, val text: String) {
    ConnectionClosed(DiagnosticOrigin.Provider, "Der Server hat die Verbindung geschlossen"),
    ConnectionFailed(DiagnosticOrigin.Provider, "Keine Verbindung zum Server"),
    ServerError(DiagnosticOrigin.Provider, "Der Server meldet einen Fehler"),
    Denied(DiagnosticOrigin.Provider, "Der Server hat den Zugriff abgelehnt"),
    NotFound(DiagnosticOrigin.Provider, "Beim Anbieter nicht vorhanden"),
    NoData(DiagnosticOrigin.Provider, "Es kamen keine Daten mehr an"),
    VideoMissing(DiagnosticOrigin.Provider, "Der Anbieter schickte kein Bild mehr"),
    AudioMissing(DiagnosticOrigin.Provider, "Der Anbieter schickte keinen Ton mehr"),
    UnreadableSignal(DiagnosticOrigin.Provider, "Das Signal war nicht lesbar"),
    PlaylistStuck(DiagnosticOrigin.Provider, "Die Wiedergabeliste des Anbieters stand still"),
    BehindLiveWindow(DiagnosticOrigin.Provider, "Zu weit hinter der Wiedergabeliste"),
    Stuttering(DiagnosticOrigin.Provider, "Die Daten kamen wiederholt zu langsam"),
    BehindLive(DiagnosticOrigin.Provider, "Durch Aussetzer weit hinter der Ausstrahlung"),
    TimestampJump(DiagnosticOrigin.Provider, "Zeitsprung im Signal"),
    NetworkLost(DiagnosticOrigin.Provider, "Netzwerk weg"),
    NetworkBack(DiagnosticOrigin.Provider, "Netzwerk wieder da"),
    VideoFrozen(DiagnosticOrigin.Device, "Das Bild stand, obwohl Daten ankamen"),
    AudioFrozen(DiagnosticOrigin.Device, "Der Ton stand, obwohl Daten ankamen"),
    PlaybackFrozen(DiagnosticOrigin.Device, "Die Wiedergabe stand, obwohl Daten ankamen"),
    Decoder(DiagnosticOrigin.Device, "Fehler im Dekoder"),
    AudioOutput(DiagnosticOrigin.Device, "Fehler in der Tonausgabe"),
    Unsupported(DiagnosticOrigin.Device, "Format wird vom Gerät nicht unterstützt"),
    PlayerError(DiagnosticOrigin.Device, "Fehler im Player"),
}

enum class DiagnosticAction(val text: String) {
    None(""),
    Corrected("ausgeglichen"),
    LiveEdge("an die Live-Stelle gesprungen"),
    Restart("neu verbunden"),
    NewPlayer("Player neu aufgebaut"),
    WaitForNetwork("wartet auf das Netz"),
    GiveUp("aufgegeben"),
}

/** Enthaelt bewusst weder Adressen noch Sendernamen oder Zugangsdaten. */
data class DiagnosticEvent(
    val timeMs: Long,
    val cause: DiagnosticCause,
    val action: DiagnosticAction = DiagnosticAction.None,
    val httpStatus: Int? = null,
    val bufferedMs: Long = 0,
    /** Seit dem vorigen Eintrag. */
    val droppedFrames: Int = 0,
) {
    fun summary(): String {
        val details = listOfNotNull(
            httpStatus?.let { "HTTP $it" },
            "Puffer ${String.format(Locale.GERMANY, "%.1f", bufferedMs / 1000f)} s",
            droppedFrames.takeIf { it > 0 }?.let { "$it Bilder verworfen" },
        ).joinToString(", ")
        val then = if (action == DiagnosticAction.None) "" else " – ${action.text}"
        return "${cause.origin.title}: ${cause.text}$then ($details)"
    }
}

data class DiagnosticTotals(val reconnects: Int = 0, val playerRebuilds: Int = 0, val droppedFrames: Int = 0)

/** Die letzten Ereignisse nur im Speicher. Aufrufe sind von jedem Thread aus erlaubt. */
class DiagnosticLog(private val capacity: Int = 50) {
    private val mutableEvents = MutableStateFlow(emptyList<DiagnosticEvent>())
    private val mutableTotals = MutableStateFlow(DiagnosticTotals())

    /** Aelteste zuerst. */
    val events: StateFlow<List<DiagnosticEvent>> = mutableEvents.asStateFlow()
    val totals: StateFlow<DiagnosticTotals> = mutableTotals.asStateFlow()

    fun add(event: DiagnosticEvent) {
        mutableEvents.update { (it + event).takeLast(capacity) }
        mutableTotals.update {
            when (event.action) {
                DiagnosticAction.Restart -> it.copy(reconnects = it.reconnects + 1)
                DiagnosticAction.NewPlayer ->
                    it.copy(reconnects = it.reconnects + 1, playerRebuilds = it.playerRebuilds + 1)
                else -> it
            }
        }
    }

    fun addDroppedFrames(count: Int) {
        mutableTotals.update { it.copy(droppedFrames = it.droppedFrames + count) }
    }
}
