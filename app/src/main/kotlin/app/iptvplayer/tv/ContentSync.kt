package app.iptvplayer.tv

import app.iptvplayer.core.CatalogRepository
import app.iptvplayer.core.EpgRepository
import app.iptvplayer.core.ProviderException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val MAX_AGE_MS = 12 * 3_600_000L

sealed interface SyncState {
    data object Idle : SyncState
    data object LoadingCatalog : SyncState
    data object LoadingEpg : SyncState
    /** Ohne [reason] lag es nicht am Anbieter, etwa bei vollem Speicher. */
    data class Failed(val reason: ProviderException?, val onlyEpg: Boolean = false) : SyncState
}

/** Laedt nacheinander erst den Katalog, dann das Programm: die EPG-Zuordnung braucht die Senderliste. */
class ContentSync(
    private val catalog: CatalogRepository,
    private val epg: EpgRepository,
    private val scope: CoroutineScope,
    /** Prueft den Zugang und aktualisiert Ablaufdatum und erlaubte Streams. */
    private val checkAccount: suspend () -> Unit = {},
    /** Neue Sender dem vorhandenen Programm zuordnen, falls dieses noch frisch ist. */
    private val remapEpg: suspend () -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutableState = MutableStateFlow<SyncState>(SyncState.Idle)
    val state: StateFlow<SyncState> = mutableState
    private var job: Job? = null
    private var reload: Job? = null

    /** Ohne [force] nur, was aelter als zwoelf Stunden ist. Laeuft schon ein Abgleich, passiert nichts. */
    fun start(force: Boolean = false) {
        if (job?.isActive == true) return
        job = scope.launch {
            var failure: SyncState.Failed? = null
            var catalogLoaded = false
            if (force || isStale(catalog.refreshedAtMs.first())) {
                mutableState.value = SyncState.LoadingCatalog
                failure = attempt(checkAccount)
                // Ein fehlgeschlagener Abruf waere bei falschem oder abgelaufenem Zugang nur eine zweite Meldung.
                if (failure == null) failure = attempt { catalog.refresh() }
                catalogLoaded = failure == null
            }
            // Ohne gueltigen Zugang kaeme die Meldung sonst erst nach dem vergeblichen Programmabruf.
            val denied = failure?.reason.let {
                it is ProviderException.WrongCredentials || it is ProviderException.AccountInactive
            }
            // Mit einer aelteren Senderliste ist das Programm trotzdem nuetzlich.
            val hasCatalog = catalog.refreshedAtMs.first() != null || failure == null
            if (hasCatalog && !denied && (force || isStale(epg.refreshedAtMs.first()))) {
                mutableState.value = SyncState.LoadingEpg
                val epgFailure = attempt { epg.refresh() }?.copy(onlyEpg = true)
                // Fehlt beides, wiegt der Katalog schwerer.
                failure = failure ?: epgFailure
            } else if (catalogLoaded) {
                failure = attempt(remapEpg)
            }
            mutableState.value = failure ?: SyncState.Idle
        }
    }

    /** Nur das Programm, auf Wunsch des Nutzers. Laeuft das schon, gibt es dessen Job zurueck. */
    fun reloadEpg(): Job = reload?.takeIf { it.isActive } ?: scope.launch {
        mutableState.value = SyncState.LoadingEpg
        mutableState.value = attempt { epg.refresh() } ?: SyncState.Idle
    }.also { reload = it }

    /** Vor dem Abmelden, sonst schreibt ein laufender Abgleich in geloeschte Daten. */
    suspend fun stop() {
        job?.cancelAndJoin()
        reload?.cancelAndJoin()
        mutableState.value = SyncState.Idle
    }

    private suspend fun attempt(block: suspend () -> Unit): SyncState.Failed? = try {
        block()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: ProviderException) {
        SyncState.Failed(e)
    } catch (_: Exception) {
        SyncState.Failed(null)
    }

    private fun isStale(refreshedAtMs: Long?) = refreshedAtMs == null || now() - refreshedAtMs > MAX_AGE_MS
}
