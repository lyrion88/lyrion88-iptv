package app.iptvplayer.data.sync

import app.iptvplayer.core.ContentKind
import app.iptvplayer.core.DeviceSync
import app.iptvplayer.core.DeviceSyncException
import app.iptvplayer.core.DeviceSyncState
import app.iptvplayer.core.JoinStep
import app.iptvplayer.core.PairCode
import app.iptvplayer.core.Profile
import app.iptvplayer.core.SharedKind
import app.iptvplayer.core.WatchKind
import app.iptvplayer.core.sync.FavoriteContent
import app.iptvplayer.core.sync.HouseholdKey
import app.iptvplayer.core.sync.JoinHandshake
import app.iptvplayer.core.sync.JoinSecret
import app.iptvplayer.core.sync.JoinState
import app.iptvplayer.core.sync.ProfileContent
import app.iptvplayer.core.sync.SharedContent
import app.iptvplayer.core.sync.SyncContent
import app.iptvplayer.core.sync.SyncRequest
import app.iptvplayer.core.sync.SyncWire
import app.iptvplayer.core.sync.WatchContent
import app.iptvplayer.core.sync.WireEntry
import app.iptvplayer.core.sync.parseSyncServer
import app.iptvplayer.data.user.DeviceRow
import app.iptvplayer.data.user.FavoriteRow
import app.iptvplayer.data.user.Pending
import app.iptvplayer.data.user.ProfileRow
import app.iptvplayer.data.user.SharedRow
import app.iptvplayer.data.user.UserStore
import app.iptvplayer.data.user.WatchRow
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody

/**
 * Gleicht [store] mit dem eigenen Server ab. Regeln und Ablauf stehen in docs/SYNC.md.
 * Alles geht verschluesselt hinaus, der Server kennt den Schluessel nicht.
 */
