package app.iptvplayer.core.picture

/** Anteil des Bildes ohne eingebrannte schwarze Balken, immer mittig. */
data class PictureArea(val width: Float, val height: Float) {
    companion object {
        val Full = PictureArea(1f, 1f)
    }
}

/** [clearEdges]: Das Bild reicht deutlich bis an die Balken. Sonst ist es vielleicht nur eine dunkle Szene. */
data class BarSample(val area: PictureArea, val clearEdges: Boolean)

/** Bildrauschen und Rundung beim Umrechnen von Videoschwarz. */
private const val BLACK = 20

/** Kanten sind nach dem Verkleinern verwaschen, geprueft wird knapp dahinter. */
private const val EDGE_INSET = 2
private const val EDGE_FILL = 0.4f

/** Sucht schwarze Balken in einem Einzelbild aus ARGB-Pixeln. Null, wenn alles schwarz ist. */
fun findBars(pixels: IntArray, width: Int, height: Int): BarSample? {
    fun lit(x: Int, y: Int): Boolean {
        val p = pixels[y * width + x]
        return (2 * (p shr 16 and 255) + 5 * (p shr 8 and 255) + (p and 255)) / 8 > BLACK
    }

    fun rowLit(y: Int): Int = (0 until width).count { lit(it, y) }
    val top = (0 until height).firstOrNull { rowLit(it) > 0 } ?: return null
    val bottom = height - 1 - (height - 1 downTo 0).first { rowLit(it) > 0 }
    fun columnLit(x: Int): Int = (top until height - bottom).count { lit(x, it) }
    val left = (0 until width).first { columnLit(it) > 0 }
    val right = width - 1 - (width - 1 downTo 0).first { columnLit(it) > 0 }

    // Echte Balken sind auf beiden Seiten gleich. Das kleinere Mass schneidet nie Bild weg.
    val barY = minOf(top, bottom)
    val barX = minOf(left, right)
    val contentWidth = width - 2 * barX
    val contentHeight = height - 2 * barY
    val clearRows = barY == 0 || contentHeight > 2 * EDGE_INSET &&
        rowLit(barY + EDGE_INSET) >= contentWidth * EDGE_FILL &&
        rowLit(height - 1 - barY - EDGE_INSET) >= contentWidth * EDGE_FILL
    val clearColumns = barX == 0 || contentWidth > 2 * EDGE_INSET &&
        columnLit(barX + EDGE_INSET) >= contentHeight * EDGE_FILL &&
        columnLit(width - 1 - barX - EDGE_INSET) >= contentHeight * EDGE_FILL
    // Die Randzeile ist nur zum Teil Bild. Sie bliebe als feine schwarze Linie stehen.
    fun share(bar: Int, size: Int) = (size - 2 * if (bar == 0) 0 else bar + 1).toFloat() / size
    return BarSample(
        PictureArea(share(barX, width), share(barY, height)),
        clearRows && clearColumns,
    )
}

private const val TOLERANCE = 0.02f
private const val FIRST_HITS = 4

/** Nach einem Irrtum oder einer Werbepause vorsichtiger, damit das Bild nicht staendig springt. */
private const val LATER_HITS = 15
private const val MISSES = 2
private val PLAUSIBLE = 1.25f..2.8f

/** Selbst 21:9 im 16:9-Bild im 4:3-Bild ist groesser. Kleineres ist ein Logo oder eine Schrifttafel. */
private const val MIN_WIDTH = 0.7f
private const val MIN_HEIGHT = 0.5f

/** Entscheidet ueber mehrere Einzelbilder. Schneidet zoegernd, gibt sofort wieder frei. */
class BarDetector {
    var area = PictureArea.Full
        private set
    private var candidate: PictureArea? = null
    private var hits = 0
    private var needed = FIRST_HITS
    private var outside = 0

    fun reset() {
        area = PictureArea.Full
        candidate = null
        hits = 0
        needed = FIRST_HITS
        outside = 0
    }

    /** [frameAspect] ist das Seitenverhaeltnis des ganzen Bildes samt Balken. */
    fun add(sample: BarSample, frameAspect: Float) {
        val seen = sample.area
        if (seen.width > area.width + TOLERANCE || seen.height > area.height + TOLERANCE) {
            // Bild ausserhalb des Ausschnitts
            if (++outside >= MISSES) {
                reset()
                needed = LATER_HITS
            }
            return
        }
        outside = 0
        if (!sample.clearEdges || seen.width < MIN_WIDTH || seen.height < MIN_HEIGHT) return
        if (frameAspect * seen.width / seen.height !in PLAUSIBLE) return

        val known = candidate
        if (known == null || !known.near(seen)) {
            candidate = seen
            hits = 1
            return
        }
        val union = PictureArea(maxOf(known.width, seen.width), maxOf(known.height, seen.height))
        candidate = union
        if (++hits >= needed) area = union
    }

    private fun PictureArea.near(other: PictureArea) =
        kotlin.math.abs(width - other.width) <= TOLERANCE && kotlin.math.abs(height - other.height) <= TOLERANCE
}
