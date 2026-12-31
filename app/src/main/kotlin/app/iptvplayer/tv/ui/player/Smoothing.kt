package app.iptvplayer.tv.ui.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.ForwardingExtractor
import androidx.media3.extractor.ForwardingExtractorOutput
import androidx.media3.extractor.ForwardingExtractorsFactory
import androidx.media3.extractor.ForwardingTrackOutput
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.ts.TsExtractor
import app.iptvplayer.core.playback.TimestampSmoother
import java.util.concurrent.atomic.AtomicLong

/** Was der Anbieter tatsaechlich schickt, gezaehlt beim Auspacken. */
internal class SignalCount {
    val video = AtomicLong()
    val audio = AtomicLong()
}

/** Haengt [TimestampSmoother] zwischen den TS-Extraktor und die Puffer. Nur fuer Live. */
@OptIn(UnstableApi::class)
internal class SmoothingExtractors(
    base: ExtractorsFactory,
    private val count: SignalCount,
    private val onJump: () -> Unit,
) : ForwardingExtractorsFactory(base) {
    override fun createExtractors(): Array<Extractor> = wrap(super.createExtractors())

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        wrap(super.createExtractors(uri, responseHeaders))

    private fun wrap(extractors: Array<Extractor>): Array<Extractor> = Array(extractors.size) {
        val extractor = extractors[it]
        if (extractor.underlyingImplementation is TsExtractor) Smoothed(extractor) else extractor
    }

    private inner class Smoothed(extractor: Extractor) : ForwardingExtractor(extractor) {
        private val smoother = TimestampSmoother(onJump)

        override fun init(output: ExtractorOutput) {
            super.init(
                object : ForwardingExtractorOutput(output) {
                    override fun track(id: Int, type: Int): TrackOutput = Track(super.track(id, type), id, type)
                },
            )
        }

        override fun seek(position: Long, timeUs: Long) {
            smoother.reset()
            super.seek(position, timeUs)
        }

        private inner class Track(output: TrackOutput, private val id: Int, private val type: Int) :
            ForwardingTrackOutput(output) {
            override fun sampleMetadata(
                timeUs: Long,
                flags: Int,
                size: Int,
                offset: Int,
                cryptoData: TrackOutput.CryptoData?,
            ) {
                if (type == C.TRACK_TYPE_VIDEO) count.video.incrementAndGet()
                if (type == C.TRACK_TYPE_AUDIO) count.audio.incrementAndGet()
                val time = if (timeUs == C.TIME_UNSET) {
                    timeUs
                } else {
                    smoother.adjust(id, timeUs, type == C.TRACK_TYPE_VIDEO || type == C.TRACK_TYPE_AUDIO)
                }
                super.sampleMetadata(time, flags, size, offset, cryptoData)
            }
        }
    }
}
