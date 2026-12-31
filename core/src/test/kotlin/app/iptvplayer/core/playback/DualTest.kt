package app.iptvplayer.core.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DualTest {
    private fun state(
        active: Int = 0,
        menu: Boolean = false,
        info: Boolean = false,
        failed: List<Boolean> = listOf(false, false),
        layout: DualLayout = DualLayout.Equal,
    ) = DualState(active, menu, info, failed, layout)

    @Test
    fun `nur ein sicheres Verbindungslimit von 1 sperrt`() {
        assertFalse(allowsSecondStream(1))
        assertTrue(allowsSecondStream(2))
        assertTrue(allowsSecondStream(5))
        assertTrue(allowsSecondStream(null))
    }

    @Test
    fun `Links und Rechts waehlen, Hoch und Runter schalten um`() {
        assertEquals(DualCommand.Select(0), dualCommand(DualKey.Left, state(active = 1)))
        assertEquals(DualCommand.Select(1), dualCommand(DualKey.Right, state()))
        assertEquals(DualCommand.Zap(1), dualCommand(DualKey.Up, state()))
        assertEquals(DualCommand.Zap(-1), dualCommand(DualKey.Down, state()))
    }

    @Test
    fun `OK geht je eine Stufe weiter, auch wenn die Infos noch stehen`() {
        assertEquals(DualCommand.Show(DualLayout.Focus), dualCommand(DualKey.Ok, state()))
        assertEquals(DualCommand.Show(DualLayout.Focus), dualCommand(DualKey.Ok, state(active = 1, info = true)))
        assertEquals(DualCommand.Show(DualLayout.Full), dualCommand(DualKey.Ok, state(info = true, layout = DualLayout.Focus)))
        assertEquals(DualCommand.OpenMenu, dualCommand(DualKey.Menu, state()))
    }

    @Test
    fun `gross und klein waehlen Links und Rechts nach der Stelle`() {
        for (active in 0..1) {
            assertEquals(DualCommand.Select(0), dualCommand(DualKey.Left, state(active, layout = DualLayout.Focus)))
            assertEquals(DualCommand.Select(1), dualCommand(DualKey.Right, state(active, layout = DualLayout.Focus)))
        }
    }

    @Test
    fun `gross zeigt OK erst die Infos, dann das Menue`() {
        assertEquals(DualCommand.ShowInfo, dualCommand(DualKey.Ok, state(layout = DualLayout.Full)))
        assertEquals(DualCommand.OpenMenu, dualCommand(DualKey.Ok, state(info = true, layout = DualLayout.Full)))
        assertEquals(DualCommand.OpenMenu, dualCommand(DualKey.Menu, state(layout = DualLayout.Full)))
    }

    @Test
    fun `gross wechseln Links und Rechts zum anderen Bild, Hoch und Runter schalten um`() {
        for (key in listOf(DualKey.Left, DualKey.Right)) {
            assertEquals(DualCommand.Select(1), dualCommand(key, state(active = 0, layout = DualLayout.Full)))
            assertEquals(DualCommand.Select(0), dualCommand(key, state(active = 1, layout = DualLayout.Full)))
        }
        assertEquals(DualCommand.Zap(1), dualCommand(DualKey.Up, state(layout = DualLayout.Full)))
    }

    @Test
    fun `nach einem Fehler versucht OK es in beiden Ansichten neu`() {
        val failed = listOf(false, true)
        assertEquals(DualCommand.Retry, dualCommand(DualKey.Ok, state(active = 1, failed = failed)))
        assertEquals(DualCommand.Retry, dualCommand(DualKey.Ok, state(active = 1, failed = failed, layout = DualLayout.Full)))
    }

    @Test
    fun `Zurueck geht je eine Stufe zurueck, mit Menue schliesst es nur das Menue`() {
        assertEquals(DualCommand.Show(DualLayout.Focus), dualCommand(DualKey.Back, state(layout = DualLayout.Full)))
        assertEquals(DualCommand.Show(DualLayout.Equal), dualCommand(DualKey.Back, state(layout = DualLayout.Focus)))
        val failed = state(active = 1, failed = listOf(false, true), layout = DualLayout.Full)
        assertEquals(DualCommand.Show(DualLayout.Focus), dualCommand(DualKey.Back, failed))
        assertEquals(DualCommand.CloseMenu, dualCommand(DualKey.Back, state(menu = true, layout = DualLayout.Full)))
    }

    @Test
    fun `im Menue gehoeren die Tasten dem Menue`() {
        val open = state(menu = true)
        assertEquals(DualCommand.CloseMenu, dualCommand(DualKey.Back, open))
        assertEquals(DualCommand.CloseMenu, dualCommand(DualKey.Menu, open))
        for (key in listOf(DualKey.Left, DualKey.Right, DualKey.Up, DualKey.Down, DualKey.Ok)) {
            assertNull(dualCommand(key, open))
        }
    }

    @Test
    fun `Zurueck behaelt das aktive Bild, aber kein gescheitertes`() {
        assertEquals(DualCommand.Keep(0), dualCommand(DualKey.Back, state()))
        assertEquals(DualCommand.Keep(1), dualCommand(DualKey.Back, state(active = 1)))
        assertEquals(DualCommand.Keep(0), dualCommand(DualKey.Back, state(active = 1, failed = listOf(false, true))))
        assertEquals(DualCommand.Keep(1), dualCommand(DualKey.Back, state(active = 1, failed = listOf(true, true))))
    }

    @Test
    fun `Umschalten ueberspringt den Sender des anderen Bildes`() {
        assertEquals(2, zapIndex(0, 1, 5) { it == 1 })
        assertEquals(4, zapIndex(0, -1, 5) { it == 1 })
        assertEquals(3, zapIndex(0, -1, 5) { it == 4 })
        assertEquals(0, zapIndex(0, 1, 1) { false })
        assertEquals(0, zapIndex(0, 1, 2) { it == 1 })
    }
}
