package app.iptvplayer.tv.ui.player

import androidx.media3.common.PlaybackException
import app.iptvplayer.core.playback.DiagnosticCause
import app.iptvplayer.core.playback.FailureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.net.SocketTimeoutException

class PlayerLogicTest {
    @Test
    fun `Adressen werden geschwaerzt`() {
        val text = redact("Fehler bei http://host.example:8080/live/name/geheim/1.ts?x=1 und /movie/name/geheim/2.mp4")
        assertFalse(text, "geheim" in text)
        assertFalse(text, "host.example" in text)
        assertEquals("Fehler bei <Adresse> und <Pfad>", text)
        assertEquals("Response code: 403", redact("Response code: 403"))
    }

    @Test
    fun `Fehlercodes des Players`() {
        assertEquals(FailureKind.Denied, failureKind(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 458))
        assertEquals(FailureKind.Server, failureKind(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 502))
        assertEquals(FailureKind.Network, failureKind(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, null))
        assertEquals(FailureKind.Network, failureKind(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, null))
        assertEquals(FailureKind.Format, failureKind(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, null))
        assertEquals(
            FailureKind.Unsupported,
            failureKind(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, null),
        )
        assertEquals(FailureKind.Decoder, failureKind(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, null))
        assertEquals(FailureKind.Decoder, failureKind(PlaybackException.ERROR_CODE_DECODING_FAILED, null))
        assertEquals(
            FailureKind.AudioOutput,
            failureKind(PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED, null),
        )
        assertEquals(FailureKind.Behind, failureKind(PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW, null))
        assertEquals(FailureKind.Other, failureKind(PlaybackException.ERROR_CODE_UNSPECIFIED, null))
    }

    @Test
    fun `jede Fehlerart bekommt eine Ursache fuers Protokoll`() {
        for (kind in FailureKind.entries) diagnosticCause(kind, emptySequence())
        assertEquals(DiagnosticCause.NotFound, diagnosticCause(FailureKind.NotFound, emptySequence()))
        assertEquals(
            DiagnosticCause.NoData,
            diagnosticCause(FailureKind.Network, sequenceOf(SocketTimeoutException())),
        )
    }
}
