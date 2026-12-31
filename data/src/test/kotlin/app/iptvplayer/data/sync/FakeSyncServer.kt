package app.iptvplayer.data.sync

import app.iptvplayer.core.sync.SyncRequest
import app.iptvplayer.core.sync.SyncResponse
import app.iptvplayer.core.sync.WireEntry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest

/** Haelt sich an docs/SYNC.md, aber nur im Speicher. */
class FakeSyncServer(private val now: () -> Long) : Dispatcher() {
    private val entries = LinkedHashMap<String, Pair<Long, WireEntry>>()
    private var seq = 0L
    private var keyBox: String? = null
    val bodies = mutableListOf<String>()
    val size get() = entries.size

    /** Status statt der richtigen Antwort, etwa fuer Ausfaelle. */
    var fail: Int? = null

    /** Antwort auf jeden Abgleich statt der richtigen. */
    var answer: String? = null
    var withholdKey = false
    var pairingLocked = false

    /** Die Verwaltung am Rechner, null solange dort kein Fenster offen ist. */
    var computer: FakeComputer? = null

    @Synchronized
    fun reset() = entries.clear()

    @Synchronized
    override fun dispatch(request: RecordedRequest): MockResponse {
        fail?.let { return MockResponse(code = it) }
        val body = request.body?.utf8().orEmpty()
        val path = request.url.encodedPath
        if (path == "/v1/join") {
            return computer?.answer(Json.parseToJsonElement(body).jsonObject)
                ?: MockResponse(code = 403, body = """{"error":"not_open"}""")
        }
        if (path == "/v1/pair") {
            val code = Json.parseToJsonElement(body).jsonObject.getValue("code").jsonPrimitive.content
            if (code == COMMAND_LINE && entries.isNotEmpty()) return MockResponse(code = 409)
            if (code != COMMAND_LINE && (code != DEVICE || keyBox == null)) return MockResponse(code = 403)
            val box = if (code == DEVICE && !withholdKey) "\"$keyBox\"" else "null"
            return MockResponse(body = """{"token":"geheim","deviceId":"d","keyBox":$box}""")
        }
        if (request.headers["Authorization"] != "Bearer geheim") return MockResponse(code = 401)
        if (path == "/v1/pair-codes") {
            if (pairingLocked) return MockResponse(code = 403)
            keyBox = Json.parseToJsonElement(body).jsonObject.getValue("keyBox").jsonPrimitive.content
            return MockResponse(body = """{"code":"$DEVICE","expiresAtMs":5}""")
        }
        bodies += body
        answer?.let { return MockResponse(body = it) }
        val input = Json.decodeFromString(SyncRequest.serializer(), body)
        for (entry in input.entries) {
            val value = entry.copy(updatedAtMs = minOf(entry.updatedAtMs, now()))
            if ((entries[entry.key]?.second?.updatedAtMs ?: -1) >= value.updatedAtMs) continue
            entries[entry.key] = ++seq to value
        }
        val newer = entries.values.filter { it.first > input.cursor }.sortedBy { it.first }
        val page = newer.take(PAGE)
        val answer = SyncResponse(page.lastOrNull()?.first ?: input.cursor, newer.size > PAGE, page.map { it.second })
        return MockResponse(body = Json.encodeToString(SyncResponse.serializer(), answer))
    }

    companion object {
        const val COMMAND_LINE = "12345678"
        const val DEVICE = "87654321"
        private const val PAGE = 150
    }
}
