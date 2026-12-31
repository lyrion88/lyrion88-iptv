package app.iptvplayer.core.sync

import app.iptvplayer.core.Account
import app.iptvplayer.core.PairCode
import app.iptvplayer.core.Profile
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Ein Eintrag, wie ihn der Server speichert. */
@Serializable
data class WireEntry(val key: String, val updatedAtMs: Long, val data: String)

@Serializable
data class SyncRequest(val cursor: Long, val entries: List<WireEntry>)

@Serializable
data class SyncResponse(val cursor: Long, val more: Boolean = false, val entries: List<WireEntry>)

/** Inhalt eines Eintrags vor dem Verschluesseln. */
@Serializable
sealed interface SyncContent {
    /** Was den Eintrag ausmacht, fuer [HouseholdKey.name]. */
    val identity: Array<String>
}

@Serializable
@SerialName("profile")
data class ProfileContent(
    val id: String,
    val name: String,
    val color: Int = 0,
    val avatar: String? = null,
    val createdAtMs: Long = 0,
    val deleted: Boolean = false,
) : SyncContent {
    override val identity get() = arrayOf("profile", id)
}

@Serializable
@SerialName("watch")
data class WatchContent(
    val profileId: String,
    val source: String,
    val kind: String,
    val id: String,
    val title: String = "",
    val subtitle: String = "",
    val imageUrl: String? = null,
    val parentId: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
) : SyncContent {
    override val identity get() = arrayOf("watch", profileId, source, kind, id)
}

@Serializable
@SerialName("favorite")
data class FavoriteContent(
    val profileId: String,
    val source: String,
    val kind: String,
    val id: String,
    val favorite: Boolean = false,
) : SyncContent {
    override val identity get() = arrayOf("favorite", profileId, source, kind, id)
}

@Serializable
@SerialName("shared")
data class SharedContent(val kind: String, val id: String, val value: String? = null) : SyncContent {
    override val identity get() = arrayOf("shared", kind, id)
}

class PairAnswer(val token: String, val keyBox: String?)

/** Antwort auf eine Frage nach dem Stand beim Verbinden, was fehlt, ist null. */
@Serializable
class JoinState(
    val status: String = "",
    val publicKey: String? = null,
    val nonce: String? = null,
    val token: String? = null,
    val keyBox: String? = null,
)

/** Nachrichten und Grenzen aus docs/SYNC.md. */
object SyncWire {
    @Serializable
    private class PairRequest(val code: String, val deviceName: String)

    @Serializable
    private class PairResponse(val token: String, val keyBox: String? = null)

    @Serializable
    private class JoinRequest(val commit: String, val deviceName: String)

    @Serializable
    private class JoinQuestion(val joinId: String)

    @Serializable
    private class JoinReveal(val joinId: String, val publicKey: String, val nonce: String)

    @Serializable
    private class JoinAnswer(val joinId: String)

    @Serializable
    private class ErrorAnswer(val error: String)

    @Serializable
    private class CodeRequest(val keyBox: String)

    @Serializable
    private class CodeResponse(val code: String, val expiresAtMs: Long)

    @Serializable
    private class AccountText(val server: String, val username: String, val password: String)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun pairRequest(code: String, deviceName: String): String =
        json.encodeToString(PairRequest.serializer(), PairRequest(code, deviceName(deviceName)))

    private fun deviceName(name: String) = clean(name, Profile.MAX_NAME).ifEmpty { "Fire TV" }

    fun joinRequest(commit: String, deviceName: String): String =
        json.encodeToString(JoinRequest.serializer(), JoinRequest(commit, deviceName(deviceName)))

    fun joinId(body: String): String? = decode(JoinAnswer.serializer(), body)?.joinId?.takeIf { it.isNotBlank() }

    fun joinQuestion(joinId: String): String = json.encodeToString(JoinQuestion.serializer(), JoinQuestion(joinId))

    fun joinReveal(joinId: String, handshake: JoinHandshake): String =
        json.encodeToString(JoinReveal.serializer(), JoinReveal(joinId, handshake.publicKey, handshake.nonce))

