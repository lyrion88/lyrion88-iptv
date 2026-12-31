package app.iptvplayer.core

import java.io.File
import kotlinx.coroutines.flow.Flow

interface AccountRepository {
    /** null, solange kein Zugang eingerichtet ist. */
    val account: Flow<Account?>
    val info: Flow<AccountInfo?>

    /** Prueft die Daten beim Server und speichert sie erst danach. Wirft [ProviderException]. */
    suspend fun login(server: String, username: String, password: String): AccountInfo

    /** Uebernimmt den Zugang eines anderen Geraets ungeprueft. [latest] null: nichts tun. */
    suspend fun adopt(latest: suspend () -> Account?)

    /** Loescht Zugangsdaten und alle vom Anbieter geladenen Inhalte. */
    suspend fun logout()
}

sealed interface TitleFilter {
    data object All : TitleFilter
    data class InCategory(val categoryId: String) : TitleFilter

    /** Suche ueber alle Titel, Regeln wie [search]. */
    data class Search(val query: String) : TitleFilter

    /** Zuletzt hinzugefuegt, neueste zuerst. */
    data class Newest(val limit: Int) : TitleFilter

    /** Reihenfolge wie angegeben. Was es nicht mehr gibt, fehlt. */
    data class ByIds(val ids: List<String>) : TitleFilter
}

interface CatalogRepository {
    /** Reihenfolge des Anbieters, dazu die Anzahl der Eintraege. */
    fun categories(kind: ContentKind): Flow<List<Pair<Category, Int>>>

    fun channels(): Flow<List<Channel>>

    suspend fun movies(filter: TitleFilter): List<Movie>
    suspend fun series(filter: TitleFilter): List<Series>

    /** Laden beim Server, danach aus dem Zwischenspeicher. Werfen [ProviderException]. */
    suspend fun movieDetails(id: String): MovieDetails
    suspend fun seriesDetails(id: String): SeriesDetails

    /** Ohne den Server zu fragen, vielleicht veraltet. Null, wenn die Serie auf diesem Geraet nie offen war. */
    suspend fun storedSeriesDetails(id: String): SeriesDetails?

    /** Letzte Aktualisierung, bei der mindestens eine Art ankam, null vor der ersten. */
    val refreshedAtMs: Flow<Long?>

    /** Laedt Kategorien, Sender, Filme und Serien neu. Bei einem Fehler bleibt der alte Stand erhalten. */
    suspend fun refresh()
}

fun interface ProgrammeSource {
    /** Alle Sendungen des Senders ([Channel.id]), die [fromMs, toMs) beruehren, aufsteigend nach Startzeit. */
    suspend fun load(channelId: String, fromMs: Long, toMs: Long): List<Programme>
}

interface EpgRepository : ProgrammeSource {
    val refreshedAtMs: Flow<Long?>

    /** Steigt nach jedem Import, damit Zwischenspeicher verworfen werden koennen. */
    val version: Flow<Int>

    /** Importiert xmltv.php. Bei Abbruch oder Fehler bleibt das alte Programm erhalten. */
    suspend fun refresh()
}

/** Was der Nutzer fuer einen Sender als Programmquelle festgelegt hat. */
sealed interface EpgChoice {
    data object Automatic : EpgChoice

    /** Kein Programm, auch kein Ersatzprogramm. */
    data object Off : EpgChoice

    data class Manual(val epgChannelId: String) : EpgChoice
}

/** Kanal aus xmltv.php. [hasProgrammes] heisst: Sendungen sind gespeichert, nicht nur beim Anbieter vorhanden. */
data class EpgChannel(val id: String, val names: List<String>, val hasProgrammes: Boolean)

/**
 * [epgChannelId] ist der Kanal, der gerade gilt, null ohne Programm. Fehlt der gewaehlte Kanal im Feed
 * ([choiceMissing]), gilt solange die Automatik. [hasProgrammes]: fuer [epgChannelId] sind kommende Sendungen da.
 */
data class EpgAssignment(
    val choice: EpgChoice,
    val epgChannelId: String?,
    val hasProgrammes: Boolean,
    val choiceMissing: Boolean = false,
)

/** Manuelle EPG-Zuordnung. Die Wahl uebersteht Importe und neue Senderlisten. */
interface EpgAssignmentRepository {
    /** Alle Kanaele des importierten Programms, leer vor dem ersten Import. */
    suspend fun epgChannels(): List<EpgChannel>

    suspend fun assignment(channelId: String): EpgAssignment

    /** Alles von Hand Festgelegte, Schluessel ist der Sender. */
    suspend fun choices(): Map<String, EpgChoice>

