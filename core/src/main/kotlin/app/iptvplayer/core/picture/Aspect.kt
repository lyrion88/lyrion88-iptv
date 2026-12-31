package app.iptvplayer.core.picture

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

const val WIDE = 16f / 9f
const val CLASSIC = 4f / 3f

/**
 * Seitenverhaeltnis des ganzen Bildes. SD-Bilder wie 720 x 576 sind immer verzerrt gespeichert. Fehlt die Angabe
 * dazu ([pixelRatio] 1), sind sie heute fast immer 16:9.
 */
fun frameAspect(width: Int, height: Int, pixelRatio: Float): Float {
    val aspect = width * pixelRatio / height
    val sd = (height == 576 || height == 480) && width in 352..720
    val undeclared = sd && pixelRatio == 1f && abs(aspect - CLASSIC) > 0.02f && abs(aspect - WIDE) > 0.02f
    return if (undeclared) WIDE else aspect
}

const val ZOOM_STEP = 5
val ZOOM_RANGE = 100..200

/** Darunter ist ein Zoom auf dem Fernseher kaum zu sehen. */
private const val VISIBLE_ZOOM = 115

/**
 * Womit der Zoom beginnt, in Prozent des ganz sichtbaren Bildes: so gross, dass er den Fernseher fuellt. Tut das
 * Bild das schon, trotzdem sichtbar groesser.
 */
fun startZoom(aspect: Float, area: PictureArea): Int {
    if (aspect <= 0f) return VISIBLE_ZOOM
    val filled = frameSize(16f, 9f, aspect, area, fill = true).second / frameSize(16f, 9f, aspect).second * 100
    val steps = ceil((filled - 0.5f) / ZOOM_STEP).toInt()
    return (steps * ZOOM_STEP).coerceIn(VISIBLE_ZOOM, ZOOM_RANGE.last)
}

/** Uebliche Bezeichnung, sonst "1,55:1". */
fun aspectName(aspect: Float): String = when (aspect) {
    in 1.24f..1.42f -> "4:3"
    in 1.70f..1.81f -> "16:9"
    in 2.25f..2.48f -> "21:9"
    else -> String.format(Locale.GERMANY, "%.2f:1", aspect).replace(",00:1", ":1")
}

/**
 * Groesse des ganzen Bildes samt Balken, damit [area] in das Fenster passt ([fill] false) oder es ausfuellt.
 * Was uebersteht, liegt ausserhalb des Fensters.
 */
fun frameSize(
    windowWidth: Float,
    windowHeight: Float,
    aspect: Float,
    area: PictureArea = PictureArea.Full,
    fill: Boolean = false,
): Pair<Float, Float> {
    val byHeight = windowHeight / area.height
    val byWidth = windowWidth / (aspect * area.width)
    val height = if (fill) maxOf(byHeight, byWidth) else minOf(byHeight, byWidth)
    return height * aspect to height
}
