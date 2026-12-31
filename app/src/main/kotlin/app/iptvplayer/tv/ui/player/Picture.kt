package app.iptvplayer.tv.ui.player

import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.ScaleFactor
import androidx.compose.ui.platform.LocalView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import app.iptvplayer.core.picture.BarDetector
import app.iptvplayer.core.picture.BarSample
import app.iptvplayer.core.picture.CLASSIC
import app.iptvplayer.core.picture.PictureArea
import app.iptvplayer.core.picture.aspectName
import app.iptvplayer.core.picture.findBars
import app.iptvplayer.core.picture.frameAspect
import app.iptvplayer.core.picture.frameSize
import app.iptvplayer.core.picture.startZoom
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

private const val SAMPLE_WIDTH = 320
private const val SAMPLE_HEIGHT = 180
private const val SAMPLE_INTERVAL_MS = 1_000L

/** Manche Geraete geben Bilder der Hardware nicht heraus. Dann bleibt es beim gemeldeten Format. */
private const val MAX_FAILURES = 5

/** Tatsaechliches Seitenverhaeltnis des laufenden Bildes. Nur auf dem Haupt-Thread verwenden. */
internal class PictureState(player: Player) {
    /** Des ganzen Bildes samt eingebrannter Balken, 0 solange unbekannt. */
    var aspect by mutableFloatStateOf(0f)
        private set
    var area by mutableStateOf(PictureArea.Full)
        private set

    val formatName: String?
        get() = if (aspect == 0f) null else aspectName(aspect * area.width / area.height)

    private val detector = BarDetector()
    private var uri: Uri? = player.currentMediaItem?.localConfiguration?.uri

    /** Aendert sich mit jedem neuen Bildinhalt, damit eine laufende Auswertung verworfen wird. */
    var generation = 0
        private set

    init {
        onSize(player.videoSize)
    }

    fun onSize(size: VideoSize) {
        if (size.width == 0 || size.height == 0) return
        val new = frameAspect(size.width, size.height, size.pixelWidthHeightRatio)
        // Eine andere Qualitaetsstufe desselben Senders aendert nichts an den Balken.
        if (abs(new - aspect) < 0.01f) return
        aspect = new
        reset()
    }

    fun onItem(item: MediaItem?) {
        val new = item?.localConfiguration?.uri
        // Nach einer Wiederverbindung bleibt der Ausschnitt, sonst spraenge das Bild.
        if (new == uri) return
        uri = new
        reset()
    }

    fun onSample(bars: BarSample?) {
        if (bars == null || aspect == 0f) return
        detector.add(bars, aspect)
        area = detector.area
    }

    private fun reset() {
        generation++
        detector.reset()
        area = PictureArea.Full
    }

    fun scale(mode: PictureMode, zoomPercent: Int?): ContentScale = when (mode) {
        PictureMode.Original -> ContentScale.Fit
        PictureMode.Wide -> ContentScale.FillBounds
        PictureMode.Classic -> FrameScale(CLASSIC, PictureArea.Full)
        PictureMode.Auto -> if (aspect == 0f) ContentScale.Fit else FrameScale(aspect, area)
        PictureMode.Zoom -> if (aspect == 0f) {
            ContentScale.Crop
        } else {
            FrameScale(aspect, PictureArea.Full, (zoomPercent ?: startZoom(aspect, area)) / 100f)
        }
    }
}

private class FrameScale(
    private val aspect: Float,
    private val area: PictureArea,
    private val zoom: Float = 1f,
) : ContentScale {
    override fun computeScaleFactor(srcSize: Size, dstSize: Size): ScaleFactor {
        val (width, height) = frameSize(dstSize.width, dstSize.height, aspect, area)
        return ScaleFactor(zoom * width / srcSize.width, zoom * height / srcSize.height)
    }
}

/** Sieht sich einmal je Sekunde ein verkleinertes Bild an und sucht darin schwarze Balken. */
@Composable
internal fun WatchPicture(
    player: Player,
    picture: PictureState,
    active: Boolean,
    /** Noetig, sobald mehr als eine Flaeche im Fenster liegt. */
    ownSurface: (() -> SurfaceView?)? = null,
) {
    val root = LocalView.current
    LaunchedEffect(player, picture, active) {
        if (!active) return@LaunchedEffect
        val bitmap = Bitmap.createBitmap(SAMPLE_WIDTH, SAMPLE_HEIGHT, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(SAMPLE_WIDTH * SAMPLE_HEIGHT)
        var failures = 0
        while (failures < MAX_FAILURES) {
            delay(SAMPLE_INTERVAL_MS)
            if (!player.isPlaying) continue
            val surface = if (ownSurface == null) {
                root.findSurface()
            } else {
                ownSurface()?.takeIf { it.holder.surface.isValid }
            } ?: continue
            val generation = picture.generation
            if (!surface.copyTo(bitmap)) {
                failures++
                continue
            }
            failures = 0
            val bars = withContext(Dispatchers.Default) {
                bitmap.getPixels(pixels, 0, SAMPLE_WIDTH, 0, 0, SAMPLE_WIDTH, SAMPLE_HEIGHT)
                findBars(pixels, SAMPLE_WIDTH, SAMPLE_HEIGHT)
            }
            if (generation == picture.generation) picture.onSample(bars)
        }
    }
}

/** Media3 gibt die Flaeche nicht heraus. */
private fun View.findSurface(): SurfaceView? = when (this) {
    is SurfaceView -> takeIf { it.holder.surface.isValid }
    is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findSurface() }
    else -> null
}

private suspend fun SurfaceView.copyTo(bitmap: Bitmap): Boolean = suspendCancellableCoroutine { continuation ->
    try {
        PixelCopy.request(
            this,
            bitmap,
            { result -> if (continuation.isActive) continuation.resume(result == PixelCopy.SUCCESS) },
            Handler(Looper.getMainLooper()),
        )
    } catch (_: IllegalArgumentException) {
        // Die Flaeche wurde gerade abgebaut.
        continuation.resume(false)
    }
}