class DeviceSyncImpl(
    private val store: UserStore,
    client: OkHttpClient,
    private val clock: () -> Long = System::currentTimeMillis,
) : DeviceSync {
    private class Server(val address: String, val token: String, val key: HouseholdKey)
    private class Status(val syncedAtMs: Long? = null, val problem: DeviceSyncException? = null)

    private val dao = store.dao
    private val http = client.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        // Sonst ginge das Token an die Adresse, auf die umgeleitet wird.
        .followRedirects(false)
        .build()
    private val mutex = Mutex()
    private val status = MutableStateFlow(Status())
    private var known: Server? = null

    /** Trennen wartet nicht, bis ein langer Abgleich durch ist. */
    @Volatile
    private var leaving = false

    override val state: Flow<DeviceSyncState> = combine(dao.deviceFlow(DeviceRow.SYNC_SERVER), status) { server, status ->
        if (server == null) DeviceSyncState.Off else DeviceSyncState.On(server, status.syncedAtMs, status.problem)
    }

    override suspend fun connect(server: String, code: String, deviceName: String) {
        val address = parseSyncServer(server) ?: throw DeviceSyncException.BadAddress()
        val digits = code.filter { it.isDigit() }
        if (digits.length != CODE_DIGITS && digits.length != CODE_DIGITS + SECRET_DIGITS) throw DeviceSyncException.WrongCode()
        mutex.withLock {
            val body = SyncWire.pairRequest(digits.take(CODE_DIGITS), deviceName)
            val answer = SyncWire.pairAnswer(post(address, "pair", null, body)) ?: throw DeviceSyncException.NotASyncServer()
            withContext(Dispatchers.Default) {
                val secret = digits.drop(CODE_DIGITS)
                val box = answer.keyBox
                val key = when {
                    box != null -> HouseholdKey.unbox(box, secret) ?: throw DeviceSyncException.WrongCode()
                    secret.isEmpty() -> HouseholdKey.create()
                    // Zu Geheimziffern gehoert immer ein Schluessel, der Server unterschlaegt ihn.
                    else -> throw DeviceSyncException.NotASyncServer()
                }
                remember(address, answer.token, key)
            }
        }
        syncNow()
    }

    private suspend fun remember(address: String, token: String, key: HouseholdKey) {
        dao.rememberServer(address, store.cipher.encrypt(token), store.cipher.encrypt(key.encode()))
        known = Server(address, token, key)
        status.value = Status()
    }

    override suspend fun join(
        server: String,
        deviceName: String,
        confirm: suspend () -> Boolean,
        onStep: (JoinStep) -> Unit,
    ) {
        val address = parseSyncServer(server) ?: throw DeviceSyncException.BadAddress()
        val handshake = withContext(Dispatchers.Default) { JoinHandshake.create() }
        val joinId = register(address, SyncWire.joinRequest(handshake.commit, deviceName), onStep)
        onStep(JoinStep.Waiting)

        var secret: JoinSecret? = null
        while (true) {
            val state = joinState(address, SyncWire.joinQuestion(joinId))
            when (state.status) {
                // Nur ein Angebot zaehlt: Wer ein zweites annaehme, liesse den Server nach passenden Ziffern suchen.
                "offer" -> if (secret == null) {
                    secret = withContext(Dispatchers.Default) {
                        handshake.finish(state.publicKey.orEmpty(), state.nonce.orEmpty())
                    } ?: throw DeviceSyncException.NotASyncServer()
                    joinState(address, SyncWire.joinReveal(joinId, handshake), repeated = true)
                }
                "revealed" -> onStep(JoinStep.ShowNumber((secret ?: throw DeviceSyncException.NotASyncServer()).number))
                "done" -> {
                    val token = state.token?.takeIf { it.isNotBlank() }
                    val key = secret?.open(state.keyBox.orEmpty())
                    if (token == null || key == null) throw DeviceSyncException.NotASyncServer()
                    if (!confirm()) throw DeviceSyncException.JoinClosed()
                    mutex.withLock { withContext(Dispatchers.Default) { remember(address, token, key) } }
                    syncNow()
                    return
                }
            }
            delay(JOIN_POLL_MS)
        }
    }

    /** Fragt, bis am Rechner ein Fenster offen ist. Die Reihenfolge soll fuer die Nutzer keine Rolle spielen. */
    private suspend fun register(address: String, request: String, onStep: (JoinStep) -> Unit): String {
        while (true) {
            val (code, answer) = send(address, "join", null, request)
            when {
                code in 200..299 -> return SyncWire.joinId(answer) ?: throw DeviceSyncException.NotASyncServer()
                code == 403 && SyncWire.error(answer) == "not_open" -> onStep(JoinStep.NotOpen(busy = false))
                code == 409 -> onStep(JoinStep.NotOpen(busy = true))
                code >= 500 -> throw DeviceSyncException.Unreachable()
                else -> throw DeviceSyncException.NotASyncServer()
            }
            delay(JOIN_WAIT_MS)
        }
    }

    /**
     * Kurze Aussetzer des Netzes sollen nicht von vorn anfangen lassen. [repeated]: Kam die Antwort nicht an, weiss
     * der Server den Schritt vielleicht schon und meldet einen Konflikt, der naechste Stand klaert es.
     */
    private suspend fun joinState(address: String, body: String, repeated: Boolean = false): JoinState {
        var failures = 0
        while (true) {
            val (code, answer) = try {
                send(address, "join", null, body)
            } catch (e: DeviceSyncException.Unreachable) {
                if (++failures > JOIN_RETRIES) throw e
                delay(JOIN_POLL_MS)
                continue
            }
            return when {
                code in 200..299 -> SyncWire.joinState(answer) ?: throw DeviceSyncException.NotASyncServer()
                code == 409 && repeated -> JoinState()
                code == 403 -> throw DeviceSyncException.JoinClosed()
                code >= 500 && ++failures <= JOIN_RETRIES -> {
                    delay(JOIN_POLL_MS)
                    continue
                }
                else -> throw DeviceSyncException.NotASyncServer()
            }
        }
    }

    override suspend fun disconnect() {
        leaving = true
        try {
            mutex.withLock {
                known = null
                dao.forgetServer()
                status.value = Status()
            }
        } finally {
            leaving = false
        }
    }

    override suspend fun pairCode(): PairCode = mutex.withLock {
        val server = server() ?: throw DeviceSyncException.Revoked()
        val secret = HouseholdKey.digits(SECRET_DIGITS)
        val box = withContext(Dispatchers.Default) { server.key.box(secret) }
        val answer = SyncWire.codeAnswer(post(server.address, "pair-codes", server.token, SyncWire.codeRequest(box)))
            ?: throw DeviceSyncException.NotASyncServer()
        answer.copy(code = answer.code + secret)
    }

    override suspend fun syncNow(): Boolean = mutex.withLock {
        val server = server() ?: return@withLock false
        try {
            var rounds = 0
            do {
                val cursor = dao.device(DeviceRow.SYNC_CURSOR)?.toLongOrNull() ?: 0
                val pending = dao.pending(BATCH)
                val request = withContext(Dispatchers.Default) { SyncWire.request(SyncRequest(cursor, pending.seal(server.key))) }
                val answer = SyncWire.response(post(server.address, "sync", server.token, request))
                    ?: throw DeviceSyncException.NotASyncServer()
                // Sonst liesse ein kaputter Server das Geraet endlos nachfragen.
                if (answer.more && answer.cursor <= cursor) throw DeviceSyncException.NotASyncServer()
                dao.merge(pending, withContext(Dispatchers.Default) { answer.entries.open(server.key) }, answer.cursor)
                // Der Rest folgt beim naechsten Mal, der Stand ist gespeichert.
            } while ((answer.more || pending.size == BATCH) && ++rounds < MAX_ROUNDS && !leaving)
            status.value = Status(clock())
            true
        } catch (e: DeviceSyncException) {
            status.value = Status(status.value.syncedAtMs, e)
            false
        }
    }

    override suspend fun keepSynced() {
        var failures = 0
        while (true) {
            if (dao.deviceFlow(DeviceRow.SYNC_SERVER).first { it != null } != null && syncNow()) {
                failures = 0
                withTimeoutOrNull(POLL_MS) {
                    dao.hasPending().first { it }
                    // Was gleich noch dazukommt, geht mit.
                    delay(COLLECT_MS)
                }
            } else {
                failures++
                delay(if (failures < 3) POLL_MS else RETRY_MS)
            }
        }
    }

    /** Adresse und Token für [AppUpdatesImpl], null ohne Verbindung. */
    internal suspend fun access(): Pair<String, String>? = mutex.withLock { server()?.let { it.address to it.token } }

    private suspend fun server(): Server? = known ?: run {
        val address = dao.device(DeviceRow.SYNC_SERVER) ?: return null
        val token = dao.device(DeviceRow.SYNC_TOKEN)?.let(store.cipher::decrypt)
        val key = dao.device(DeviceRow.SYNC_KEY)?.let(store.cipher::decrypt)?.let(HouseholdKey::decode)
        if (token == null || key == null) {
            status.value = Status(problem = DeviceSyncException.Revoked())
            return null
        }
        Server(address, token, key).also { known = it }
    }

    private suspend fun post(address: String, path: String, token: String?, body: String): String {
        val (code, answer) = send(address, path, token, body)
        when {
            code in 200..299 -> return answer
            code == 401 -> throw DeviceSyncException.Revoked()
            token == null && (code == 403 || code == 400) -> throw DeviceSyncException.WrongCode()
            code == 403 && path == "pair-codes" -> throw DeviceSyncException.PairingLocked()
            code == 409 -> throw DeviceSyncException.NeedsDeviceCode()
            code == 429 -> throw DeviceSyncException.TooManyAttempts()
            code >= 500 -> throw DeviceSyncException.Unreachable()
            else -> throw DeviceSyncException.NotASyncServer()
        }
    }

    /** Status und Antwort. */
    private suspend fun send(address: String, path: String, token: String?, body: String): Pair<Int, String> {
        val url = "$address/v1/$path".toHttpUrlOrNull() ?: throw DeviceSyncException.BadAddress()
        val request = Request.Builder().url(url).post(body.toRequestBody(JSON))
        if (token != null) request.header("Authorization", "Bearer $token")
        val call = http.newCall(request.build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) =
                    continuation.resumeWithException(DeviceSyncException.Unreachable())

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use { it.code to it.body.limitedText() }
                    } catch (e: DeviceSyncException) {
                        return continuation.resumeWithException(e)
                    } catch (_: IOException) {
                        return continuation.resumeWithException(DeviceSyncException.Unreachable())
                    }
                    continuation.resume(result)
                }
            })
        }
    }

    /** Eine Seite hat nach docs/SYNC.md rund 1 MiB. Mehr als das Vierfache soll den Speicher nicht fuellen. */
    private fun ResponseBody.limitedText(): String {
        if (source().request(MAX_ANSWER + 1)) throw DeviceSyncException.NotASyncServer()
        return source().readUtf8()
    }

    private fun Pending.seal(key: HouseholdKey): List<WireEntry> = buildList {
        fun add(content: SyncContent, updatedAtMs: Long) {
            SyncWire.seal(key, content, updatedAtMs)?.let(::add)
        }
        shared.forEach { row -> store.reveal(row) { add(SharedContent(row.kind.name, row.id, it), row.updatedAtMs) } }
        profiles.forEach { add(ProfileContent(it.id, it.name, it.color, it.avatar, it.createdAtMs, it.deleted), it.updatedAtMs) }
        watch.forEach {
            add(
                WatchContent(
                    it.profileId, it.source, it.kind.name, it.id, it.title, it.subtitle, it.imageUrl, it.parentId,
                    it.positionMs, it.durationMs,
                ),
                it.watchedAtMs,
            )
        }
        favorites.forEach { add(FavoriteContent(it.profileId, it.source, it.kind.name, it.id, it.favorite), it.updatedAtMs) }
    }

    /** Was erst eine neuere App kennt, faellt weg. */
    private fun List<WireEntry>.open(key: HouseholdKey): Pending {
        val profiles = mutableListOf<ProfileRow>()
        val watch = mutableListOf<WatchRow>()
        val favorites = mutableListOf<FavoriteRow>()
        val shared = mutableListOf<SharedRow>()
        for (entry in this) {
            val at = entry.updatedAtMs
            when (val content = SyncWire.open(key, entry)) {
                is ProfileContent -> with(content) {
                    profiles += ProfileRow(id, name.take(Profile.MAX_NAME), color, avatar, createdAtMs, at, deleted, dirty = false)
                }
                is WatchContent -> with(content) {
                    val kind = WatchKind.entries.find { it.name == kind } ?: return@with
                    watch += WatchRow(
                        profileId, source, kind, id, title, subtitle, imageUrl, parentId, positionMs, durationMs, at, dirty = false,
                    )
                }
                is FavoriteContent -> with(content) {
                    val kind = ContentKind.entries.find { it.name == kind } ?: return@with
                    favorites += FavoriteRow(profileId, source, kind, id, favorite, at, dirty = false)
                }
                is SharedContent -> with(content) {
                    val kind = SharedKind.entries.find { it.name == kind } ?: return@with
                    shared += SharedRow(kind, id, store.protect(kind, value), at, dirty = false)
                }
                null -> {}
            }
        }
        return Pending(profiles, watch, favorites, shared)
    }

    private companion object {
        const val CODE_DIGITS = 8
        const val SECRET_DIGITS = 16
        const val MAX_ANSWER = 4L * 1024 * 1024
        const val MAX_ROUNDS = 500

        /** So bleibt eine Anfrage auch mit den laengsten Titeln unter 1 MiB. */
        const val BATCH = 100
        const val POLL_MS = 20_000L
        const val RETRY_MS = 60_000L
        const val COLLECT_MS = 1_000L
        const val JOIN_POLL_MS = 1_000L
        const val JOIN_WAIT_MS = 2_000L
        const val JOIN_RETRIES = 10
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
