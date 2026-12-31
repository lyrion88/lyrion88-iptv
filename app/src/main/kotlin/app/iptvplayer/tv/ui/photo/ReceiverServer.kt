package app.iptvplayer.tv.ui.photo

import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

internal class ServerLimits(
    val connections: Int = 8,
    val headMillis: Long = 10_000,
    val bodyMillis: Long = 60_000,
    val idleMillis: Int = 10_000,
    val wrongPaths: Int = 30,
)

/**
 * Nimmt auf [address] ein Bild an, ein Port vom System. [receive] läuft auf einem Thread des Servers und sagt, ob
 * das Bild lesbar war. Nach zu vielen falschen Pfaden schließt der Server sich und meldet [onExhausted].
 * Protokolliert wird nichts.
 */
internal class ReceiverServer(
    address: InetAddress,
    private val page: ByteArray,
    private val receive: (ByteArray) -> Boolean,
    private val onExhausted: () -> Unit = {},
    private val limits: ServerLimits = ServerLimits(),
    private val code: String = newCode(),
) : Closeable {
    private val socket = ServerSocket(0, limits.connections, address)
    private val authority = "${address.hostAddress}:${socket.localPort}"
    val url = "http://$authority/$code"

    private val closed = AtomicBoolean()
    private val clients: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
    private val wrong = AtomicInteger()

    // Nur ein Bild zur Zeit im Speicher.
    private val uploading = Semaphore(1)
    private val pool = ThreadPoolExecutor(0, limits.connections, 2, TimeUnit.SECONDS, SynchronousQueue()) {
        Thread(it, "photo-client").apply { isDaemon = true }
    }
    private val acceptor = thread(name = "photo-accept", isDaemon = true) { accept() }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { socket.close() }
        clients.forEach { runCatching { it.close() } }
        pool.shutdownNow()
    }

    /** Nur für Tests: ob nach [close] alle Threads zu Ende sind. */
    fun awaitTermination(millis: Long): Boolean {
        acceptor.join(millis)
        return !acceptor.isAlive && pool.awaitTermination(millis, TimeUnit.MILLISECONDS)
    }

    private fun accept() {
        while (!closed.get()) {
            val client = try {
                socket.accept()
            } catch (_: Exception) {
                break
            }
            clients += client
            // close() kann die Menge schon durchlaufen haben.
            if (closed.get()) {
                drop(client)
                break
            }
            try {
                pool.execute { serve(client) }
            } catch (_: RejectedExecutionException) {
                drop(client)
            }
        }
    }

    private fun drop(client: Socket) {
        runCatching { client.close() }
        clients -= client
    }

    private fun serve(client: Socket) {
        try {
            handle(client)
        } catch (_: Throwable) {
            // Kaputt, zu langsam oder weg. Auch zu wenig Speicher darf die App nicht beenden.
        } finally {
            drop(client)
        }
    }

    private fun handle(client: Socket) {
        val input = DeadlineStream(client, limits.idleMillis)
        input.allow(limits.headMillis)
        val buffered = input.buffered()
        val head = try {
            readHead(buffered)
        } catch (e: HttpError) {
            return reply(client, e.status)
        }
        if (wrong.get() >= limits.wrongPaths) return
        when (val route = route(head, authority, code)) {
            Route.Page -> send(client, 200, "text/html; charset=utf-8", page)
            is Route.Reject -> {
                // Vor der Antwort zählen, sonst rutschen gleichzeitige Versuche durch.
                val last = route.guess && wrong.incrementAndGet() == limits.wrongPaths
                reply(client, route.status)
                if (last) {
                    close()
                    onExhausted()
                }
            }
            is Route.Upload -> {
                if (!uploading.tryAcquire(5, TimeUnit.SECONDS)) return reply(client, 503)
                try {
                    if (head.headers["expect"].equals("100-continue", ignoreCase = true)) {
                        client.getOutputStream().write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray())
                    }
                    input.allow(limits.bodyMillis)
                    val body = buffered.readExactly(route.length) ?: return reply(client, 400)
                    if (closed.get()) return
                    reply(client, if (receive(body)) 200 else 400)
                } finally {
                    uploading.release()
                }
            }
        }
    }

    private fun reply(client: Socket, status: Int) =
        send(client, status, "text/plain; charset=utf-8", message(status).toByteArray())

    private fun send(client: Socket, status: Int, type: String, body: ByteArray) {
        val head = "HTTP/1.1 $status ${reason(status)}\r\n" +
            "Content-Type: $type\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Referrer-Policy: no-referrer\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Content-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; " +
            "img-src blob: data:; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'\r\n" +
            "Connection: close\r\n\r\n"
        client.getOutputStream().apply {
            write(head.toByteArray())
            write(body)
            flush()
        }
        if (status >= 400) linger(client)
    }

    /** Schließt man mit ungelesenen Daten, bricht die Verbindung ab, bevor die Meldung am Handy ankommt. */
    private fun linger(client: Socket) {
        runCatching {
            client.shutdownOutput()
            val input = DeadlineStream(client, 500)
            input.allow(1_000)
            val waste = ByteArray(8 * 1024)
            var left = 512 * 1024
            while (left > 0) {
                val read = input.read(waste)
                if (read < 0) break
                left -= read
            }
        }
    }
}

private fun InputStream.readExactly(length: Int): ByteArray? {
    val bytes = ByteArray(length)
    var filled = 0
    while (filled < length) {
        val read = read(bytes, filled, length - filled)
        if (read < 0) return null
        filled += read
    }
    return bytes
}

/** Zeitlimit je Lesen und für alles zusammen, sonst hält ein tröpfelnder Absender die Verbindung ewig. */
private class DeadlineStream(private val client: Socket, private val idleMillis: Int) : InputStream() {
    private val source = client.getInputStream()
    private var deadline = 0L

    fun allow(millis: Long) {
        deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis)
    }

    private fun arm() {
        val left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
        if (left <= 0) throw SocketTimeoutException()
        client.soTimeout = left.coerceAtMost(idleMillis.toLong()).toInt()
    }

    override fun read(): Int {
        arm()
        return source.read()
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        arm()
        return source.read(b, off, len)
    }

    override fun available(): Int = source.available()
}

private fun reason(status: Int) = when (status) {
    200 -> "OK"
    400 -> "Bad Request"
    403 -> "Forbidden"
    404 -> "Not Found"
    405 -> "Method Not Allowed"
    411 -> "Length Required"
    413 -> "Content Too Large"
    431 -> "Request Header Fields Too Large"
    else -> "Service Unavailable"
}

/** Die Seite am Handy zeigt diesen Text an. */
private fun message(status: Int) = when (status) {
    200 -> "Angekommen. Schau auf den Fernseher."
    400 -> "Das Bild ließ sich nicht lesen. Bitte ein anderes Foto wählen."
    404 -> "Diese Adresse gilt nicht mehr. Bitte den QR-Code am Fernseher neu scannen."
    413 -> "Das Foto ist zu groß."
    503 -> "Der Fernseher ist noch beschäftigt. Bitte gleich noch einmal senden."
    else -> "Die Anfrage wurde abgelehnt. Bitte den QR-Code am Fernseher neu scannen."
}
