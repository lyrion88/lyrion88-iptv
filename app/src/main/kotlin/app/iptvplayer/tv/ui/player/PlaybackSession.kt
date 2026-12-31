package app.iptvplayer.tv.ui.player

import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.decoder.DecoderException
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import app.iptvplayer.core.playback.DiagnosticAction
import app.iptvplayer.core.playback.DiagnosticCause
import app.iptvplayer.core.playback.DiagnosticEvent
import app.iptvplayer.core.playback.DiagnosticLog
import app.iptvplayer.core.playback.FailureKind
import app.iptvplayer.core.playback.Hang
import app.iptvplayer.core.playback.PlayerPhase
import app.iptvplayer.core.playback.PlayerSample
import app.iptvplayer.core.playback.RecoveryAction
import app.iptvplayer.core.playback.RecoveryRules
import app.iptvplayer.core.playback.RecoveryState
import app.iptvplayer.core.playback.RecoveryStep
import app.iptvplayer.core.playback.RestartLevel
import app.iptvplayer.core.playback.Verdict
import app.iptvplayer.core.playback.Watchdog
import app.iptvplayer.core.playback.alternateContainerUrl
import app.iptvplayer.core.playback.endedEarly
import app.iptvplayer.core.playback.restartLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Zeit zum Schliessen der alten Verbindung. Fasst zugleich schnelles Durchschalten zusammen. */
private const val CLOSE_PAUSE_MS = 250L

private const val TICK_MS = 1_000L

/** Gleiche Meldungen ohne eigene Folge nicht oefter festhalten, sonst verdraengen sie alles andere. */
private const val REPEAT_NOTE_MS = 30_000L

private const val TAG = "Wiedergabe"

/** Die letzten Ereignisse beider Player, fuer die Einstellungen. */
val playbackDiagnostics = DiagnosticLog()

internal sealed interface PlaybackStatus {
    data object Ok : PlaybackStatus
    data object Reconnecting : PlaybackStatus
    data object Offline : PlaybackStatus
    data class Failed(val reason: FailureKind) : PlaybackStatus
}

/** Was bis zu einem Zeitpunkt ankam und verarbeitet wurde. */
private class Progressed(
    val bytes: Long,
    val videoReceived: Long,
    val audioReceived: Long,
    val videoQueued: Int,
    val audioQueued: Int,
)

/**
 * Haelt genau eine Verbindung: schliesst die alte, wartet kurz und baut erst dann die naechste auf.
 * Gemeldete Fehler und stilles Haengen ([Watchdog]) beantwortet sie nach den Regeln aus [RecoveryRules].
 */
