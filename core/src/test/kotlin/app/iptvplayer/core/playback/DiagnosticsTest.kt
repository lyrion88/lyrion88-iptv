package app.iptvplayer.core.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class DiagnosticsTest {
    @Test
    fun `Zusammenfassung nennt Verursacher, Handlung und Messwerte`() {
        val event = DiagnosticEvent(0, DiagnosticCause.Denied, DiagnosticAction.Restart, 458, 1_500, 12)
        assertEquals(
            "Anbieter/Netz: Der Server hat den Zugriff abgelehnt – neu verbunden " +
                "(HTTP 458, Puffer 1,5 s, 12 Bilder verworfen)",
            event.summary(),
        )
        assertEquals(
            "Gerät/App: Fehler im Dekoder (Puffer 0,0 s)",
            DiagnosticEvent(0, DiagnosticCause.Decoder).summary(),
        )
    }

    @Test
    fun `nur die letzten Eintraege, Summen bleiben`() {
        val log = DiagnosticLog(capacity = 3)
        repeat(5) { log.add(DiagnosticEvent(it.toLong(), DiagnosticCause.NoData, DiagnosticAction.Restart)) }
        log.add(DiagnosticEvent(5, DiagnosticCause.VideoFrozen, DiagnosticAction.NewPlayer))
        log.addDroppedFrames(7)
        assertEquals(listOf(3L, 4L, 5L), log.events.value.map { it.timeMs })
        assertEquals(DiagnosticTotals(reconnects = 6, playerRebuilds = 1, droppedFrames = 7), log.totals.value)
    }
}
