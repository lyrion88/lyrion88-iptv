package app.iptvplayer.tv

import app.iptvplayer.core.CatalogRepository
import app.iptvplayer.core.Category
import app.iptvplayer.core.Channel
import app.iptvplayer.core.ContentKind
import app.iptvplayer.core.EpgRepository
import app.iptvplayer.core.Programme
import app.iptvplayer.core.ProviderException
import app.iptvplayer.core.TitleFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val NOW = 1_000_000_000L
private const val HOUR = 3_600_000L

class ContentSyncTest {
    private val calls = mutableListOf<String>()
    private var catalogError: ProviderException? = null
    private var epgError: ProviderException? = null
    private val catalogAt = MutableStateFlow<Long?>(null)
    private val epgAt = MutableStateFlow<Long?>(null)

    private val catalog = object : CatalogRepository {
        override val refreshedAtMs = catalogAt
        override suspend fun refresh() {
            calls += "catalog"
            catalogError?.let { throw it }
        }

        override fun categories(kind: ContentKind): Flow<List<Pair<Category, Int>>> = flowOf(emptyList())
        override fun channels(): Flow<List<Channel>> = flowOf(emptyList())
        override suspend fun movies(filter: TitleFilter) = error("unbenutzt")
        override suspend fun series(filter: TitleFilter) = error("unbenutzt")
        override suspend fun movieDetails(id: String) = error("unbenutzt")
        override suspend fun seriesDetails(id: String) = error("unbenutzt")
        override suspend fun storedSeriesDetails(id: String) = error("unbenutzt")
    }
    private val epg = object : EpgRepository {
        override val refreshedAtMs = epgAt
        override val version = flowOf(0)
        override suspend fun refresh() {
            calls += "epg"
            epgError?.let { throw it }
        }

        override suspend fun load(channelId: String, fromMs: Long, toMs: Long): List<Programme> = emptyList()
    }

    // Unconfined: start() laeuft bis zum Ende durch, bevor es zurueckkehrt.
    private val sync = ContentSync(catalog, epg, CoroutineScope(Dispatchers.Unconfined), remapEpg = { calls += "remap" }, now = { NOW })

    @Test
    fun `beim ersten Mal erst Katalog, dann Programm`() {
        sync.start()
        assertEquals(listOf("catalog", "epg"), calls)
        assertEquals(SyncState.Idle, sync.state.value)
    }

    @Test
    fun `frische Daten werden nicht neu geladen, ausser es wird verlangt`() {
        catalogAt.value = NOW - HOUR
        epgAt.value = NOW - HOUR
        sync.start()
        assertTrue(calls.isEmpty())
        sync.start(force = true)
        assertEquals(listOf("catalog", "epg"), calls)
    }

    @Test
    fun `nur das Programm ist veraltet`() {
        catalogAt.value = NOW - HOUR
        epgAt.value = NOW - 13 * HOUR
        sync.start()
        assertEquals(listOf("epg"), calls)
    }

    @Test
    fun `nach einem Fehler geht es beim naechsten Versuch weiter`() {
        catalogError = ProviderException.Unreachable()
        sync.start()
        assertTrue(sync.state.value is SyncState.Failed)
        catalogError = null
        sync.start()
        assertEquals(SyncState.Idle, sync.state.value)
        assertEquals(listOf("catalog", "catalog", "epg"), calls)
    }

    @Test
    fun `scheitert der Katalog, kommt das Programm mit der alten Senderliste trotzdem`() {
        catalogAt.value = NOW - 20 * HOUR
        catalogError = ProviderException.Unreachable()
        sync.start()
        assertEquals(listOf("catalog", "epg"), calls)
        assertTrue(sync.state.value is SyncState.Failed)
    }

    @Test
    fun `fehlt nur das Programm, sagt der Zustand das`() {
        epgError = ProviderException.InvalidResponse()
        sync.start()
        assertTrue((sync.state.value as SyncState.Failed).onlyEpg)
        catalogAt.value = NOW - 20 * HOUR
        catalogError = ProviderException.Unreachable()
        sync.start()
        assertFalse((sync.state.value as SyncState.Failed).onlyEpg)
    }

    @Test
    fun `ohne gueltigen Zugang wird kein Programm versucht`() {
        catalogAt.value = NOW - HOUR
        catalogError = ProviderException.AccountInactive()
        sync.start(force = true)
        assertEquals(listOf("catalog"), calls)
        assertTrue(sync.state.value is SyncState.Failed)
    }

    @Test
    fun `neue Senderliste wird frischem Programm neu zugeordnet`() {
        epgAt.value = NOW - HOUR
        sync.start()
        assertEquals(listOf("catalog", "remap"), calls)
    }
}
