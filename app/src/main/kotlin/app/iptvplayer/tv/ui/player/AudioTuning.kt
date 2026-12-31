package app.iptvplayer.tv.ui.player

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import androidx.annotation.OptIn
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import app.iptvplayer.core.audio.AudioEnhancer
import app.iptvplayer.core.audio.AudioSettings
import app.iptvplayer.core.audio.DELAY_STEP_MS
import app.iptvplayer.core.audio.DecoderChoice
import app.iptvplayer.core.audio.MAX_CHANNELS
import app.iptvplayer.core.audio.OutputMode
import app.iptvplayer.core.audio.SpeechLevel
import app.iptvplayer.core.audio.delayedPositionUs
import app.iptvplayer.core.audio.readPcm16
import app.iptvplayer.core.audio.readPcmFloat
import app.iptvplayer.core.audio.writePcm16
import app.iptvplayer.core.audio.writePcmFloat
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegAudioRenderer
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegLibrary
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

/** Falls der Player das Abschalten der Tonspur nicht meldet. */
private const val RESELECT_FALLBACK_MS = 1_000L

/** Frames je Rechenschritt. */
private const val CHUNK = 512

/** Auf welchem Weg der Ton gerade herauskommt. */
internal enum class AudioRoute(val text: String) {
    Passthrough("unverändert an Soundbar oder TV"),
    Device("Dekoder des Geräts"),
    Bundled("mitgelieferter Dekoder (FFmpeg)"),
}

/** Die Toneinstellungen. Sie gelten fuer alle Player und bleiben gespeichert. */
internal class AudioTuning private constructor(private val store: SharedPreferences) {
    private val shown = mutableStateOf(load())

    /** Fuer den Wiedergabe-Thread. */
    @Volatile
    var current: AudioSettings = shown.value
        private set

    /*
     * Wege, die auf diesem Geraet schon gescheitert sind, je Tonformat. Nur bis zum Ende der App: vielleicht
     * war bloss die Soundbar aus.
     */
    private val brokenDecoders = ConcurrentHashMap.newKeySet<String>()
    private val failedPassthrough = ConcurrentHashMap<String, Int>()

    fun avoidDecoder(mime: String) = brokenDecoders.add(plain(mime))

    /** Einmal kann auch nur HDMI kurz weg gewesen sein. */
    fun passthroughFailed(mime: String) {
        failedPassthrough.merge(plain(mime), 1, Int::plus)
    }

    fun skipsDevice(mime: String): Boolean =
        (current.decoder == DecoderChoice.Bundled || plain(mime) in brokenDecoders) && FfmpegLibrary.supportsFormat(mime)

    fun blocksPassthrough(format: Format): Boolean {
        val mime = format.sampleMimeType ?: return false
        return mime != MimeTypes.AUDIO_RAW && (current.forceDecode || (failedPassthrough[plain(mime)] ?: 0) > 1) &&
            canDecode(format)
    }

    /** Fuer Atmos fragt Media3 auch nach dem Dekoder des Grundformats. */
    private fun plain(mime: String) = if (mime == MimeTypes.AUDIO_E_AC3_JOC) MimeTypes.AUDIO_E_AC3 else mime

    /** Fuer die Oberflaeche, Aenderungen zeichnen sie neu. */
    val settings: AudioSettings get() = shown.value

    fun update(player: Player?, change: (AudioSettings) -> AudioSettings) {
        val old = current
        val new = change(old)
        if (new == old) return
        current = new
        shown.value = new
        store.edit {
            putString("audioOutput", new.output.name)
            putString("audioSpeech", new.speech.name)
            putBoolean("audioNight", new.night)
            putInt("audioDelayMs", new.delayMs)
            putString("audioDecoder", new.decoder.name)
        }
        if (player != null && old.path != new.path) reselectAudio(player)
    }

