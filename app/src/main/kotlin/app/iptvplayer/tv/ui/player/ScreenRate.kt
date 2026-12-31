package app.iptvplayer.tv.ui.player

import android.content.Context
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalView
import androidx.core.content.edit
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import app.iptvplayer.core.picture.FrameRateMeter
import app.iptvplayer.core.picture.ScreenMode
import app.iptvplayer.core.picture.modeFor
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Langsamer soll die Oberflaeche nicht laufen, und Live auch nicht: beim Umschalten waere der Fernseher staendig schwarz. */
private const val SMOOTH_HZ = 49f

/** So lange wartet ein Film hoechstens auf den Fernseher. */
private const val MAX_WAIT_MS = 6_000L

/** Nach dem Wechsel meldet HDMI erst den Ton ab und rund zwei Sekunden spaeter wieder an. */
private const val AUDIO_LEAVES_MS = 500L
private const val SETTLE_MS = 700L

private const val USUAL_RATE = "usualScreenRate"

/** Haelt den Start einer Datei an, bis der Fernseher auf ihre Bildrate gestellt ist, sonst fehlte der Anfang. */
internal class StartGate {
    @Volatile
    private var openAtMs = 0L

    @Volatile
    private var announced: Float? = null

    /** Kommt auf dem Thread des Players. Danach ist zu, bis [open] kommt oder es zu lange dauert. */
    @Volatile
    var onRate: ((Float) -> Unit)? = null

    val closed: Boolean get() = SystemClock.elapsedRealtime() < openAtMs

    fun open() {
        openAtMs = 0
    }

    fun newSource() {
        announced = null
        open()
    }

    /** Auch nach jedem Spurwechsel, deshalb zaehlt nur eine neue Rate. */
    fun announce(rate: Float) {
        val listener = onRate ?: return
        if (rate == announced) return
        announced = rate
        openAtMs = SystemClock.elapsedRealtime() + MAX_WAIT_MS
        listener(rate)
    }
}

private fun Display.Mode.toScreenMode() = ScreenMode(modeId, physicalWidth, physicalHeight, refreshRate)

private fun Window.preferMode(id: Int) {
    if (attributes.preferredDisplayModeId == id) return
    attributes = attributes.apply { preferredDisplayModeId = id }
}

private fun Context.screenStore() = getSharedPreferences("player", Context.MODE_PRIVATE)

/**
 * Stellt den Fernseher schon beim Start der App auf die Bildrate, die zuletzt fuer Live passte. Sonst wuerde er es
 * erst beim ersten Sender und unterbraeche ihn.
 */
@Suppress("DEPRECATION")
internal fun Window.preferUsualRate() {
    val rate = context.screenStore().getFloat(USUAL_RATE, 0f)
    val display = windowManager.defaultDisplay
    val current = display.mode
    val usual = display.supportedModes.firstOrNull {
        it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight &&
            abs(it.refreshRate - rate) < 0.01f
    }
    preferMode(usual?.modeId ?: 0)
}

/** null der Meldung heisst: Das Geraet kennt sie nicht, dann gibt es auch nichts abzuwarten. */
private fun Context.hdmiAudioReady(): Boolean =
    registerReceiver(null, IntentFilter(AudioManager.ACTION_HDMI_AUDIO_PLUG))
        ?.getIntExtra(AudioManager.EXTRA_AUDIO_PLUG_STATE, 1) != 0

private suspend fun awaitMode(context: Context, display: Display, id: Int) {
    withTimeoutOrNull(MAX_WAIT_MS) {
        while (display.mode.modeId != id) delay(50)
        delay(AUDIO_LEAVES_MS)
        while (!context.hdmiAudioReady()) delay(50)
        delay(SETTLE_MS)
    }
}

/**
 * Stellt den Fernseher auf die Bildrate von [item]: 50 Bilder auf 60 Hz ruckeln, weil jedes fuenfte doppelt so
 * lange steht. Der Fernseher ist dabei kurz schwarz und ohne Ton. Dateien nennen ihre Rate vorab, sie warten mit
 * [gate] so lange. Live (ohne [gate]) nennt keine, dort wird gemessen und das Ergebnis fuer den naechsten Start der
 * App gemerkt.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun MatchScreenRate(player: ExoPlayer, item: Any, enabled: Boolean, gate: StartGate?) {
    val window = LocalActivity.current?.window ?: return
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    DisposableEffect(player, item, enabled, gate) {
        if (!enabled) {
            window.preferMode(0)
            return@DisposableEffect onDispose {}
        }
        val main = Handler(Looper.getMainLooper())
        val meter = FrameRateMeter()
        var watching = true

        /** Kennung des neuen Modus, null, wenn der alte passt. */
        fun adapt(rate: Float, display: Display): Int? {
            val current = display.mode.toScreenMode()
            val mode = modeFor(
                rate, current, display.supportedModes.map { it.toScreenMode() }, if (gate == null) SMOOTH_HZ else 0f,
            )
            Log.i("Wiedergabe", "Bildrate $rate, Fernseher ${current.refreshRate} -> ${mode?.refreshRate}")
            if (gate == null) view.context.screenStore().edit { putFloat(USUAL_RATE, (mode ?: current).refreshRate) }
            if (mode != null) window.preferMode(mode.id)
            return mode?.id
        }
        gate?.onRate = { rate ->
            main.post {
                val display = view.display
                val first = watching
                watching = false
                val mode = if (first && display != null) adapt(rate, display) else null
                if (mode == null || display == null) {
                    gate.open()
                } else {
                    scope.launch {
                        awaitMode(view.context, display, mode)
                        gate.open()
                    }
                }
            }
        }
        val listener = VideoFrameMetadataListener { timeUs, _, _, _ ->
            val rate = meter.add(timeUs) ?: return@VideoFrameMetadataListener
            main.post {
                val display = view.display
                if (!watching || display == null) return@post
                watching = false
                adapt(rate, display)
            }
        }
        player.setVideoFrameMetadataListener(listener)
        onDispose {
            watching = false
            gate?.onRate = null
            gate?.open()
            player.clearVideoFrameMetadataListener(listener)
        }
    }
    DisposableEffect(window) {
        onDispose {
            val chosen = window.attributes.preferredDisplayModeId
            val slow = view.display?.supportedModes?.any { it.modeId == chosen && it.refreshRate < SMOOTH_HZ }
            if (slow != false) window.preferUsualRate()
        }
    }
}
