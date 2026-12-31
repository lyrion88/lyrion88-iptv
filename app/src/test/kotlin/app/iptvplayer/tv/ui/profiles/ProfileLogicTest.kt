package app.iptvplayer.tv.ui.profiles

import app.iptvplayer.core.Profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileLogicTest {
    @Test
    fun `erster Buchstabe wird groß, Umlaute bleiben ganz`() {
        assertEquals("A", initial("  anna"))
        assertEquals("Ö", initial("özlem"))
        // Zerlegt geschrieben: a mit angehängten Punkten.
        assertEquals("A\u0308", initial("a\u0308rger"))
        assertEquals("ß", initial("ßtefan"))
        assertEquals("?", initial("   "))
    }

    @Test
    fun `Emoji aus mehreren Teilen bleiben ganz`() {
        val fox = "\uD83E\uDD8A"
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        val flag = "\uD83C\uDDE9\uD83C\uDDEA"
        val wave = "\uD83D\uDC4B\uD83C\uDFFD"
        assertEquals(fox, initial("$fox Fuchs"))
        assertEquals(family, initial("$family Alle"))
        assertEquals(flag, initial("$flag$flag"))
        assertEquals(wave, initial("${wave}Hallo"))
        assertEquals("❤\uFE0F", initial("❤\uFE0FMama"))
    }

    @Test
    fun `neues Profil bekommt die erste freie Farbe`() {
        fun profiles(vararg colors: Int) = colors.mapIndexed { i, color -> Profile("$i", "p", color) }
        assertEquals(0, freeColor(emptyList()))
        assertEquals(1, freeColor(profiles(0, 2)))
        assertEquals(0, freeColor(profiles(0, 1, 2, 3, 4, 5, 6, 7)))
        assertEquals(1, freeColor(profiles(0, 1, 2, 3, 4, 5, 6, 7, 0)))
    }

    @Test
    fun `neues Profil bekommt die erste unbenutzte Figur`() {
        fun profiles(vararg avatars: String?) = avatars.mapIndexed { i, avatar -> Profile("$i", "p", 0, avatar) }
        assertEquals("orc", freeFigure(profiles(null, Profile.OWN_IMAGE)))
        assertEquals("wizard", freeFigure(profiles("orc", "dragon")))
        val all = ProfileFigure.entries.map { it.id }.toTypedArray()
        assertEquals("orc", freeFigure(profiles(*all)))
    }

    @Test
    fun `Fokus beginnt auf dem aktiven Profil und bleibt nach dem Verschwinden in der Nähe`() {
        val ids = listOf("a", "b", "c")
        assertNull(focusTarget(emptyList(), null, 0, "a"))
        assertEquals("b", focusTarget(ids, null, 0, "b"))
        assertEquals("a", focusTarget(ids, null, 0, "weg"))
        assertEquals("c", focusTarget(ids, "c", 2, "a"))
        assertEquals("c", focusTarget(ids, "weg", 2, "a"))
        assertEquals("c", focusTarget(ids, "weg", 9, "a"))
        assertEquals(MANAGE_KEY, focusTarget(ids, MANAGE_KEY, 0, "a"))
        assertEquals(NEW_KEY, focusTarget(ids, NEW_KEY, 0, "a"))
        assertEquals("p7", focusTarget(List(8) { "p$it" }, NEW_KEY, 0, "p0"))
    }
}