    private fun load() = AudioSettings(
        output = OutputMode.entries.firstOrNull { it.name == store.getString("audioOutput", null) } ?: OutputMode.Auto,
        speech = SpeechLevel.entries.firstOrNull { it.name == store.getString("audioSpeech", null) } ?: SpeechLevel.Off,
        night = store.getBoolean("audioNight", false),
        decoder = DecoderChoice.entries.firstOrNull { it.name == store.getString("audioDecoder", null) }
            ?: DecoderChoice.Auto,
    ).withDelay(store.getInt("audioDelayMs", 0))

    /*
     * Ob durchgereicht oder dekodiert wird und ob die Bearbeitung im Signalweg liegt, legt Media3 beim
     * Aufbau des Tons fest. Die Tonspur kurz abzuwaehlen baut Decoder und AudioTrack neu auf, die
     * Verbindung bleibt. Ohne Bild (Radio) braeche das Abwaehlen dagegen das Laden ab: dort gilt die
     * Aenderung erst ab dem naechsten Sender oder Titel.
     */
    private fun reselectAudio(player: Player) {
        val tracks = player.currentTracks
        if (!tracks.containsType(C.TRACK_TYPE_AUDIO) || !tracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) return
        // Laeuft schon ein Neuaufbau, nimmt er die neuen Werte mit.
        if (C.TRACK_TYPE_AUDIO in player.trackSelectionParameters.disabledTrackTypes) return
        val handler = Handler(player.applicationLooper)
        val restore = object : Player.Listener, Runnable {
            override fun onTracksChanged(tracks: Tracks) {
                if (!tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)) run()
            }

            override fun run() {
                handler.removeCallbacks(this)
                player.removeListener(this)
                player.setAudioDisabled(false)
            }
        }
        player.addListener(restore)
        handler.postDelayed(restore, RESELECT_FALLBACK_MS)
        player.setAudioDisabled(true)
    }

    private fun Player.setAudioDisabled(disabled: Boolean) {
        trackSelectionParameters = trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, disabled)
            .build()
    }

    companion object {
        private var instance: AudioTuning? = null

        fun get(context: Context): AudioTuning = instance
            ?: AudioTuning(context.applicationContext.getSharedPreferences("player", Context.MODE_PRIVATE))
                .also { instance = it }
    }
}

/** Ob es auf diesem Geraet einen Decoder gibt. Ohne ihn bleibt nur das Durchreichen. */
@OptIn(UnstableApi::class)
private fun canDecode(format: Format): Boolean = hasDeviceDecoder(format) ||
    format.sampleMimeType?.let(FfmpegLibrary::supportsFormat) == true

@OptIn(UnstableApi::class)
private fun hasDeviceDecoder(format: Format): Boolean = try {
    MediaCodecUtil.getDecoderInfosSoftMatch(MediaCodecSelector.DEFAULT, format, false, false).isNotEmpty()
} catch (_: MediaCodecUtil.DecoderQueryException) {
    false
}

/** Wie die Voreinstellung von Media3, dazu die Tonbearbeitung und der Versatz. */
@OptIn(UnstableApi::class)
internal class AudioRenderersFactory(context: Context, private val tuning: AudioTuning) :
    DefaultRenderersFactory(context) {
    /*
     * Die Reihenfolge entscheidet: erst durchreichen, dann der Dekoder des Geraets, zuletzt FFmpeg. Dem Stick
     * fehlen Dekoder fuer MP2 (viele deutsche Sender) und DTS. Bietet der Selektor nichts an, gilt FFmpeg.
     */
    override fun buildAudioRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        audioSink: AudioSink,
        eventHandler: Handler,
        eventListener: AudioRendererEventListener,
        out: ArrayList<Renderer>,
    ) {
        val selector = MediaCodecSelector { mime, secure, tunneling ->
            if (tuning.skipsDevice(mime)) emptyList() else mediaCodecSelector.getDecoderInfos(mime, secure, tunneling)
        }
        super.buildAudioRenderers(
            context, extensionRendererMode, selector, enableDecoderFallback, audioSink, eventHandler, eventListener,
            out,
        )
        out.add(FfmpegAudioRenderer(eventHandler, eventListener, audioSink))
    }

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioOutputPlaybackParams: Boolean,
    ): AudioSink {
        var sink: DefaultAudioSink? = null
        val enhance = EnhanceProcessor({ tuning.current }) { sink?.audioCapabilities?.maxChannelCount ?: MAX_CHANNELS }
        val built = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
            .setAudioProcessors(arrayOf<AudioProcessor>(enhance))
            .build()
        sink = built
        return TunedAudioSink(built, tuning)
    }
}