    fun joinState(body: String): JoinState? = decode(JoinState.serializer(), body)

    /** Kennung eines Fehlers, etwa "busy". */
    fun error(body: String): String? = decode(ErrorAnswer.serializer(), body)?.error

    /** Wie alle Antworten null, wenn sie nicht von einem Abgleich-Server stammt. */
    fun pairAnswer(body: String): PairAnswer? =
        decode(PairResponse.serializer(), body)?.takeIf { it.token.isNotBlank() }?.let { PairAnswer(it.token, it.keyBox) }

    fun codeRequest(keyBox: String): String = json.encodeToString(CodeRequest.serializer(), CodeRequest(keyBox))

    fun codeAnswer(body: String): PairCode? = decode(CodeResponse.serializer(), body)?.let { PairCode(it.code, it.expiresAtMs) }

    fun request(request: SyncRequest): String = json.encodeToString(SyncRequest.serializer(), request)

    fun response(body: String): SyncResponse? = decode(SyncResponse.serializer(), body)

    /** null, wenn der Eintrag groesser waere, als der Server annimmt. */
    fun seal(key: HouseholdKey, content: SyncContent, updatedAtMs: Long): WireEntry? {
        val name = key.name(*content.identity)
        val data = key.seal(name, json.encodeToString(SyncContent.serializer(), fit(content)))
        return if (data.length <= MAX_DATA) WireEntry(name, updatedAtMs, data) else null
    }

    /** null bei fremdem Schluessel und bei Arten, die erst eine neuere App kennt. */
    fun open(key: HouseholdKey, entry: WireEntry): SyncContent? =
        key.open(entry.key, entry.data)?.let { decode(SyncContent.serializer(), it) }

    fun accountText(account: Account): String =
        json.encodeToString(AccountText.serializer(), AccountText(account.serverUrl, account.username, account.password))

    fun account(text: String): Account? =
        decode(AccountText.serializer(), text)?.let { Account(it.server, it.username, it.password) }

    /** Die Texte kommen vom Anbieter und koennen beliebig lang sein. */
    private fun fit(content: SyncContent): SyncContent = if (content !is WatchContent) {
        content
    } else {
        content.copy(
            title = clean(content.title, MAX_TEXT),
            subtitle = clean(content.subtitle, MAX_TEXT),
            imageUrl = content.imageUrl?.takeIf { it.length <= MAX_IMAGE },
        )
    }

    /** Schneidet kein Zeichen aus zwei Haelften durch, das waere kein gueltiges UTF-8 mehr. */
    private fun clean(text: String, max: Int): String {
        val cut = text.trim().take(max)
        return if (cut.isNotEmpty() && cut.last().isHighSurrogate()) cut.dropLast(1) else cut
    }

    private fun <T> decode(serializer: KSerializer<T>, body: String): T? = try {
        json.decodeFromString(serializer, body)
    } catch (_: IllegalArgumentException) {
        null
    }

    private const val MAX_TEXT = 500
    private const val MAX_IMAGE = 2000
    private const val MAX_DATA = 16_384
}

private val PRIVATE_HOST = Regex(
    """localhost|127(\.\d+){3}|10(\.\d+){3}|192\.168(\.\d+){2}|172\.(1[6-9]|2\d|3[01])(\.\d+){2}|[^.]+\.(local|fritz\.box)""",
)

/**
 * Adresse ohne Schraegstrich am Ende. Das Token darf nicht unverschluesselt durchs Internet, deshalb geht http nur
 * im Heimnetz. null, wenn die Eingabe nicht taugt.
 */
fun parseSyncServer(input: String): String? {
    val text = input.trim()
    val scheme = if ("://" in text) text.substringBefore("://").lowercase() else "https"
    val rest = text.substringAfter("://").trimEnd('/')
    val host = rest.substringBefore('/').substringBefore(':').lowercase()
    if (host.isEmpty() || rest.any { it.isWhitespace() || it == '@' || it == '?' || it == '#' }) return null
    if (scheme != "https" && !(scheme == "http" && PRIVATE_HOST.matches(host))) return null
    return "$scheme://$rest"
}
