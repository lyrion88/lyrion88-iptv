package app.iptvplayer.core

import java.net.URLEncoder

/** TS schaltet am schnellsten um. Nur wo der Zugang es nicht erlaubt, bleibt HLS. */
fun liveExtension(outputFormats: List<String>): String =
    if ("ts" !in outputFormats && "m3u8" in outputFormats) "m3u8" else "ts"

/** Alle Adressen der Xtream-Schnittstelle. Ergebnisse enthalten Zugangsdaten und gehoeren in kein Protokoll. */
class XtreamUrls(private val account: Account) {
    private val user = encode(account.username)
    private val password = encode(account.password)

    fun api(action: String? = null, vararg parameters: Pair<String, String>): String = buildString {
        append("${account.serverUrl}/player_api.php?username=$user&password=$password")
        if (action != null) append("&action=$action")
        for ((name, value) in parameters) append("&$name=${encode(value)}")
    }

    fun xmltv(): String = "${account.serverUrl}/xmltv.php?username=$user&password=$password"

    /** [extension] ist "ts" oder "m3u8". */
    fun live(channelId: String, extension: String = "ts"): String = stream("live", channelId, extension)

    fun movie(movie: Movie): String = stream("movie", movie.id, movie.extension)

    fun episode(episode: Episode): String = stream("series", episode.id, episode.extension)

    private fun stream(kind: String, id: String, extension: String) =
        "${account.serverUrl}/$kind/$user/$password/$id.$extension"

    private fun encode(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
}