/**
 * Meldet Dolby und andere Bitstroeme als nicht unterstuetzt, solange dekodiert werden soll, und
 * verschiebt die gemeldete Stelle um den Versatz. Das wirkt auch bei durchgereichtem Ton, weil der
 * Player Bild und Untertitel nach dieser Stelle ausrichtet.
 */
@OptIn(UnstableApi::class)
private class TunedAudioSink(sink: AudioSink, private val tuning: AudioTuning) : ForwardingAudioSink(sink) {
    override fun supportsFormat(format: Format): Boolean =
        getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun getFormatSupport(format: Format): Int =
        if (tuning.blocksPassthrough(format)) {
            AudioSink.SINK_FORMAT_UNSUPPORTED
        } else {
            super.getFormatSupport(format)
        }

    override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
        if (tuning.blocksPassthrough(format)) {
            AudioOffloadSupport.DEFAULT_UNSUPPORTED
        } else {
            super.getFormatOffloadSupport(format)
        }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val position = super.getCurrentPositionUs(sourceEnded)
        if (position == AudioSink.CURRENT_POSITION_NOT_SET) return position
        return delayedPositionUs(position, tuning.current.delayMs, playbackParameters.speed)
    }
}

/** Bindet [AudioEnhancer] in den Signalweg ein. Ohne Wunsch ist er nicht aktiv und liegt nicht im Weg. */
@OptIn(UnstableApi::class)
internal class EnhanceProcessor(
    private val settings: () -> AudioSettings,
    private val deviceChannels: () -> Int,
) : BaseAudioProcessor() {
    private val input = FloatArray(CHUNK * MAX_CHANNELS)
    private val output = FloatArray(CHUNK * MAX_CHANNELS)
    private var enhancer: AudioEnhancer? = null
    private var sampleRate = 0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val encoding = inputAudioFormat.encoding
        if (encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        val channels = settings().outputChannels(inputAudioFormat.channelCount, deviceChannels())
            ?: return AudioProcessor.AudioFormat.NOT_SET
        return AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, channels, encoding)
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        if (!isActive) return
        val inputs = inputAudioFormat.channelCount
        val outputs = outputAudioFormat.channelCount
        val old = enhancer
        val next = if (old != null && old.inputChannels == inputs && old.outputChannels == outputs &&
            sampleRate == inputAudioFormat.sampleRate
        ) {
            old
        } else {
            sampleRate = inputAudioFormat.sampleRate
            AudioEnhancer(sampleRate, inputs, outputs).also { enhancer = it }
        }
        next.apply(settings())
        next.reset()
    }

    private fun AudioEnhancer.apply(settings: AudioSettings) {
        speech = settings.speech
        night = settings.night
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val enhancer = enhancer ?: return
        val inputs = enhancer.inputChannels
        val outputs = enhancer.outputChannels
        val float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val sampleBytes = if (float) 4 else 2
        val frames = inputBuffer.remaining() / (inputs * sampleBytes)
        if (frames == 0) return
        enhancer.apply(settings())
        val size = frames * outputs * sampleBytes
        val result = replaceOutputBuffer(size)
        var from = inputBuffer.position()
        var to = 0
        var left = frames
        while (left > 0) {
            val count = minOf(left, CHUNK)
            if (float) {
                inputBuffer.readPcmFloat(from, input, count * inputs)
            } else {
                inputBuffer.readPcm16(from, input, count * inputs)
            }
            enhancer.process(input, output, count)
            if (float) {
                result.writePcmFloat(to, output, count * outputs)
            } else {
                result.writePcm16(to, output, count * outputs)
            }
            from += count * inputs * sampleBytes
            to += count * outputs * sampleBytes
            left -= count
        }
        inputBuffer.position(from)
        result.limit(size)
    }
}