    /** Wirkt sofort, laedt aber nichts. Fehlende Sendungen bringt erst [EpgRepository.refresh]. */
    suspend fun assign(channelId: String, choice: EpgChoice): EpgAssignment

    /** Gespeicherte Sendungen eines EPG-Kanals, fuer die Vorschau. [Programme.channelId] ist die EPG-ID. */
    suspend fun preview(epgChannelId: String, fromMs: Long, toMs: Long): List<Programme>
}

enum class WatchKind { Channel, Movie, Episode }

/** Traegt alles, was eine Kachel braucht, damit der Verlauf auch ohne Katalog lesbar ist. */
data class WatchItem(
    val kind: WatchKind,
    val id: String,
    val title: String,
    val subtitle: String = "",
    val imageUrl: String? = null,
    /** Bei Folgen die Serie, sonst null. */
    val parentId: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val watchedAtMs: Long = 0,
)

/** Eigene Daten des aktiven Profils. Ueberstehen jede Aktualisierung des Katalogs. */
interface UserDataRepository {
    /** Verlauf ueber alle Arten, hoechstens 10, neueste zuerst. Je Serie nur die letzte Folge. */
    val history: Flow<List<WatchItem>>

    /** IDs der letzten 10 Sender, Filme oder Serien, auch zu Ende gesehene, neueste zuerst. */
    fun recent(kind: ContentKind): Flow<List<String>>

    /**
     * Angefangene Filme und je Serie die zuletzt gesehene Folge, neueste zuerst. Ist die Folge zu Ende gesehen, geht es
     * mit der naechsten weiter. Zu Ende gesehene Filme fehlen.
     */
    val continueWatching: Flow<List<WatchItem>>

    /** Speichert Stelle und Zeitpunkt. */
    suspend fun saveWatched(item: WatchItem)

    /** Gemerkte Stelle, 0 am Anfang oder wenn schon zu Ende gesehen. */
    suspend fun position(kind: WatchKind, id: String): Long

    /** Stellen aller Folgen einer Serie, Schluessel ist die Folgen-ID. */
    suspend fun episodePositions(seriesId: String): Map<String, WatchItem>

    fun favorites(kind: ContentKind): Flow<Set<String>>
    suspend fun setFavorite(kind: ContentKind, id: String, favorite: Boolean)

    /** Loescht die Daten aller Profile und die Profile selbst, danach gibt es wieder nur das vorgegebene. */
    suspend fun clear()
}

/**
 * [color] zaehlt von 0 bis [COLORS] - 1, die Farben selbst kennt die Oberflaeche. [avatar] ist der Name einer Figur,
 * [OWN_IMAGE] fuer das Bild unter [SharedKind.Avatar] oder null fuer den Anfangsbuchstaben.
 */
data class Profile(val id: String, val name: String, val color: Int, val avatar: String? = null) {
    companion object {
        const val COLORS = 8
        const val OWN_IMAGE = "own"
        const val MAX_NAME = 40
    }
}

/** Es gibt immer mindestens ein Profil. */
interface ProfileRepository {
    /** In der Reihenfolge, in der sie angelegt wurden. */
    val profiles: Flow<List<Profile>>

    /** Das aktive, sonst das erste Profil. Gilt nur fuer dieses Geraet. */
    val active: Flow<Profile>

    suspend fun select(id: String)
    suspend fun create(name: String, color: Int, avatar: String? = null): Profile
    suspend fun update(profile: Profile)

    /** Loescht auch Verlauf und Favoriten des Profils. Das letzte bleibt stehen. */
    suspend fun delete(id: String)
}

/** Ohne Adressen in der Meldung. */
sealed class DeviceSyncException(message: String) : Exception(message) {
    /** Keine gueltige Adresse oder unverschluesselt ausserhalb des Heimnetzes. */
    class BadAddress : DeviceSyncException("bad address")
    class Unreachable : DeviceSyncException("unreachable")

    /** Unter der Adresse antwortet etwas anderes. */
    class NotASyncServer : DeviceSyncException("not a sync server")
    class WrongCode : DeviceSyncException("wrong code")
    /** Der Server hat schon Daten, die nur mit dem Code eines verbundenen Geraets lesbar werden. */
    class NeedsDeviceCode : DeviceSyncException("needs device code")
    class TooManyAttempts : DeviceSyncException("too many attempts")

    /** Der Server laesst nur noch ueber seine Verwaltung Geraete zu. */
    class PairingLocked : DeviceSyncException("pairing locked")

    /** Am Rechner abgebrochen, abgelaufen oder dreimal falsch eingetippt. */
    class JoinClosed : DeviceSyncException("join closed")

    /** Der Server kennt dieses Geraet nicht mehr. */
    class Revoked : DeviceSyncException("revoked")
}

