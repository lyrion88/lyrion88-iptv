package app.iptvplayer.tv.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.StuckPlayerException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistTracker
import app.iptvplayer.core.playback.DiagnosticCause
import app.iptvplayer.core.playback.FailureKind
import app.iptvplayer.core.playback.failureForHttpStatus
import java.net.SocketTimeoutException

internal val PlaybackException.causes get() = generateSequence(cause) { it.cause }.take(8)

@OptIn(UnstableApi::class)
internal val PlaybackException.httpStatus: Int?
    get() = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode

@OptIn(UnstableApi::class)
internal fun PlaybackException.failureKind(): FailureKind =
    if (causes.any { it is StuckPlayerException }) FailureKind.Frozen else failureKind(errorCode, httpStatus)

/** Genauer als [FailureKind], nur fuer das Protokoll. [causes] ist die Ursachenkette des Fehlers. */
@OptIn(UnstableApi::class)
internal fun diagnosticCause(kind: FailureKind, causes: Sequence<Throwable>): DiagnosticCause = when {
    causes.any {
        it is HlsPlaylistTracker.PlaylistStuckException || it is HlsPlaylistTracker.PlaylistResetException
    } -> DiagnosticCause.PlaylistStuck

    causes.any { it is SocketTimeoutException } -> DiagnosticCause.NoData
    kind == FailureKind.Network &&
        causes.filterIsInstance<HttpDataSource.HttpDataSourceException>()
            .any { it.type == HttpDataSource.HttpDataSourceException.TYPE_READ } ->
        DiagnosticCause.ConnectionClosed

    else -> when (kind) {
        FailureKind.Network -> DiagnosticCause.ConnectionFailed
        FailureKind.Server -> DiagnosticCause.ServerError
        FailureKind.EndOfStream -> DiagnosticCause.ConnectionClosed
        FailureKind.Stall -> DiagnosticCause.NoData
        FailureKind.Denied -> DiagnosticCause.Denied
        FailureKind.NotFound -> DiagnosticCause.NotFound
        FailureKind.Format -> DiagnosticCause.UnreadableSignal
        FailureKind.Unsupported -> DiagnosticCause.Unsupported
        FailureKind.Frozen -> DiagnosticCause.PlaybackFrozen
        FailureKind.Decoder -> DiagnosticCause.Decoder
        FailureKind.AudioOutput -> DiagnosticCause.AudioOutput
        FailureKind.Behind -> DiagnosticCause.BehindLiveWindow
        FailureKind.Other -> DiagnosticCause.PlayerError
    }
}

internal fun failureKind(errorCode: Int, httpStatus: Int?): FailureKind {
    if (httpStatus != null) return failureForHttpStatus(httpStatus)
    return when (errorCode) {
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_TIMEOUT,
        -> FailureKind.Network

        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> FailureKind.NotFound

        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
        -> FailureKind.Format

        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        -> FailureKind.Unsupported

        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED,
        -> FailureKind.Decoder

        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_WRITE_FAILED,
        -> FailureKind.AudioOutput

        PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> FailureKind.Behind

        else -> FailureKind.Other
    }
}