/** Die Gruppen zum Ton, ohne [player] fuer die Einstellungsseite. */
@OptIn(UnstableApi::class)
internal fun audioGroups(
    context: Context,
    player: Player? = null,
    tracks: Tracks = Tracks.EMPTY,
    route: AudioRoute? = null,
): List<OptionGroup> {
    val tuning = AudioTuning.get(context)
    val now = tuning.settings

    fun option(title: String, selected: Boolean, change: (AudioSettings) -> AudioSettings) =
        PlayerOption(title, selected) { tuning.update(player, change) }

    // Die Werte liest der Aufruf selbst, Tasten kommen schneller als Bilder.
    fun shift(direction: Int) = tuning.update(player) { it.withDelay(it.delayMs + direction * DELAY_STEP_MS) }

    val playing = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }?.getTrackFormat(0)
    val undecodable = now.forceDecode && playing != null && playing.sampleMimeType != MimeTypes.AUDIO_RAW &&
        !canDecode(playing)
    val running = if (playing == null || route == null) {
        null
    } else {
        "Läuft gerade: " + listOfNotNull(playing.sampleMimeType?.let(::audioCodecName), route.text).joinToString(", ")
    }
    val delay = if (now.delayMs > 0) "+${now.delayMs} ms" else "${now.delayMs} ms".replace('-', '−')

    return listOf(
        OptionGroup(
            "Tonausgabe",
            listOf(
                option("Automatisch", now.output == OutputMode.Auto) { it.copy(output = OutputMode.Auto) },
                option("Stereo", now.output == OutputMode.Stereo) { it.copy(output = OutputMode.Stereo) },
            ),
            note = when {
                undecodable -> "Diese Tonspur lässt sich hier nicht dekodieren und bleibt unverändert."
                now.output == OutputMode.Auto && now.forceDecode ->
                    "Dolby wird jetzt auf dem Stick dekodiert statt durchgereicht."
                else -> null
            },
        ),
        OptionGroup(
            "Ton-Dekoder",
            listOf(
                option("Automatisch", now.decoder == DecoderChoice.Auto) { it.copy(decoder = DecoderChoice.Auto) },
                option("Mitgeliefert (FFmpeg)", now.decoder == DecoderChoice.Bundled) {
                    it.copy(decoder = DecoderChoice.Bundled)
                },
            ),
            note = running
                ?: "Automatisch nimmt je Tonspur den besten Weg: Soundbar oder TV, Gerät, sonst FFmpeg.".takeIf {
                    player == null
                },
        ),
        OptionGroup(
            "Sprache verständlicher",
            listOf(SpeechLevel.Off to "Aus", SpeechLevel.Light to "Leicht", SpeechLevel.Strong to "Stark")
                .map { (level, title) -> option(title, now.speech == level) { it.copy(speech = level) } },
        ),
        OptionGroup(
            "Lautstärke ausgleichen",
            listOf(
                option("Aus", !now.night) { it.copy(night = false) },
                option("An (Nachtmodus)", now.night) { it.copy(night = true) },
            ),
        ),
        OptionGroup(
            "Ton-Versatz",
            listOf(
                PlayerOption("‹  $delay  ›", selected = false, step = ::shift) {
                    tuning.update(player) { it.withDelay(0) }
                },
            ),
            note = "Links/Rechts stellt ein, OK setzt auf 0. Plus: Ton später.",
        ),
    )
}