@OptIn(UnstableApi::class)
internal class PlaybackSession(
    private val stream: StreamPlayer,
    private val scope: CoroutineScope,
    private val live: Boolean,
    /** Kommt neben einer laufenden Wiedergabe dazu: stumm, und bei Ablehnung wird nicht lange nachgefragt. */
    second: Boolean = false,
) : Player.Listener {
    /** Wechselt, wenn der Player neu aufgebaut wird. */
    var player: ExoPlayer by mutableStateOf(stream.exo)
        private set

    var status by mutableStateOf<PlaybackStatus>(PlaybackStatus.Ok)
        private set
    var buffering by mutableStateOf(false)
        private set
    var paused by mutableStateOf(false)
        private set

    /** Eine Datei wurde bis zum Ende gespielt. */
    var ended by mutableStateOf(false)
        private set

    /** 0, solange die Laenge unbekannt ist. */
    var durationMs by mutableLongStateOf(0L)
        private set

    /** Null, solange kein Ton laeuft. */
    var audioRoute by mutableStateOf<AudioRoute?>(null)
        private set
    private var audioDecoder = ""

    private var url: String? = null
    private var hls = false
    private var startMs = 0L
    private var rules = RecoveryRules(live)
    private var recovery = RecoveryState()
    private var online = true

    /** Die Quelle ist geladen, Meldungen des Players gelten. */
    private var active = false
    // Beim zweiten Player gibt es von Anfang an die Pause, damit eine eben geschlossene Verbindung frei ist.
    private var connectedBefore = second
    private var suspended = false
    private var audible = !second

    /** Der zweite Stream lief noch nie. Dann ist eher die Grenze von Zugang oder Geraet erreicht. */
    var probing = second
        private set
    private var rebuildPending = false
    private var connectJob: Job? = null
    private var tickJob: Job? = null

    private val watchdog = Watchdog(live)
    private val history = ArrayDeque<Progressed>()
    private var droppedSinceEvent = 0
    private val noted = HashMap<DiagnosticCause, Long>()

    val startGate: StartGate get() = stream.startGate

    val positionMs: Long get() = if (active) player.currentPosition else startMs

    private val analytics = object : AnalyticsListener {
        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            droppedSinceEvent += droppedFrames
            playbackDiagnostics.addDroppedFrames(droppedFrames)
        }

        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            audioDecoder = decoderName
        }

        override fun onAudioTrackInitialized(
            eventTime: AnalyticsListener.EventTime,
            audioTrackConfig: AudioSink.AudioTrackConfig,
        ) {
            val route = when {
                !Util.isEncodingLinearPcm(audioTrackConfig.encoding) -> AudioRoute.Passthrough
                audioDecoder.startsWith("ffmpeg") -> AudioRoute.Bundled
                else -> AudioRoute.Device
            }
            if (route != audioRoute) Log.i(TAG, "Tonweg $route")
            audioRoute = route
        }

        override fun onAudioDisabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
            audioRoute = null
        }

        // Diese Fehler faengt der Player selbst ab. Sie werden nur festgehalten.
        override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) =
            // Ein Sprung im Ton kommt aus dem Signal, die Ausgabe richtet sich selbst neu aus.
            if (audioSinkError is AudioSink.UnexpectedDiscontinuityException) {
                note(DiagnosticCause.TimestampJump, DiagnosticAction.Corrected)
            } else {
                note(DiagnosticCause.AudioOutput)
            }

        override fun onAudioCodecError(eventTime: AnalyticsListener.EventTime, audioCodecError: Exception) =
            note(DiagnosticCause.Decoder)

        override fun onVideoCodecError(eventTime: AnalyticsListener.EventTime, videoCodecError: Exception) =
            note(DiagnosticCause.Decoder)
    }

    init {
        attach()
        if (second) applyAudioTrack()
    }

    fun open(url: String, startMs: Long = 0) {
        disconnect()
        this.url = url
        this.startMs = startMs
        hls = isHls(url)
        rules = RecoveryRules(live, hasAlternate = live && alternateContainerUrl(url) != null)
        recovery = RecoveryState()
        watchdog.newTitle()
        ended = false
        durationMs = 0
        status = PlaybackStatus.Ok
        player.playWhenReady = true
        connect()
    }

    /** Nur ein Player ist hoerbar. Die Verbindung bleibt dabei bestehen. */
    fun setAudible(value: Boolean) {
        audible = value
        stream.setAudible(value)
        applyAudioTrack()
        // Ein Entzug des Audiofokus kann angehalten haben, Live laeuft aber immer.
        if (live) player.playWhenReady = true
    }

    fun setShared(shared: Boolean) {
        if (!shared) probing = false
        stream.setShared(shared)
    }

    /** Beschraenkt die Bildgroesse, wo der Anbieter mehrere Stufen liefert. 0 hebt das auf. */
    fun setMaxVideoSize(width: Int, height: Int) {
        val current = player.trackSelectionParameters
        val maxWidth = if (width == 0) Int.MAX_VALUE else width
        val maxHeight = if (height == 0) Int.MAX_VALUE else height
        if (current.maxVideoWidth == maxWidth && current.maxVideoHeight == maxHeight) return
        player.trackSelectionParameters = current.buildUpon().setMaxVideoSize(maxWidth, maxHeight).build()
    }

    /*
     * Stumm heisst: Tonspur abgewaehlt. Lautstaerke 0 wirkt bei durchgereichtem Dolby nicht, und dafuer gibt es
     * nur einen Ausgang. Ohne Bild (Radio) braeche das Abwaehlen aber das Laden ab, dort bleibt es bei Lautstaerke 0.
     */
    private fun applyAudioTrack(tracks: Tracks = player.currentTracks) {
        val radio = !tracks.isEmpty && !tracks.containsType(C.TRACK_TYPE_VIDEO)
        val disable = !audible && !radio
        val current = player.trackSelectionParameters
        if ((C.TRACK_TYPE_AUDIO in current.disabledTrackTypes) == disable) return
        player.trackSelectionParameters =
            current.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, disable).build()
    }

    fun setPlaying(playing: Boolean) {
        player.playWhenReady = playing
    }

    fun seekTo(positionMs: Long) {
        ended = false
        watchdog.reset()
        if (active) player.seekTo(positionMs) else startMs = positionMs
    }

    /** Auf Wunsch sofort neu versuchen. */
    fun retry() {
        recovery = recovery.restarted()
        status = PlaybackStatus.Ok
        player.playWhenReady = true
        connect()
    }

    fun setOnline(value: Boolean) {
        if (online == value) return
        online = value
        Log.i(TAG, if (value) "Netz da" else "Netz weg")
        record(if (value) DiagnosticCause.NetworkBack else DiagnosticCause.NetworkLost)
        val waiting = status == PlaybackStatus.Offline || status == PlaybackStatus.Reconnecting && !active
        if (!waiting) return
        if (value) {
            recovery = recovery.restarted()
            status = PlaybackStatus.Reconnecting
            connect(delayMs = 1_000)
        } else {
            connectJob?.cancel()
            status = PlaybackStatus.Offline
        }
    }

    /** Im Hintergrund keine Verbindung offen halten. */
    fun suspend() {
        suspended = true
        disconnect()
    }

    fun resume() {
        if (!suspended) return
        suspended = false
        // Ein Film laeuft nach der Rueckkehr nicht von selbst weiter. Live schon, auch wenn inzwischen eine
        // andere App den Ton hatte und der Player deshalb angehalten wurde.
        player.playWhenReady = live
        if (status is PlaybackStatus.Failed || url == null || ended) return
        recovery = recovery.restarted()
        status = PlaybackStatus.Ok
        connect()
    }

    fun release() {
        suspended = true
        disconnect()
        detach()
        player.release()
        stream.connections.abortAll()
    }

    private fun attach() {
        player.addListener(this)
        player.addAnalyticsListener(analytics)
    }

    private fun detach() {
        player.removeListener(this)
        player.removeAnalyticsListener(analytics)
    }

    private fun disconnect() {
        connectJob?.cancel()
        tickJob?.cancel()
        if (active) {
            startMs = player.currentPosition
            active = false
        }
        player.stop()
        stream.connections.abortAll()
    }

    private fun connect(delayMs: Long = 0) {
        disconnect()
        val address = url ?: return
        if (suspended) return
        connectJob = scope.launch {
            if (connectedBefore) delay(maxOf(delayMs, CLOSE_PAUSE_MS))
            // Nochmal, falls der alte Lader erst nach dem ersten Abbruch gestartet ist.
            stream.connections.abortAll()
            stream.connections.awaitClosed()
            if (rebuildPending) {
                rebuildPending = false
                detach()
                player = stream.rebuild()
                attach()
            }
            val target = if (recovery.useAlternate) alternateContainerUrl(address) ?: address else address
            hls = isHls(target)
            player.setMediaSource(
                stream.mediaSource(target) { note(DiagnosticCause.TimestampJump, DiagnosticAction.Corrected) },
                if (live) C.TIME_UNSET else startMs,
            )
            active = true
            connectedBefore = true
            player.prepare()
            startWatching()
        }
    }

    private fun startWatching() {
        watchdog.reconnected()
        history.clear()
        tickJob?.cancel()
        tickJob = scope.launch {
            var ticks = 0
            while (true) {
                delay(TICK_MS)
                if (!active) continue
                tick()
                if (++ticks % 60 == 0) logStatistics()
            }
        }
    }

    private fun counters(value: DecoderCounters?) = value?.also { it.ensureUpdated() }

    private fun tick() {
        val video = counters(player.videoDecoderCounters)
        val audio = counters(player.audioDecoderCounters)
        val tracks = player.currentTracks
        history.addLast(
            Progressed(
                stream.connections.received.get(),
                stream.signal.video.get(),
                stream.signal.audio.get(),
                video?.queuedInputBufferCount ?: 0,
                audio?.queuedInputBufferCount ?: 0,
            ),
        )
        while (history.size > 6) history.removeFirst()

        val sample = PlayerSample(
            nowMs = SystemClock.elapsedRealtime(),
            phase = when (player.playbackState) {
                Player.STATE_BUFFERING -> PlayerPhase.Buffering
                Player.STATE_READY -> PlayerPhase.Ready
                else -> PlayerPhase.Other
            },
            playing = player.playWhenReady &&
                player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE,
            positionMs = player.currentPosition,
            durationMs = if (live) 0 else durationMs,
            videoSelected = tracks.isTypeSelected(C.TRACK_TYPE_VIDEO),
            renderedVideo = video?.renderedOutputBufferCount ?: 0,
            audioSelected = tracks.isTypeSelected(C.TRACK_TYPE_AUDIO),
            renderedAudio = audio?.renderedOutputBufferCount ?: 0,
        )
        when (val verdict = watchdog.sample(sample)) {
            Verdict.None -> Unit
            Verdict.Stable -> recovery = recovery.stable()
            is Verdict.Stuck -> onHang(verdict.hang, sample)
        }
    }

    /** Entscheidet, ob der Anbieter nichts mehr schickt oder das Geraet nichts daraus macht. */
    private fun onHang(hang: Hang, sample: PlayerSample) {
        val old = history.first()
        val new = history.last()
        // Ohne Zaehlung beim Auspacken (HLS, Dateien) gilt, was der Dekoder bekommen hat. Nimmt er nichts
        // an, obwohl der Puffer gefuellt ist, liegt es nicht am Anbieter.
        val counted = new.videoReceived + new.audioReceived > 0
        val stocked = player.totalBufferedDuration > 2_000
        val videoArrives =
            if (counted) new.videoReceived > old.videoReceived else stocked || new.videoQueued != old.videoQueued
        val audioArrives =
            if (counted) new.audioReceived > old.audioReceived else stocked || new.audioQueued != old.audioQueued

        val cause = when (hang) {
            Hang.Buffering -> when {
                player.totalBufferedDuration > 5_000 -> DiagnosticCause.PlaybackFrozen
                new.bytes - old.bytes < 4_096 -> DiagnosticCause.NoData
                counted && sample.videoSelected && !videoArrives -> DiagnosticCause.VideoMissing
                counted && sample.audioSelected && !audioArrives -> DiagnosticCause.AudioMissing
                counted -> DiagnosticCause.PlaybackFrozen
                else -> DiagnosticCause.NoData
            }

            Hang.Stuttering -> DiagnosticCause.Stuttering
            Hang.Position -> DiagnosticCause.PlaybackFrozen
            Hang.Video -> if (videoArrives) DiagnosticCause.VideoFrozen else DiagnosticCause.VideoMissing
            Hang.Audio -> if (audioArrives) DiagnosticCause.AudioFrozen else DiagnosticCause.AudioMissing
            Hang.BehindLive -> DiagnosticCause.BehindLive
        }
        val kind = when {
            hang == Hang.BehindLive -> FailureKind.Behind
            hang == Hang.Stuttering -> FailureKind.Stall
            cause == DiagnosticCause.PlaybackFrozen -> FailureKind.Frozen
            cause == DiagnosticCause.VideoFrozen || cause == DiagnosticCause.AudioFrozen -> FailureKind.Frozen
            else -> FailureKind.Stall
        }
        if (cause == DiagnosticCause.AudioFrozen && audioRoute == AudioRoute.Device) {
            player.audioFormat?.sampleMimeType?.let(stream.tuning::avoidDecoder)
        }
        fail(kind, cause)
    }

    /** Scheitert ein Tonweg, nimmt schon der naechste Versuch einen anderen. */
    private fun avoidAudioRoute(error: PlaybackException) {
        val refused = error.causes.firstNotNullOfOrNull {
            (it as? AudioSink.InitializationException)?.format ?: (it as? AudioSink.WriteException)?.format
        }?.sampleMimeType
        if (refused != null) {
            if (refused != MimeTypes.AUDIO_RAW) stream.tuning.passthroughFailed(refused)
            return
        }
        val mime = (error as? ExoPlaybackException)?.rendererFormat?.sampleMimeType ?: return
        val decoder = error.failureKind() == FailureKind.Decoder && error.causes.none { it is DecoderException }
        if (decoder && MimeTypes.isAudio(mime)) stream.tuning.avoidDecoder(mime)
    }

    private fun fail(kind: FailureKind, cause: DiagnosticCause, httpStatus: Int? = null) {
        tickJob?.cancel()
        val buffered = if (active) player.totalBufferedDuration else 0
        val level = restartLevel(kind, recovery.attempts, hls)
        var step = rules.onFailure(recovery, kind, online)
        // Fehlt ein zweiter Dekoder oder lehnt der Server ab, hilft Wiederholen kaum und stoert nur das erste Bild.
        val hopeless = probing && online &&
            (kind == FailureKind.Decoder || kind == FailureKind.Unsupported ||
                kind == FailureKind.Denied && recovery.deniedAttempts >= 1)
        if (hopeless) step = RecoveryStep(recovery, RecoveryAction.GiveUp(kind))
        recovery = step.state

        val taken = when (val action = step.action) {
            is RecoveryAction.Retry -> if (level == RestartLevel.LiveEdge && active) {
                player.seekToDefaultPosition()
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                startWatching()
                DiagnosticAction.LiveEdge
            } else {
                if (level == RestartLevel.NewPlayer) rebuildPending = true
                status = PlaybackStatus.Reconnecting
                connect(action.delayMs)
                if (rebuildPending) DiagnosticAction.NewPlayer else DiagnosticAction.Restart
            }

            RecoveryAction.WaitForNetwork -> {
                status = PlaybackStatus.Offline
                disconnect()
                DiagnosticAction.WaitForNetwork
            }

            is RecoveryAction.GiveUp -> {
                status = PlaybackStatus.Failed(action.reason)
                disconnect()
                DiagnosticAction.GiveUp
            }
        }
        Log.i(TAG, "Stoerung $cause: ${step.action} -> $taken" + if (recovery.useAlternate) " (andere Endung)" else "")
        record(cause, taken, httpStatus, buffered)
    }

    private fun record(
        cause: DiagnosticCause,
        action: DiagnosticAction = DiagnosticAction.None,
        httpStatus: Int? = null,
        bufferedMs: Long = 0,
    ) {
        playbackDiagnostics.add(
            DiagnosticEvent(System.currentTimeMillis(), cause, action, httpStatus, bufferedMs, droppedSinceEvent),
        )
        droppedSinceEvent = 0
    }

    /** Wie [record], aber gedrosselt und von jedem Thread aus. */
    private fun note(cause: DiagnosticCause, action: DiagnosticAction = DiagnosticAction.None) {
        val now = SystemClock.elapsedRealtime()
        synchronized(noted) {
            if (now - (noted[cause] ?: -REPEAT_NOTE_MS) < REPEAT_NOTE_MS) return
            noted[cause] = now
        }
        Log.i(TAG, "Hinweis $cause")
        playbackDiagnostics.add(DiagnosticEvent(System.currentTimeMillis(), cause, action))
    }

    private fun logStatistics() {
        val totals = playbackDiagnostics.totals.value
        val video = counters(player.videoDecoderCounters)
        Log.i(
            TAG,
            "Statistik: Neuverbindungen=${totals.reconnects} Neuaufbauten=${totals.playerRebuilds} " +
                "Bilder=${video?.renderedOutputBufferCount ?: 0} verworfen=${totals.droppedFrames} " +
                "Puffer=${player.totalBufferedDuration}ms Position=${player.currentPosition / 1000}s",
        )
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        buffering = playbackState == Player.STATE_BUFFERING
        if (!active) return
        when (playbackState) {
            Player.STATE_READY -> {
                probing = false
                recovery = recovery.playing()
                status = PlaybackStatus.Ok
                if (player.duration != C.TIME_UNSET) durationMs = player.duration
            }

            Player.STATE_ENDED ->
                // Live endet nie von selbst: dann hat der Server die Verbindung geschlossen.
                if (live || endedEarly(player.currentPosition, durationMs)) {
                    fail(FailureKind.EndOfStream, DiagnosticCause.ConnectionClosed)
                } else {
                    ended = true
                }

            else -> Unit
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        paused = !playWhenReady
        // Das stumme Bild hat keinen Anspruch auf den Ton und laeuft weiter.
        if (!playWhenReady && !audible && live) player.playWhenReady = true
    }

    // Nach einem Spurwechsel brauchen die neuen Dekoder einen Moment.
    override fun onTracksChanged(tracks: Tracks) {
        watchdog.reset()
        if (!audible) applyAudioTrack(tracks)
    }

    override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) = watchdog.reset()

    override fun onPlayerError(error: PlaybackException) {
        if (!active) return
        avoidAudioRoute(error)
        val kind = error.failureKind()
        fail(kind, diagnosticCause(kind, error.causes), error.httpStatus)
    }
}

@Composable
internal fun rememberPlaybackSession(live: Boolean, userAgent: String): PlaybackSession {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val session = remember { PlaybackSession(StreamPlayer(context, userAgent, live), scope, live) }
    SessionEffects(session)
    return session
}

/** Gibt die Sitzung mit der Komposition frei und reicht Netz und Vordergrund an sie weiter. */
@Composable
internal fun SessionEffects(session: PlaybackSession) {
    val context = LocalContext.current.applicationContext
    DisposableEffect(session) { onDispose { session.release() } }
    DisposableEffect(session) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val main = Handler(Looper.getMainLooper())
        var registered = true
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                main.post { if (registered) session.setOnline(true) }
            }

            override fun onLost(network: Network) {
                main.post { if (registered) session.setOnline(false) }
            }
        }
        session.setOnline(manager.activeNetwork != null)
        manager.registerDefaultNetworkCallback(callback)
        onDispose {
            registered = false
            manager.unregisterNetworkCallback(callback)
        }
    }
    LifecycleStartEffect(session) {
        session.resume()
        onStopOrDispose { session.suspend() }
    }
}
