package app.iptvplayer.tv.ui.player

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import app.iptvplayer.core.picture.usualRate

/** Verraet weder Geraet noch App-Version. Manche Anbieter verlangen einen bestimmten Wert. */
const val DEFAULT_USER_AGENT = "IPTVPlayer"

/*
 * NON_IDR_KEYFRAMES: Manche Sender liefern keine IDR-Bilder, ohne das Flag bliebe das Bild schwarz.
 * DETECT_ACCESS_UNITS: Manche Sender lassen die Bildtrenner (AUD) weg, dann werden sonst Bilder vermischt.
 */
private const val TS_FLAGS = DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
    DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS

private const val MIB = 1024 * 1024

/** Ziel fuer den Live-Puffer. Zwei Player teilen ihn sich. */
private const val LIVE_BUFFER_BYTES = 32 * MIB

private const val TRACK_CHANGE_MS = 1_500L
private const val TRACK_CHANGE_BUFFER_US = 250_000L

private val AUDIO_ATTRIBUTES = AudioAttributes.Builder()
    .setUsage(C.USAGE_MEDIA)
    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
    .build()

/*
 * Stellt sich der Fernseher um oder geht die Soundbar an, ist HDMI kurz weg und Dolby oder DTS wird so lange
 * dekodiert. Danach soll wieder durchgereicht werden.
 */
@OptIn(UnstableApi::class)
private val trackParameters = DefaultTrackSelector.Parameters.Builder()
    .setAllowInvalidateSelectionsOnRendererCapabilitiesChange(true)
    .build()

/**
 * Ein ExoPlayer samt seiner Verbindungen. [live] bestimmt Puffer und Wiederholungen. Ein [second] Player laeuft
 * neben einem anderen: ohne Audiofokus, stumm und ohne Ausweichen auf Software-Dekoder, das den ersten ausbremste.
 */
