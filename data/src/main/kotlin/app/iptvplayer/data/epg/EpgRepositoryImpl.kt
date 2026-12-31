package app.iptvplayer.data.epg

import android.content.Context
import app.iptvplayer.core.Channel
import app.iptvplayer.core.EpgAssignment
import app.iptvplayer.core.EpgAssignmentRepository
import app.iptvplayer.core.EpgChannel
import app.iptvplayer.core.EpgChoice
import app.iptvplayer.core.EpgRepository
import app.iptvplayer.core.Programme
import app.iptvplayer.core.ProviderException
import app.iptvplayer.core.ProgrammeSource
import app.iptvplayer.core.epg.ShortEpgCache
import app.iptvplayer.core.xmltv.EpgMatcher
import app.iptvplayer.core.xmltv.XmltvChannel
import app.iptvplayer.core.xmltv.XmltvException
import app.iptvplayer.core.xmltv.XmltvParser
import app.iptvplayer.core.xtream.parseShortEpg
import app.iptvplayer.data.account.fetch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream

private const val DELETE_CHUNK = 2_000

/** get_short_epg kennt nur "jetzt und danach", weiter entfernte Zeiten lohnen keinen Abruf. */
private const val SHORT_HORIZON_MS = 24 * 3_600_000L

/** Aufrufer fragen "ab jetzt" und lesen die Uhr vor uns: ein knapp vergangenes Ende ist noch "jetzt". */
private const val NOW_TOLERANCE_MS = 60_000L

/** Der Zugang wurde während des Imports gelöscht. */
private class Discarded : RuntimeException()

/**
 * EPG aus xmltv.php in der eigenen Datenbank "epg.db", die Wahl des Nutzers in "epg_choice.db". Je Prozess nur eine
 * Instanz anlegen.
 *
 * @param xmltvUrl null, solange kein Zugang eingerichtet ist. Enthält Zugangsdaten.
 * @param channels die aktuelle Senderliste. Ist sie leer, wird nichts importiert.
 */
