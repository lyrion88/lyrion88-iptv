package app.iptvplayer.tv.ui.epg

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.iptvplayer.core.Programme
import app.iptvplayer.core.ProgrammeSource
import app.iptvplayer.core.epg.GuideBounds
import app.iptvplayer.core.epg.HOUR_MS
import app.iptvplayer.core.epg.Segment
import app.iptvplayer.core.epg.blockRange
import app.iptvplayer.core.epg.timeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val BLOCK_MS = 12 * HOUR_MS
private const val PREFETCH_MS = 9 * HOUR_MS
private const val MAX_BLOCKS = 200
private const val MAX_ROWS = 48

private data class BlockKey(val channelId: String, val block: Long)

private class RowData(val blocks: LongRange, val segments: List<Segment>)

private class Lru<K, V>(private val limit: Int) : LinkedHashMap<K, V>(limit * 2, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > limit
}

/** Haelt die Sendungen der Zeilen rund um den Ausschnitt. Nur vom Haupt-Thread benutzen. */
internal class ProgrammeCache(
    private val source: ProgrammeSource,
    private val bounds: GuideBounds,
    private val scope: CoroutineScope,
) {
    private val blocks = Lru<BlockKey, List<Programme>>(MAX_BLOCKS)
    private val rows = Lru<String, RowData>(MAX_ROWS)
    private val jobs = HashMap<BlockKey, Job>()

    /** Steigt, sobald Daten ankommen. */
    private var version by mutableIntStateOf(0)

    fun wantedBlocks(viewStartMs: Long): LongRange = blockRange(
        (viewStartMs - PREFETCH_MS).coerceAtLeast(bounds.startMs),
        (viewStartMs + bounds.spanMs + PREFETCH_MS).coerceAtMost(bounds.endMs),
        BLOCK_MS,
    )

    /** Laedt Fehlendes in der Reihenfolge von [channelIds] und bricht alles andere ab. */
    fun request(channelIds: List<String>, range: LongRange) {
        val wanted = LinkedHashSet<BlockKey>()
        for (id in channelIds) for (block in range) wanted.add(BlockKey(id, block))

        val iterator = jobs.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in wanted) {
                entry.value.cancel()
                iterator.remove()
            }
        }
        for (key in wanted) {
            if (blocks[key] != null || key in jobs) continue
            jobs[key] = scope.launch {
                try {
                    val from = key.block * BLOCK_MS
                    blocks[key] = source.load(key.channelId, from, from + BLOCK_MS)
                    version++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Beim naechsten Anfordern wird es erneut versucht.
                    android.util.Log.w("Epg", "Programm nicht geladen", e)
                }
                jobs.remove(key)
            }
        }
    }

    /**
     * Zeitleiste eines Senders ueber das ganze Fenster, oder null, solange fuer den Ausschnitt
     * ab [viewStartMs] (plus [marginMs] zu beiden Seiten) noch Daten fehlen. Ungeladene Zeiten
     * ausserhalb erscheinen als Luecke.
     */
    fun row(channelId: String, viewStartMs: Long, marginMs: Long = 0): List<Segment>? {
        version // Leser werden bei neuen Daten neu gezeichnet.
        val needed = blockRange(
            (viewStartMs - marginMs).coerceAtLeast(bounds.startMs),
            (viewStartMs + bounds.spanMs + marginMs).coerceAtMost(bounds.endMs),
            BLOCK_MS,
        )
        for (block in needed) if (blocks[BlockKey(channelId, block)] == null) return null

        var first = needed.first
        while (blocks.containsKey(BlockKey(channelId, first - 1))) first--
        var last = needed.last
        while (blocks.containsKey(BlockKey(channelId, last + 1))) last++
        val range = first..last
        rows[channelId]?.let { if (it.blocks == range) return it.segments }

        val programmes = ArrayList<Programme>()
        var lastStart = Long.MIN_VALUE
        for (block in range) {
            for (programme in blocks[BlockKey(channelId, block)].orEmpty()) {
                // Sendungen ueber eine Blockgrenze stehen in beiden Bloecken.
                if (programme.startMs > lastStart) {
                    programmes.add(programme)
                    lastStart = programme.startMs
                }
            }
        }
        val segments = timeline(programmes, bounds.startMs, bounds.endMs)
        rows[channelId] = RowData(range, segments)
        return segments
    }
}