@OptIn(UnstableApi::class)
internal class StreamPlayer(
    private val context: Context,
    userAgent: String,
    private val live: Boolean,
    private var second: Boolean = false,
) {
    val connections = StreamConnections()
    val signal = SignalCount()
    val tuning = AudioTuning.get(context)
    private val dataSources = DefaultDataSource.Factory(context, StreamDataSource.Factory(connections, userAgent))

    /** Nur bei Dateien in Gebrauch. */
    val startGate = StartGate()

    private var audible = !second

    /** Deckel fuer den Live-Puffer, gilt auch fuer den laufenden Player. */
    @Volatile
    private var bufferBytes = if (second) LIVE_BUFFER_BYTES / 2 else LIVE_BUFFER_BYTES

    var exo: ExoPlayer
        private set

    init {
        RedactingLogger.install()
        exo = build()
    }

    /** Verwirft den Player samt Dekodern. Spur-, Tempo- und Wiedergabewahl bleiben. */
    fun rebuild(): ExoPlayer {
        val old = exo
        val parameters = old.trackSelectionParameters
        val speed = old.playbackParameters
        val play = old.playWhenReady
        old.release()
        exo = build().apply {
            trackSelectionParameters = parameters
            playbackParameters = speed
            playWhenReady = play
        }
        return exo
    }

    /** Teilt sich den Speicher mit einem zweiten Player. Danach ist er wieder ein gewoehnlicher. */
    fun setShared(shared: Boolean) {
        if (!shared) second = false
        bufferBytes = if (shared) LIVE_BUFFER_BYTES / 2 else LIVE_BUFFER_BYTES
    }

    /** Der Audiofokus folgt dem hoerbaren Player, sonst naehmen sich zwei ihn gegenseitig weg. */
    fun setAudible(value: Boolean) {
        audible = value
        exo.setAudioAttributes(AUDIO_ATTRIBUTES, value)
        exo.volume = if (value) 1f else 0f
    }

    private fun build(): ExoPlayer =
        ExoPlayer.Builder(context)
            .setRenderersFactory(
                AudioRenderersFactory(context, tuning).setEnableDecoderFallback(!second),
            )
            .setTrackSelector(DefaultTrackSelector(context, trackParameters))
            .setLoadControl(loadControl())
            .setAudioAttributes(AUDIO_ATTRIBUTES, audible)
            .build()
            .apply {
                playWhenReady = true
                if (!audible) volume = 0f
            }

    /*
     * Die Puffer liegen im Java-Heap, die Voreinstellung (bis 140 MB) ist fuer 2-GB-Sticks zu gross.
     * Live: Start nach 1 s, nach einem Aussetzer 3 s sammeln, damit es nicht sofort wieder stockt. Minimum
     * und Maximum sind gleich, weil ein TS-Server die Verbindung kappen kann, wenn man nicht mehr liest.
     * 32 MiB sind rund 30 s bei FHD und 10 s bei UHD. Dateien: mehr Vorrat und 10 s Ruecklauf ohne neue
     * Verbindung.
     */
    private fun loadControl(): LoadControl {
        val builder = DefaultLoadControl.Builder().setPrioritizeTimeOverSizeThresholds(false)
        if (live) {
            val allocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE)
            builder.setBufferDurationsMs(30_000, 30_000, 1_000, 3_000)
                .setTargetBufferBytes(LIVE_BUFFER_BYTES)
                .setAllocator(allocator)
            return CappedLoadControl(builder.build(), allocator) { bufferBytes }
        }
        builder.setBufferDurationsMs(30_000, 60_000, 1_500, 4_000)
            .setTargetBufferBytes(48 * MIB)
            .setBackBuffer(10_000, true)
        return GatedLoadControl(builder.build(), startGate)
    }

    /** Jede Wiedergabe bekommt eine neue Quelle, weil die Wiederholungsregel von der Art abhaengt. */
    fun mediaSource(url: String, onTimestampJump: () -> Unit): MediaSource {
        startGate.newSource()
        val item = MediaItem.fromUri(url)
        val hls = isHls(url)
        // Ein TS-Stream laesst sich nicht fortsetzen, dort entscheidet allein die Wiederverbindung.
        val policy = StreamErrorPolicy(retry = hls || !live)
        return if (hls) {
            HlsMediaSource.Factory(dataSources)
                .setExtractorFactory(
                    DefaultHlsExtractorFactory(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES, true),
                )
                .setLoadErrorHandlingPolicy(policy)
                .createMediaSource(item)
        } else {
            val extractors = DefaultExtractorsFactory().setTsExtractorFlags(TS_FLAGS)
            DefaultMediaSourceFactory(
                dataSources,
                // Zeitstempel nur bei Live glaetten, eine Datei braucht ihre echte Zeitachse zum Spulen.
                if (live) SmoothingExtractors(extractors, signal, onTimestampJump) else extractors,
            )
                .setLoadErrorHandlingPolicy(policy)
                .createMediaSource(item)
        }
    }
}

/** Reicht alles weiter. Ausgeschrieben, weil `by` die Vorgaben einer Java-Schnittstelle nicht mitnimmt. */
@OptIn(UnstableApi::class)
private open class WrappedLoadControl(private val base: DefaultLoadControl) : LoadControl {
    override fun onPrepared(playerId: PlayerId) = base.onPrepared(playerId)

    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>,
    ) = base.onTracksSelected(parameters, trackGroups, trackSelections)

    override fun onStopped(playerId: PlayerId) = base.onStopped(playerId)

    override fun onReleased(playerId: PlayerId) = base.onReleased(playerId)

    override fun getAllocator(playerId: PlayerId): Allocator = base.getAllocator(playerId)

    override fun getBackBufferDurationUs(playerId: PlayerId) = base.getBackBufferDurationUs(playerId)

    override fun retainBackBufferFromKeyframe(playerId: PlayerId) = base.retainBackBufferFromKeyframe(playerId)

    override fun shouldContinueLoading(parameters: LoadControl.Parameters) = base.shouldContinueLoading(parameters)

    override fun shouldStartPlayback(parameters: LoadControl.Parameters) = base.shouldStartPlayback(parameters)

    override fun shouldContinuePreloading(
        playerId: PlayerId,
        timeline: Timeline,
        mediaPeriodId: MediaSource.MediaPeriodId,
        bufferedDurationUs: Long,
    ) = base.shouldContinuePreloading(playerId, timeline, mediaPeriodId, bufferedDurationUs)
}

