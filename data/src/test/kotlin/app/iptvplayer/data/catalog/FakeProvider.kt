package app.iptvplayer.data.catalog

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

/** player_api.php mit austauschbaren Antworten je `action`, ohne `action` ist der Schluessel "login". */
class FakeProvider : AutoCloseable {
    private val server = MockWebServer()

    val responses = ConcurrentHashMap<String, MockResponse>()
    val requests = CopyOnWriteArrayList<String>()

    /** Laeuft vor jeder Antwort, zum Anhalten in Tests. */
    @Volatile var beforeResponse: (String) -> Unit = {}

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val action = request.url.queryParameter("action") ?: "login"
                requests += action
                beforeResponse(action)
                return responses[action] ?: MockResponse.Builder().code(404).build()
            }
        }
        server.start()
        answer("login", """{"user_info":{"auth":1,"status":"Active","max_connections":"2"}}""")
    }

    val url get() = server.url("/").toString().removeSuffix("/")

    fun answer(action: String, body: String, code: Int = 200) {
        responses[action] = MockResponse.Builder().code(code).body(body).build()
    }

    /** Ein kleiner Katalog mit allen drei Arten. */
    fun fill() {
        answer(
            "get_live_categories",
            """[{"category_id":"2","category_name":"Zweite"},{"category_id":"1","category_name":"Erste"}]""",
        )
        answer(
            "get_live_streams",
            """[{"stream_id":10,"num":3,"name":"Drei","category_id":"1"},
                {"stream_id":11,"num":1,"name":"Eins","category_id":"2","epg_channel_id":"eins.de"},
                {"stream_id":12,"num":2,"name":"Zwei","category_id":"99"}]""",
        )
        answer("get_vod_categories", """[{"category_id":"5","category_name":"Drama"}]""")
        answer(
            "get_vod_streams",
            """[{"stream_id":1,"name":"Die Brücke","category_id":"5","added":"100","container_extension":"mkv"},
                {"stream_id":2,"name":"Straße 100% Zwei","category_id":"5","added":"300"},
                {"stream_id":3,"name":"Amélie und die Brücke","category_id":"6","added":"200"}]""",
        )
        answer("get_series_categories", """[{"category_id":"8","category_name":"Krimi"}]""")
        answer(
            "get_series",
            """[{"series_id":20,"name":"Tatort","category_id":"8","last_modified":"100",
                "plot":"${"x".repeat(1000)}"}]""",
        )
    }

    override fun close() = server.close()
}
