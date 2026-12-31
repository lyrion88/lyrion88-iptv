package app.iptvplayer.core.playback

/*
 * Zwei Sender zugleich: welches Bild gilt und was eine Taste bewirkt. Stellen sind Plaetze auf dem
 * Bildschirm, 0 ist links.
 */

/** false nur, wenn der Zugang sicher keine zweite Verbindung erlaubt. */
fun allowsSecondStream(maxConnections: Int?): Boolean = maxConnections == null || maxConnections >= 2

enum class DualKey { Left, Right, Up, Down, Ok, Menu, Back }

/** OK geht eine Stufe weiter, Zurueck eine zurueck. */
enum class DualLayout {
    Equal,

    /** Das aktive Bild gross, das andere klein daneben. */
    Focus,

    /** Das aktive Bild fuellt den Fernseher, das andere laeuft verdeckt weiter. */
    Full,
}

/** [failed] je Stelle, ob das Bild aufgegeben hat. */
data class DualState(
    val active: Int,
    val menuOpen: Boolean,
    val infoVisible: Boolean,
    val failed: List<Boolean>,
    val layout: DualLayout = DualLayout.Equal,
)

sealed interface DualCommand {
    data class Select(val position: Int) : DualCommand

    /** Sender des aktiven Bildes wechseln. */
    data class Zap(val step: Int) : DualCommand

    data object ShowInfo : DualCommand
    data object OpenMenu : DualCommand
    data object CloseMenu : DualCommand
    data object Retry : DualCommand

    data class Show(val layout: DualLayout) : DualCommand

    /** Nur das Bild an [position] laeuft weiter, im Vollbild. */
    data class Keep(val position: Int) : DualCommand
}

/** null: die Taste gehoert dem, was den Fokus hat (dem Menue). */
fun dualCommand(key: DualKey, state: DualState): DualCommand? {
    if (state.menuOpen) {
        return if (key == DualKey.Menu || key == DualKey.Back) DualCommand.CloseMenu else null
    }
    val activeFailed = state.failed.getOrElse(state.active) { false }
    val full = state.layout == DualLayout.Full
    return when (key) {
        // Gross gibt es kein links und rechts, beide Tasten holen das andere Bild.
        DualKey.Left -> DualCommand.Select(if (full) 1 - state.active else 0)
        DualKey.Right -> DualCommand.Select(if (full) 1 - state.active else 1)
        DualKey.Up -> DualCommand.Zap(1)
        DualKey.Down -> DualCommand.Zap(-1)
        DualKey.Menu -> DualCommand.OpenMenu
        DualKey.Ok -> when {
            activeFailed -> DualCommand.Retry
            state.layout == DualLayout.Equal -> DualCommand.Show(DualLayout.Focus)
            state.layout == DualLayout.Focus -> DualCommand.Show(DualLayout.Full)
            state.infoVisible -> DualCommand.OpenMenu
            else -> DualCommand.ShowInfo
        }

        DualKey.Back -> when (state.layout) {
            DualLayout.Full -> DualCommand.Show(DualLayout.Focus)
            DualLayout.Focus -> DualCommand.Show(DualLayout.Equal)
            // Ein Bild mit Fehlermeldung bleibt nicht uebrig, solange das andere laeuft.
            DualLayout.Equal -> {
                val other = 1 - state.active
                DualCommand.Keep(if (activeFailed && !state.failed.getOrElse(other) { true }) other else state.active)
            }
        }
    }
}

/**
 * Der naechste Platz in einer Senderliste, [taken] (laeuft schon im anderen Bild) wird uebersprungen.
 * Gibt es keinen anderen, bleibt es bei [index].
 */
fun zapIndex(index: Int, step: Int, size: Int, taken: (Int) -> Boolean): Int {
    var next = index
    repeat(size) {
        next = (next + step).mod(size)
        if (!taken(next)) return next
    }
    return index
}