class EpgRepositoryImpl(
    context: Context,
    client: OkHttpClient,
    private val xmltvUrl: suspend () -> String?,
    private val channels: suspend () -> List<Channel>,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Adresse von get_short_epg für einen Sender, null ohne Zugang. Enthält Zugangsdaten. */
    private val shortEpgUrl: suspend (channelId: String) -> String? = { null },
) : EpgRepository, EpgAssignmentRepository {
    private val database = EpgDatabase.open(context)
    internal val dao = database.dao()
    private val choiceDatabase = EpgChoiceDatabase.open(context)
    private val choices = choiceDatabase.dao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val shortEpg = ShortEpgCache(scope, clock) { channelId ->
        val url = shortEpgUrl(channelId) ?: return@ShortEpgCache emptyList()
        client.fetch(url) { parseShortEpg(it, channelId) }
    }

    // xmltv.php wird oft erst beim Abruf erzeugt und braucht dafür lange.
    private val http = client.newBuilder()
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    /** Schützt alles, was schreibt. */
    private val writing = Mutex()

    /**
     * Schützt Wahl und Zuordnung. Getrennt von [writing], damit die Wahl nicht auf einen laufenden Import wartet.
     * Reihenfolge immer erst [writing], dann dieses.
     */
    private val assigning = Mutex()
    private val choiceRevision = AtomicInteger()

    @Volatile
    private var importedRevision = 0
    private val imports = AtomicInteger()
    private val epoch = AtomicInteger()

    @Volatile
    private var call: Call? = null

    override val refreshedAtMs: Flow<Long?> = dao.refreshedAtMs().distinctUntilChanged()

    override val version: Flow<Int> = dao.version().map { it ?: 0 }.distinctUntilChanged()

    /**
     * Wer während eines laufenden Imports aufruft, wartet auf dessen Ergebnis, statt erneut zu laden.
     * Ohne Zugang oder Sender passiert nichts.
     */
    override suspend fun refresh() {
        val importsBefore = imports.get()
        val epochBefore = epoch.get()
        val revisionBefore = choiceRevision.get()
        writing.withLock {
            // Ein Import, der vor der letzten Wahl begann, kennt deren Sendungen nicht.
            val covered = imports.get() != importsBefore && importedRevision >= revisionBefore
            if (covered || epoch.get() != epochBefore) return
            try {
                if (import(epochBefore)) imports.incrementAndGet()
            } catch (_: Discarded) {
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Ein von [clear] abgebrochener Abruf ist kein Fehler.
                if (epoch.get() == epochBefore) throw asProviderException(e)
            }
        }
    }

    /** Ordnet die Senderliste neu zu, ohne zu laden. Neu zugeordnete Sender ohne Daten füllt erst [refresh]. */
    suspend fun remap() {
        writing.withLock {
            val channels = channels()
            assigning.withLock {
                withContext(Dispatchers.IO) {
                    val generation = dao.state()?.generation ?: return@withContext
                    if (channels.isEmpty()) return@withContext
                    val epgChannels = storedChannels(generation)
                    val withData = dao.channelsWithProgrammes(generation).toHashSet()
                    val automatic = mappings(generation, channels, epgChannels, withData::contains)
                    val rows = withChoices(generation, automatic, channels, epgChannels.map { it.id }, storedChoices())
                    dao.replaceMappings(generation, rows)
                }
            }
        }
    }

    /** Aus der Datenbank, sonst "jetzt und danach" von get_short_epg. */
    override suspend fun load(channelId: String, fromMs: Long, toMs: Long): List<Programme> {
        val stored = fromDatabase(channelId, fromMs, toMs)
        if (stored.isNotEmpty() || !wantsShortEpg(channelId, fromMs, toMs)) return stored
        return shortEpg.get(channelId).filter { it.endMs > fromMs && it.startMs < toMs }
    }

    /** Wie [load], fragt aber nie beim Server. Für Ansichten, die viele Sender auf einmal zeigen. */
    val stored = ProgrammeSource { channelId, fromMs, toMs ->
        val result = fromDatabase(channelId, fromMs, toMs)
        if (result.isNotEmpty() || !wantsShortEpg(channelId, fromMs, toMs)) {
            result
        } else {
            shortEpg.cached(channelId).filter { it.endMs > fromMs && it.startMs < toMs }
        }
    }

    private suspend fun fromDatabase(channelId: String, fromMs: Long, toMs: Long): List<Programme> {
        if (toMs <= fromMs) return emptyList()
        return dao.load(channelId, earliestStart(fromMs), fromMs, toMs).map { it.toProgramme(channelId) }
    }

    private fun earliestStart(fromMs: Long) = if (fromMs < Long.MIN_VALUE + XmltvParser.MAX_DURATION_MS) {
        Long.MIN_VALUE
    } else {
        fromMs - XmltvParser.MAX_DURATION_MS
    }

    private fun ProgrammeSlot.toProgramme(channelId: String): Programme {
        val text = if (subTitle.isEmpty()) description else "$subTitle\n$description".trimEnd()
        return Programme(channelId, startMs, stopMs, title, text)
    }

    private suspend fun wantsShortEpg(channelId: String, fromMs: Long, toMs: Long): Boolean {
        val now = clock()
        if (toMs <= fromMs || toMs <= now - NOW_TOLERANCE_MS || fromMs >= now + SHORT_HORIZON_MS) return false
        val choice = choices.find(channelId)
        if (choice != null) {
            // "Kein Programm", oder der Nutzer hat die Quelle des Anbieters durch eine eigene ersetzt.
            if (choice.isEmpty()) return false
            if (withContext(Dispatchers.IO) { resolveStored(choice) } != null) return false
        }
        // Lücken im vorhandenen Programm sind kein Grund zu fragen.
        return !dao.hasUpcoming(channelId, now)
    }

    override suspend fun epgChannels(): List<EpgChannel> = withContext(Dispatchers.IO) {
        val generation = dao.state()?.generation ?: return@withContext emptyList()
        val withData = dao.channelsWithProgrammesAfter(generation, clock()).toHashSet()
        storedChannels(generation).map { EpgChannel(it.id, it.displayNames, it.id in withData) }
    }

    override suspend fun assignment(channelId: String): EpgAssignment = withContext(Dispatchers.IO) {
        val stored = choices.find(channelId)
        val mapped = dao.state()?.let { dao.mappingOf(it.generation, channelId) }
        val choice = when {
            stored == null -> EpgChoice.Automatic
            stored.isEmpty() -> EpgChoice.Off
            else -> EpgChoice.Manual(stored)
        }
        EpgAssignment(
            choice = choice,
            epgChannelId = mapped,
            hasProgrammes = mapped != null && dao.hasUpcoming(channelId, clock()),
            choiceMissing = choice is EpgChoice.Manual && resolveStored(choice.epgChannelId) == null,
        )
    }

    override suspend fun choices(): Map<String, EpgChoice> = storedChoices().mapValues { (_, id) ->
        if (id.isEmpty()) EpgChoice.Off else EpgChoice.Manual(id)
    }

    override suspend fun assign(channelId: String, choice: EpgChoice): EpgAssignment {
        val channel = channels().firstOrNull { it.id == channelId }
        assigning.withLock {
            withContext(Dispatchers.IO) {
                when (choice) {
                    EpgChoice.Automatic -> choices.delete(channelId)
                    EpgChoice.Off -> choices.put(ChoiceRow(channelId, ""))
                    is EpgChoice.Manual -> choices.put(ChoiceRow(channelId, choice.epgChannelId))
                }
                choiceRevision.incrementAndGet()
                val generation = dao.state()?.generation ?: return@withContext
                val chosen = (choice as? EpgChoice.Manual)?.let { resolveStored(it.epgChannelId) }
                val epgChannelId = when {
                    choice == EpgChoice.Off -> null
                    chosen != null -> chosen
                    channel == null -> null
                    else -> {
                        val withData = dao.channelsWithProgrammes(generation).toHashSet()
                        EpgMatcher(storedChannels(generation), withData::contains).match(channel)
                    }
                }
                dao.setMapping(channelId, epgChannelId)
            }
        }
        return assignment(channelId)
    }

    override suspend fun preview(epgChannelId: String, fromMs: Long, toMs: Long): List<Programme> =
        withContext(Dispatchers.IO) {
            val generation = dao.state()?.generation ?: return@withContext emptyList()
            dao.programmesOf(generation, epgChannelId, earliestStart(fromMs), fromMs, toMs)
                .map { it.toProgramme(epgChannelId) }
        }

    private fun storedChannels(generation: Int): List<XmltvChannel> = dao.channels(generation).map { row ->
        XmltvChannel(row.id, row.displayNames.split('\n').filter { it.isNotEmpty() })
    }

    /** Die Schreibweise von [epgChannelId] in der aktiven Generation, null, wenn es den Kanal dort nicht gibt. */
    private fun resolveStored(epgChannelId: String): String? {
        val generation = dao.state()?.generation ?: return null
        return dao.findChannelId(generation, epgChannelId)
    }

    private suspend fun storedChoices(): Map<String, String> = choices.all().associate { it.channelId to it.epgChannelId }

    /** Verwirft das gesamte EPG samt Wahl des Nutzers und bricht einen laufenden Import ab. Für das Abmelden. */
    suspend fun clear() {
        epoch.incrementAndGet()
        call?.cancel()
        writing.withLock {
            withContext(Dispatchers.IO) {
                assigning.withLock { choices.clear() }
                val active = dao.state()?.generation ?: 0
                deleteAllExcept(active)
                // Eine leere Generation aktivieren, dann die bisherige löschen.
                dao.activate(active + 1, null)
                deleteAllExcept(active + 1)
            }
        }
        // Zuletzt, damit nichts Altes im Speicher bleibt, was während des Löschens noch ankam.
        shortEpg.clear()
    }

    internal fun close() {
        scope.cancel()
        database.close()
        choiceDatabase.close()
    }

    /** false, wenn es nichts zu tun gab. */
    private suspend fun import(startEpoch: Int): Boolean {
        val url = xmltvUrl() ?: return false
        val channels = channels()
        if (channels.isEmpty()) return false

        return withContext(Dispatchers.IO) {
            val context = currentCoroutineContext()
            val checkAlive = {
                context.ensureActive()
                if (epoch.get() != startEpoch) throw Discarded()
            }
            val active = dao.state()?.generation ?: 0
            // Reste eines abgebrochenen Laufs
            deleteAllExcept(active)
            val next = active + 1
            val now = clock()

            val revision = choiceRevision.get()
            val chosen = storedChoices().values.filter { it.isNotEmpty() }
            val epgImport = EpgImport(dao, next, channels, now, chosen, checkAlive)
            val count = download(url, checkAlive) { body -> epgImport.run(body) }
            checkAlive()
            // Server liefern bei Störungen gern ein leeres Dokument. Brauchbares Programm bleibt dann stehen.
            if (count == 0 && dao.hasProgrammesAfter(active, now)) throw ProviderException.InvalidResponse()

            // Erst hier gelesen: eine während des Imports getroffene Wahl gilt schon.
            assigning.withLock {
                val automatic = epgImport.automatic
                dao.insertMappings(withChoices(next, automatic, channels, epgImport.epgChannelIds, storedChoices()))
                dao.activate(next, now)
            }
            importedRevision = revision
            deleteAllExcept(next)
            true
        }
    }

    private suspend fun <T> download(url: String, checkAlive: () -> Unit, read: (InputStream) -> T): T {
        // Selbst prüfen: die Fehlermeldung von OkHttp enthielte die Adresse.
        val address = url.toHttpUrlOrNull() ?: throw ProviderException.Unreachable()
        val request = Request.Builder().url(address).cacheControl(CacheControl.Builder().noStore().build()).build()
        return coroutineScope {
            val current = http.newCall(request)
            call = current
            // Blockierendes Lesen bemerkt den Abbruch nur, wenn die Verbindung geschlossen wird.
            val watcher = launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    current.cancel()
                }
            }
            try {
                checkAlive()
                current.execute().use { response ->
                    when {
                        response.code == 401 || response.code == 403 -> throw ProviderException.WrongCredentials()
                        response.code >= 500 -> throw ProviderException.Unreachable()
                        !response.isSuccessful -> throw ProviderException.InvalidResponse()
                    }
                    read(unzipped(response.body.byteStream()))
                }
            } catch (e: Exception) {
                // Nach einem Abbruch ist jeder Folgefehler nur der Abbruch selbst.
                ensureActive()
                throw e
            } finally {
                call = null
                watcher.cancel()
            }
        }
    }

    /** Manche Server schicken gzip, ohne es anzukündigen. */
    private fun unzipped(input: InputStream): InputStream {
        val pushback = PushbackInputStream(input, 2)
        val head = ByteArray(2)
        var size = 0
        while (size < 2) {
            val read = pushback.read(head, size, 2 - size)
            if (read < 0) break
            size += read
        }
        pushback.unread(head, 0, size)
        val gzip = size == 2 && head[0] == 0x1F.toByte() && head[1] == 0x8B.toByte()
        return if (gzip) GZIPInputStream(pushback, 16 * 1024) else pushback
    }

    private fun deleteAllExcept(keep: Int) {
        while (dao.deleteProgrammesBelow(keep, DELETE_CHUNK) > 0) continue
        while (dao.deleteProgrammesAbove(keep, DELETE_CHUNK) > 0) continue
        dao.deleteChannelsExcept(keep)
        dao.deleteMappingsExcept(keep)
    }

    /** Die Ursachen werden ersetzt, weil ihre Meldungen Adressen enthalten können. */
    private fun asProviderException(e: Exception): ProviderException = when (e) {
        is ProviderException -> e
        is XmltvException -> ProviderException.InvalidResponse(e)
        // Abgeschnittenes gzip schon im Kopf
        is EOFException ->
            ProviderException.InvalidResponse(XmltvException(XmltvException.Reason.Truncated))
        is IOException -> ProviderException.Unreachable(IOException(e.javaClass.simpleName))
        else -> ProviderException.InvalidResponse(IllegalStateException(e.javaClass.simpleName))
    }
}
