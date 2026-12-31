package app.iptvplayer.core.epg

import app.iptvplayer.core.Programme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull

// Server sperren Zugaenge wegen Anfragefluten, deshalb mehrere Bremsen uebereinander.
private const val SETTLE_MS = 600L
private const val MAX_PARALLEL = 2
private const val MIN_GAP_MS = 250L
private const val WINDOW_MS = MINUTE_MS
private const val MAX_PER_WINDOW = 30
private const val TIMEOUT_MS = 15_000L
private const val FRESH_MS = 30 * MINUTE_MS
private const val MIN_FRESH_MS = 5 * MINUTE_MS
private const val EMPTY_MS = 15 * MINUTE_MS
private const val FAILED_MS = 5 * MINUTE_MS
private const val FAILURES_BEFORE_PAUSE = 3
private const val PAUSE_MS = 5 * MINUTE_MS
private const val MAX_ENTRIES = 500

/**
 * Ersatzprogramm je Sender im Speicher.
 *
 * Ein Abruf startet erst, wenn der Aufrufer [SETTLE_MS] lang gewartet hat: wer beim Blaettern abbricht, loest nichts
 * aus. Hoechstens zwei Abrufe laufen zugleich und hoechstens dreissig je Minute. Auch leere Antworten und Fehler
 * werden gemerkt, nach drei Fehlern in Folge ruht alles fuer einige Minuten.
 *
 * @param clock Wanduhr, daran haengt die Gueltigkeit der Sendungen.
 * @param ticks gleichmaessig laufende Millisekunden fuer die Bremsen. Die Wanduhr des Sticks springt gern.
 * @param scope muss Fehler einzelner Kinder aushalten (SupervisorJob). Ein begonnener Abruf laeuft darin zu Ende.
 * @param fetch darf werfen, Ausnahmen werden verschluckt und nie weitergereicht.
 */
class ShortEpgCache(
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val ticks: () -> Long = { System.nanoTime() / 1_000_000 },
    private val fetch: suspend (channelId: String) -> List<Programme>,
) {
    private class Entry(val programmes: List<Programme>, val validUntilMs: Long)

    private val lock = Any()
    private val entries = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > MAX_ENTRIES
    }
    private val running = HashMap<String, Deferred<List<Programme>>>()
    private val starts = ArrayDeque<Long>()
    private val slots = Semaphore(MAX_PARALLEL)
    private var failures = 0
    private var pausedUntil = Long.MIN_VALUE
    private var epoch = 0

    /** Nur was schon da ist, loest nie etwas aus. */
    fun cached(channelId: String): List<Programme> = synchronized(lock) { fresh(channelId) }.orEmpty()

    /** Leer, wenn es nichts gibt oder gerade nicht gefragt werden darf. Abbrechen ist jederzeit erlaubt. */
    suspend fun get(channelId: String): List<Programme> {
        synchronized(lock) {
            fresh(channelId)?.let { return it }
            running[channelId]
        }?.let { return it.await() }
        delay(SETTLE_MS)
        return start(channelId)?.await() ?: cached(channelId)
    }

    fun clear() = synchronized(lock) {
        epoch++
        entries.clear()
        running.values.forEach { it.cancel() }
        running.clear()
        failures = 0
        pausedUntil = Long.MIN_VALUE
    }

    private fun fresh(channelId: String): List<Programme>? =
        entries[channelId]?.takeIf { clock() < it.validUntilMs }?.programmes

    /** null, wenn kein Abruf noetig oder erlaubt ist. */
    private suspend fun start(channelId: String): Deferred<List<Programme>>? {
        slots.acquire()
        var handedOver = false
        try {
            while (true) {
                val wait = synchronized(lock) {
                    if (fresh(channelId) != null) return null
                    running[channelId]?.let { return it }
                    val now = ticks()
                    if (now < pausedUntil) return null
                    while (starts.isNotEmpty() && starts.first() <= now - WINDOW_MS) starts.removeFirst()
                    val wait = maxOf(
                        if (starts.size >= MAX_PER_WINDOW) starts.first() + WINDOW_MS - now else 0,
                        starts.lastOrNull()?.let { it + MIN_GAP_MS - now } ?: 0,
                    )
                    if (wait <= 0) {
                        starts.addLast(now)
                        val request = request(channelId, epoch)
                        handedOver = true
                        running[channelId] = request
                        // Auch nach Abbruch: Platz freigeben. Erst jetzt, falls der Abruf schon fertig ist.
                        request.invokeOnCompletion {
                            synchronized(lock) { if (running[channelId] === request) running.remove(channelId) }
                            slots.release()
                        }
                        return request
                    }
                    wait
                }
                delay(wait)
            }
        } finally {
            if (!handedOver) slots.release()
        }
    }

    private fun request(channelId: String, startEpoch: Int): Deferred<List<Programme>> {
        return scope.async {
            val result = try {
                withTimeoutOrNull(TIMEOUT_MS) { fetch(channelId) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            synchronized(lock) {
                if (epoch == startEpoch) store(channelId, result)
            }
            result.orEmpty()
        }
    }

    private fun store(channelId: String, result: List<Programme>?) {
        val now = clock()
        val validUntil = when {
            result == null -> {
                if (++failures >= FAILURES_BEFORE_PAUSE) {
                    pausedUntil = ticks() + PAUSE_MS
                    failures = 0
                }
                now + FAILED_MS
            }
            result.isEmpty() -> now + EMPTY_MS
            else -> minOf(now + FRESH_MS, result.maxOf { it.endMs }).coerceAtLeast(now + MIN_FRESH_MS)
        }
        if (result != null) failures = 0
        entries[channelId] = Entry(result.orEmpty(), validUntil)
    }
}
