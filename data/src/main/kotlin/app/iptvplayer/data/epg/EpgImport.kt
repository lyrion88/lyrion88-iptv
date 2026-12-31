package app.iptvplayer.data.epg

import app.iptvplayer.core.Channel
import app.iptvplayer.core.xmltv.EpgMatcher
import app.iptvplayer.core.xmltv.XmltvChannel
import app.iptvplayer.core.xmltv.XmltvListener
import app.iptvplayer.core.xmltv.XmltvParser
import app.iptvplayer.core.xmltv.XmltvProgramme
import app.iptvplayer.core.xmltv.channelName
import java.io.InputStream

private const val BATCH = 1_000
private const val MAX_STORED_DESCRIPTION = 600
private const val DAY_MS = 86_400_000L

/**
 * Schreibt ein XMLTV-Dokument in die noch unsichtbare [generation].
 * [chosenIds] sind von Hand gewählte EPG-Kanäle, deren Sendungen ebenfalls gebraucht werden.
 * [checkAlive] wirft, wenn der Import abgebrochen werden soll.
 */
internal class EpgImport(
    private val dao: EpgDao,
    private val generation: Int,
    private val channels: List<Channel>,
    nowMs: Long,
    chosenIds: Collection<String>,
    private val checkAlive: () -> Unit,
) : XmltvListener {
    private val chosen = chosenIds.mapTo(HashSet()) { it.lowercase() }
    private val windowStart = nowMs - DAY_MS
    private val windowEnd = nowMs + 7 * DAY_MS

    private val providerIds = channels.mapNotNullTo(HashSet()) { it.epgId?.trim()?.lowercase()?.ifEmpty { null } }
    private val providerNames = channels.mapTo(HashSet()) { channelName(it.name).key }.apply { remove("") }

    private val declared = LinkedHashMap<String, XmltvChannel>()
    private val declaredByLowerId = HashMap<String, String>()
    private val wanted = HashSet<String>()
    private val withProgrammes = LinkedHashSet<String>()
    private val batch = ArrayList<ProgrammeRow>(BATCH)
    private var seen = 0

    override fun channel(channel: XmltvChannel) {
        tick()
        val known = declared[channel.id]
        declared[channel.id] = if (known == null) {
            channel
        } else {
            XmltvChannel(channel.id, (known.displayNames + channel.displayNames).distinct())
        }
        declaredByLowerId.putIfAbsent(channel.id.lowercase(), channel.id)
        // Vorauswahl mit Überschuss, die genaue Zuordnung folgt am Ende.
        if (channel.id.lowercase() in providerIds || channel.id.lowercase() in chosen ||
            channel.displayNames.any { channelName(it).key in providerNames }
        ) {
            wanted.add(channel.id)
        }
    }

    override fun wants(channelId: String): Boolean {
        tick()
        val lower = channelId.lowercase()
        return canonical(channelId) in wanted || lower in providerIds || lower in chosen
    }

    override fun programme(programme: XmltvProgramme) {
        if (programme.stopMs <= windowStart || programme.startMs >= windowEnd) return
        val id = canonical(programme.channelId)
        withProgrammes.add(id)
        batch.add(
            ProgrammeRow(
                generation = generation,
                epgChannelId = id,
                startMs = programme.startMs,
                stopMs = programme.stopMs,
                title = programme.title,
                subTitle = programme.subTitle,
                description = shorten(programme.description),
            ),
        )
        if (batch.size >= BATCH) write()
    }

    /** Die automatische Zuordnung, gültig nach [run]. Die Wahl des Nutzers kommt erst beim Umschalten dazu. */
    var automatic: List<MappingRow> = emptyList()
        private set

    var epgChannelIds: List<String> = emptyList()
        private set

    /** Liest alles ein und bereitet die Generation vor. Liefert die Zahl der gespeicherten Sendungen. */
    fun run(input: InputStream): Int {
        XmltvParser.parse(input, this)
        write()

        // Sendungen dürfen auch zu Kanälen gehören, die die Datei nirgends vorstellt.
        val all = declared.values.toList() + (withProgrammes - declared.keys).map { XmltvChannel(it, emptyList()) }
        automatic = mappings(generation, channels, all, withProgrammes::contains)
        epgChannelIds = all.map { it.id }
        // Auch die Automatik überstimmter Sender behält ihre Sendungen, damit man zu ihr zurückkann.
        val used = automatic.mapTo(HashSet()) { it.epgChannelId }
        withProgrammes.filterTo(used) { it.lowercase() in chosen }
        withProgrammes.chunked(50).forEach {
            checkAlive()
            dao.tidy(generation, it, used)
        }
        all.map { EpgChannelRow(generation, it.id, it.displayNames.joinToString("\n")) }
            .chunked(BATCH)
            .forEach {
                checkAlive()
                dao.insertChannels(it)
            }
        return dao.countProgrammes(generation)
    }

    private fun canonical(channelId: String): String =
        if (channelId in declared) channelId else declaredByLowerId[channelId.lowercase()] ?: channelId

    private fun tick() {
        if (++seen and 0xFF == 0) checkAlive()
    }

    private fun write() {
        checkAlive()
        if (batch.isEmpty()) return
        dao.insertProgrammes(batch)
        batch.clear()
    }

    private fun shorten(text: String): String {
        if (text.length <= MAX_STORED_DESCRIPTION) return text
        var end = MAX_STORED_DESCRIPTION - 1
        if (Character.isHighSurrogate(text[end - 1])) end--
        return text.substring(0, end).trimEnd() + "…"
    }
}

/**
 * Legt die Wahl des Nutzers über die Automatik. [choices] ordnet Sender-IDs einer EPG-ID zu, leer heißt
 * "Kein Programm". Fehlt der gewählte Kanal unter [epgChannelIds], bleibt es vorerst bei der Automatik.
 */
internal fun withChoices(
    generation: Int,
    automatic: List<MappingRow>,
    channels: List<Channel>,
    epgChannelIds: List<String>,
    choices: Map<String, String>,
): List<MappingRow> {
    if (choices.isEmpty()) return automatic
    val resolve = EpgIds(epgChannelIds)
    val result = automatic.associateByTo(LinkedHashMap()) { it.channelId }
    for (channel in channels) {
        val choice = choices[channel.id] ?: continue
        if (choice.isEmpty()) {
            result.remove(channel.id)
        } else {
            resolve.find(choice)?.let { result[channel.id] = MappingRow(generation, channel.id, it) }
        }
    }
    return result.values.toList()
}

/** Findet eine EPG-ID auch, wenn der Feed die Schreibweise geändert hat. */
internal class EpgIds(ids: List<String>) {
    private val exact = ids.toHashSet()
    private val lower = ids.associateBy { it.lowercase() }

    fun find(id: String): String? = if (id in exact) id else lower[id.lowercase()]
}

/** Die automatische Zuordnung aller Sender des Anbieters für eine Generation. */
internal fun mappings(
    generation: Int,
    channels: List<Channel>,
    epgChannels: List<XmltvChannel>,
    hasData: (String) -> Boolean,
): List<MappingRow> {
    val matcher = EpgMatcher(epgChannels, hasData)
    return channels.mapNotNull { channel -> matcher.match(channel)?.let { MappingRow(generation, channel.id, it) } }
}