/** So viel darf sich ansammeln, waehrend ein Film auf den Fernseher wartet. */
private const val WAITING_BUFFER_BYTES = 72 * MIB

/** Laedt schon, beginnt aber erst, wenn der Fernseher so weit ist, siehe [StartGate]. */
@OptIn(UnstableApi::class)
private class GatedLoadControl(base: DefaultLoadControl, private val gate: StartGate) : WrappedLoadControl(base) {
    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>,
    ) {
        super.onTracksSelected(parameters, trackGroups, trackSelections)
        trackSelections.firstNotNullOfOrNull { it?.selectedFormat?.let { format -> usualRate(format.frameRate) } }
            ?.let(gate::announce)
    }

    // Ist der Puffer voll und das Laden ruht, beginnt der Player, ohne noch einmal zu fragen.
    override fun shouldContinueLoading(parameters: LoadControl.Parameters) =
        super.shouldContinueLoading(parameters) ||
            gate.closed && getAllocator(parameters.playerId).totalBytesAllocated < WAITING_BUFFER_BYTES

    override fun shouldStartPlayback(parameters: LoadControl.Parameters) =
        super.shouldStartPlayback(parameters) && !gate.closed
}

/**
 * [DefaultLoadControl] legt sein Ziel beim Bau fest. Hier laesst es sich im laufenden Betrieb senken, weil ein
 * zweites Bild dazukommt, ohne dass das erste neu gebaut oder verbunden werden muss.
 */
@OptIn(UnstableApi::class)
private class CappedLoadControl(
    base: DefaultLoadControl,
    private val allocator: DefaultAllocator,
    private val limit: () -> Int,
) : WrappedLoadControl(base) {
    private var tracksSelectedAtMs = 0L

    private fun full() = allocator.totalBytesAllocated >= limit()

    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>,
    ) {
        tracksSelectedAtMs = SystemClock.elapsedRealtime()
        super.onTracksSelected(parameters, trackGroups, trackSelections)
    }

    // Erst fragen: DefaultLoadControl fuehrt darin seinen eigenen Zustand nach.
    override fun shouldContinueLoading(parameters: LoadControl.Parameters) =
        super.shouldContinueLoading(parameters) && !full()

    override fun shouldStartPlayback(parameters: LoadControl.Parameters) =
        super.shouldStartPlayback(parameters) || full() || onlyTrackChange(parameters)

    /**
     * Eine zugeschaltete Tonspur ist im ersten Moment leer, das zaehlt fuer den Player als Aussetzer. Er wuerde
     * das Bild anhalten, bis der Vorrat fuer echte Aussetzer da ist, bei Live in Echtzeit also sekundenlang.
     */
    private fun onlyTrackChange(parameters: LoadControl.Parameters) = parameters.rebuffering &&
        SystemClock.elapsedRealtime() - tracksSelectedAtMs < TRACK_CHANGE_MS &&
        parameters.bufferedDurationUs >= TRACK_CHANGE_BUFFER_US
}

@OptIn(UnstableApi::class)
internal fun isHls(url: String): Boolean =
    Util.inferContentType(MediaItem.fromUri(url).localConfiguration!!.uri) == C.CONTENT_TYPE_HLS

@OptIn(UnstableApi::class)
private class StreamErrorPolicy(private val retry: Boolean) : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        // Abgelehnte Anfragen nicht in schneller Folge wiederholen, das entscheidet die Wiederverbindung.
        val status = (loadErrorInfo.exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        if (!retry || status in setOf(401, 403, 429, 456, 458)) return C.TIME_UNSET
        return super.getRetryDelayMsFor(loadErrorInfo)
    }
}
