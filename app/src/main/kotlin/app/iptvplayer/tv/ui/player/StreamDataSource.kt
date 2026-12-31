package app.iptvplayer.tv.ui.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.HttpDataSource.HttpDataSourceException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/*
 * Eigene Datenquelle, weil sich DefaultHttpDataSource nicht von aussen abbrechen laesst: Haengt ein Stream,
 * bliebe die alte Verbindung bis zum Zeitlimit offen, waehrend schon die naechste aufgebaut wird.
 */

private val httpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        // Laenger als die Stillstandserkennung, damit diese zuerst greift.
        .readTimeout(15, TimeUnit.SECONDS)
        // Viele Xtream-Server leiten von http auf einen anderen Host oder auf https um.
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
}

/** Alle offenen Anfragen eines Players, damit sie sofort geschlossen werden koennen. */
internal class StreamConnections {
    private val calls = HashSet<Call>()

    /** Alle empfangenen Bytes, um "nichts kommt" von "kommt, laeuft aber nicht" zu unterscheiden. */
    val received = AtomicLong()

    @Volatile
    var generation = 0
        private set

    /** Bricht alle Anfragen ab. Datenquellen von vorher oeffnen danach nichts mehr. */
    fun abortAll() {
        val open = synchronized(calls) {
            generation++
            calls.toList()
        }
        open.forEach(Call::cancel)
    }

    fun add(call: Call, createdIn: Int) = synchronized(calls) {
        if (createdIn != generation) throw IOException("abgebrochen")
        calls.add(call)
    }

    fun remove(call: Call) {
        synchronized(calls) { calls.remove(call) }
    }

    /** Wartet, bis die abgebrochenen Anfragen wirklich geschlossen sind. */
    suspend fun awaitClosed() {
        withTimeoutOrNull(2_000) {
            while (synchronized(calls) { calls.isNotEmpty() }) delay(20)
        }
    }
}

@OptIn(UnstableApi::class)
internal class StreamDataSource private constructor(
    private val connections: StreamConnections,
    private val userAgent: String,
) : BaseDataSource(true) {

    class Factory(private val connections: StreamConnections, private val userAgent: String) : DataSource.Factory {
        override fun createDataSource(): DataSource = StreamDataSource(connections, userAgent)
    }

    private val generation = connections.generation
    private var call: Call? = null
    private var response: Response? = null
    private var uri: Uri? = null
    private var remaining = C.LENGTH_UNSET.toLong()
    private var opened = false

    override fun getUri(): Uri? = uri

    override fun getResponseHeaders(): Map<String, List<String>> = response?.headers?.toMultimap().orEmpty()

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        try {
            val request = Request.Builder().url(dataSpec.uri.toString()).header("User-Agent", userAgent)
            dataSpec.httpRequestHeaders.forEach { (name, value) -> request.header(name, value) }
            val ranged = dataSpec.position != 0L || dataSpec.length != C.LENGTH_UNSET.toLong()
            if (ranged) {
                val last = if (dataSpec.length == C.LENGTH_UNSET.toLong()) "" else dataSpec.position + dataSpec.length - 1
                request.header("Range", "bytes=${dataSpec.position}-$last")
            }
            if (!dataSpec.isFlagSet(DataSpec.FLAG_ALLOW_GZIP)) request.header("Accept-Encoding", "identity")

            val newCall = httpClient.newCall(request.build())
            connections.add(newCall, generation)
            call = newCall
            val newResponse = newCall.execute()
            response = newResponse
            // Nach einer Umleitung gelten relative Adressen der Wiedergabeliste ab hier.
            uri = Uri.parse(newResponse.request.url.toString())

            val code = newResponse.code
            val body = newResponse.body
            if (code == 416) {
                // Genau am Dateiende angefragt: nichts mehr zu lesen, kein Fehler.
                val size = newResponse.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
                if (size == dataSpec.position) return started(dataSpec, 0)
            }
            if (!newResponse.isSuccessful) {
                closeQuietly()
                throw HttpDataSource.InvalidResponseCodeException(
                    code,
                    newResponse.message,
                    null,
                    newResponse.headers.toMultimap(),
                    dataSpec,
                    ByteArray(0),
                )
            }

            // Server ohne Range-Unterstuetzung liefern alles von vorn.
            val skip = if (code == 200) dataSpec.position else 0L
            if (skip > 0) body.source().skip(skip)
            val length = when {
                dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
                body.contentLength() >= 0 -> body.contentLength() - skip
                else -> C.LENGTH_UNSET.toLong()
            }
            return started(dataSpec, length)
        } catch (e: HttpDataSourceException) {
            throw e
        } catch (e: IOException) {
            closeQuietly()
            throw HttpDataSourceException.createForIOException(e, dataSpec, HttpDataSourceException.TYPE_OPEN)
        } catch (e: IllegalArgumentException) {
            // Die Meldung von OkHttp enthielte die Adresse.
            throw HttpDataSourceException(
                "Ungültige Adresse",
                dataSpec,
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                HttpDataSourceException.TYPE_OPEN,
            )
        }
    }

    private fun started(dataSpec: DataSpec, length: Long): Long {
        remaining = length
        opened = true
        transferStarted(dataSpec)
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val wanted = if (remaining == C.LENGTH_UNSET.toLong()) length else minOf(length.toLong(), remaining).toInt()
        val read = try {
            response?.body?.source()?.read(buffer, offset, wanted) ?: -1
        } catch (e: IOException) {
            throw HttpDataSourceException.createForIOException(
                e,
                DataSpec(uri ?: Uri.EMPTY),
                HttpDataSourceException.TYPE_READ,
            )
        }
        if (read == -1) return C.RESULT_END_OF_INPUT
        if (remaining != C.LENGTH_UNSET.toLong()) remaining -= read
        connections.received.addAndGet(read.toLong())
        bytesTransferred(read)
        return read
    }

    override fun close() {
        closeQuietly()
        uri = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    private fun closeQuietly() {
        val current = call ?: return
        // Ohne Abbruch wuerde OkHttp den Rest eines offenen Streams noch lesen wollen.
        if (remaining != 0L) current.cancel()
        runCatching { response?.close() }
        connections.remove(current)
        call = null
        response = null
    }
}