sealed interface DeviceSyncState {
    data object Off : DeviceSyncState

    /** [syncedAtMs] ist der letzte Erfolg seit dem Start der App, [problem] der Fehler des letzten Versuchs. */
    data class On(val server: String, val syncedAtMs: Long?, val problem: DeviceSyncException?) : DeviceSyncState
}

/** Stand beim Verbinden mit vier Ziffern. */
sealed interface JoinStep {
    /** Am Rechner ist noch kein Fenster offen. [busy]: Es hat sich schon ein anderes Geraet gemeldet. */
    data class NotOpen(val busy: Boolean) : JoinStep
    data object Waiting : JoinStep

    /** [number] steht auf dem Fernseher und wird am Rechner eingetippt. */
    data class ShowNumber(val number: String) : JoinStep {
        override fun toString() = "ShowNumber(***)"
    }
}

data class PairCode(val code: String, val expiresAtMs: Long) {
    // Steckt den Schluessel des Haushalts mit drin.
    override fun toString() = "PairCode(***)"
}

enum class SharedKind {
    /** Zugang beim Anbieter, Kennung ist der Anbieter. */
    Account,

    /** Vorgaben, die nicht vom Fernseher abhaengen. */
    Setting,

    /** Kennung ist der Sender. */
    EpgChoice,

    /** Eigenes Bild eines Profils als Base64, Kennung ist das Profil. */
    Avatar,
}

/** Was fuer den ganzen Haushalt gilt. Der Stand hier geht dem im Geraet vor, wer etwas aendert, schreibt es zuerst hierher. */
interface SharedValues {
    /** null steht fuer geloescht. */
    fun all(kind: SharedKind): Flow<Map<String, String?>>

    /** Werte ueber rund 12.000 Bytes bleiben auf diesem Geraet. */
    suspend fun put(kind: SharedKind, id: String, value: String?)

    /** Fuer Altes, das nie ausdruecklich geteilt wurde: ueberschreibt nirgends etwas. */
    suspend fun putMissing(kind: SharedKind, id: String, value: String)
}

/** Abgleich der Profile zwischen den Geraeten, siehe docs/SYNC.md. */
interface DeviceSync {
    val state: Flow<DeviceSyncState>

    /** Wirft [DeviceSyncException]. Was schon auf dem Geraet liegt, kommt dazu. */
    suspend fun connect(server: String, code: String, deviceName: String)

    /**
     * Verbindet mit vier Ziffern, die am Rechner eingetippt werden. Wartet, bis der Aufrufer abbricht, dort jemand
     * bestaetigt oder ablehnt (dann [DeviceSyncException]). [confirm] fragt am Ende hier nach, siehe docs/SYNC.md.
     */
    suspend fun join(server: String, deviceName: String, confirm: suspend () -> Boolean, onStep: (JoinStep) -> Unit)

    /** Die Daten auf dem Geraet bleiben. */
    suspend fun disconnect()

    /** Code, mit dem sich ein weiteres Geraet verbindet. Wirft [DeviceSyncException]. */
    suspend fun pairCode(): PairCode

    /** Einmal senden und holen. Fehler stehen danach in [state]. false ohne Verbindung oder bei einem Fehler. */
    suspend fun syncNow(): Boolean

    /** Haelt den Abgleich aufrecht, bis der Aufrufer abbricht. */
    suspend fun keepSynced()
}

/** Die App, die der Server des Abgleichs gerade anbietet, siehe docs/SYNC.md. */
data class AppRelease(val versionCode: Int, val versionName: String, val size: Long, val sha256: String)

/** Ohne Adressen in der Meldung. */
sealed class AppUpdateException(message: String) : Exception(message) {
    class Unreachable : AppUpdateException("unreachable")

    /** Nicht verbunden, Gerät entfernt oder keine App mehr bereit. */
    class NotAvailable : AppUpdateException("not available")

    /** Größe oder Prüfwert passen nicht. */
    class Damaged : AppUpdateException("damaged")

    /** Die Datei ließ sich nicht schreiben. */
    class Storage : AppUpdateException("storage")
}

interface AppUpdates {
    /** null ohne Verbindung oder wenn keine App bereitliegt. Wirft [AppUpdateException.Unreachable]. */
    suspend fun latest(): AppRelease?

    /**
     * Lädt [release] nach [target]. [onProgress] läuft von 0 bis 1 auf einem Netzwerk-Thread. Wirft
     * [AppUpdateException], bei einem Fehler oder Abbruch bleibt keine Datei zurück.
     */
    suspend fun download(release: AppRelease, target: File, onProgress: (Float) -> Unit)
}
