package app.iptvplayer.core.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryTest {
    private val live = RecoveryRules(live = true, hasAlternate = true)
    private val file = RecoveryRules(live = false)

    private fun delays(rules: RecoveryRules, kind: FailureKind, count: Int): List<RecoveryAction> {
        var state = RecoveryState()
        return List(count) {
            val step = rules.onFailure(state, kind, online = true)
            state = step.state
            step.action
        }
    }

    private fun retry(ms: Long) = RecoveryAction.Retry(ms)

    @Test
    fun `Netzfehler warten immer laenger und dann alle 15 Sekunden`() {
        val expected = listOf(1, 2, 4, 8, 15, 15, 15).map { retry(it * 1000L) }
        for (kind in listOf(FailureKind.Network, FailureKind.Server, FailureKind.EndOfStream, FailureKind.Stall)) {
            assertEquals(expected, delays(live, kind, 7))
        }
    }

    @Test
    fun `stabile Wiedergabe setzt die Wartezeit zurueck`() {
        var state = RecoveryState()
        repeat(4) { state = live.onFailure(state, FailureKind.Network, true).state }
        val step = live.onFailure(state.playing().stable(), FailureKind.Network, true)
        assertEquals(retry(1000), step.action)
    }

    @Test
    fun `nur kurz wieder da setzt nicht zurueck`() {
        val first = live.onFailure(RecoveryState(), FailureKind.EndOfStream, true)
        val second = live.onFailure(first.state.playing(), FailureKind.EndOfStream, true)
        assertEquals(retry(2000), second.action)
    }

    @Test
    fun `ohne Netz wird gewartet und nichts gezaehlt`() {
        val state = RecoveryState(attempts = 2)
        val step = live.onFailure(state, FailureKind.Network, online = false)
        assertEquals(RecoveryAction.WaitForNetwork, step.action)
        assertEquals(state, step.state)
    }

    @Test
    fun `abgelehnt wird nur wenige Male versucht`() {
        assertEquals(
            listOf(retry(2000), retry(5000), retry(10000), RecoveryAction.GiveUp(FailureKind.Denied)),
            delays(live, FailureKind.Denied, 4),
        )
    }

    @Test
    fun `nach laufendem Bild wird laenger auf die Freigabe gewartet`() {
        var state = RecoveryState().playing()
        val actions = List(5) {
            val step = live.onFailure(state, FailureKind.Denied, true)
            state = step.state
            step.action
        }
        assertEquals(
            listOf(retry(2000), retry(5000), retry(10000), retry(15000), RecoveryAction.GiveUp(FailureKind.Denied)),
            actions,
        )
    }

    @Test
    fun `fehlender Sender gibt sofort auf`() {
        assertEquals(listOf(RecoveryAction.GiveUp(FailureKind.NotFound)), delays(live, FailureKind.NotFound, 1))
    }

    @Test
    fun `404 nach laufendem Bild ist eine Stoerung`() {
        val step = live.onFailure(RecoveryState().playing(), FailureKind.NotFound, true)
        assertEquals(retry(1000), step.action)
    }

    @Test
    fun `zweiter Formatfehler probiert einmal die andere Endung`() {
        val first = live.onFailure(RecoveryState(), FailureKind.Format, true)
        assertFalse(first.state.useAlternate)
        val second = live.onFailure(first.state, FailureKind.Format, true)
        assertTrue(second.state.useAlternate)
        // Auch ein 404 auf der anderen Endung fuehrt nur zur urspruenglichen zurueck.
        val third = live.onFailure(second.state, FailureKind.NotFound, true)
        assertFalse(third.state.useAlternate)
        assertTrue(third.action is RecoveryAction.Retry)
        var state = third.state
        repeat(5) {
            val step = live.onFailure(state, FailureKind.Format, true)
            assertFalse(step.state.useAlternate)
            assertTrue(step.action is RecoveryAction.Retry)
            state = step.state
        }
    }

    @Test
    fun `funktionierende andere Endung bleibt`() {
        var state = RecoveryState()
        repeat(2) { state = live.onFailure(state, FailureKind.Format, true).state }
        state = state.playing()
        val step = live.onFailure(state, FailureKind.EndOfStream, true)
        assertTrue(step.state.useAlternate)
        assertTrue(step.state.restarted().useAlternate)
    }

    @Test
    fun `neuer Anlauf vergisst eine erfolglose andere Endung`() {
        var state = RecoveryState()
        repeat(2) { state = live.onFailure(state, FailureKind.Format, true).state }
        val restarted = state.restarted()
        assertFalse(restarted.useAlternate)
        assertFalse(restarted.alternateTried)
        assertEquals(0, restarted.attempts)
    }

    @Test
    fun `kaputte Datei gibt nach drei Versuchen auf`() {
        assertEquals(
            listOf(retry(1000), retry(2000), RecoveryAction.GiveUp(FailureKind.Format)),
            delays(file, FailureKind.Format, 3),
        )
    }

    @Test
    fun `nicht dekodierbar wird nur einmal wiederholt`() {
        assertEquals(
            listOf(retry(1000), RecoveryAction.GiveUp(FailureKind.Unsupported)),
            delays(live, FailureKind.Unsupported, 2),
        )
    }

    @Test
    fun `HTTP-Codes`() {
        for (code in listOf(401, 403, 429, 456, 458)) assertEquals(FailureKind.Denied, failureForHttpStatus(code))
        assertEquals(FailureKind.NotFound, failureForHttpStatus(404))
        assertEquals(FailureKind.Server, failureForHttpStatus(500))
        assertEquals(FailureKind.Server, failureForHttpStatus(503))
    }

    @Test
    fun `andere Endung`() {
        assertEquals("http://h/live/u/p/1.m3u8", alternateContainerUrl("http://h/live/u/p/1.ts"))
        assertEquals("http://h/live/u/p/1.ts?t=a.b", alternateContainerUrl("http://h/live/u/p/1.m3u8?t=a.b"))
        assertNull(alternateContainerUrl("http://h/movie/u/p/1.mkv"))
    }
}
