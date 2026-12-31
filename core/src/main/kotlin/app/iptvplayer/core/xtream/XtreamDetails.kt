package app.iptvplayer.core.xtream

import app.iptvplayer.core.Episode
import app.iptvplayer.core.Movie
import app.iptvplayer.core.MovieDetails
import app.iptvplayer.core.ProviderException
import app.iptvplayer.core.Season
import app.iptvplayer.core.Series
import app.iptvplayer.core.SeriesDetails
import java.io.InputStream
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Antworten von get_vod_info und get_series_info. */
object XtreamDetails {
    private const val MAX_BYTES = 16 shl 20

    /**
     * [known] ist der Listeneintrag und hat Vorrang. null, wenn die Antwort nichts ueber den Film enthaelt.
     */
    fun movie(input: InputStream, id: String, known: Movie?): MovieDetails? {
        val root = root(input) ?: return null
        val info = root["info"].obj()
        val data = root["movie_data"].obj()
        if (info.isNullOrEmpty() && data.isNullOrEmpty()) return null
        val empty = JsonObject(emptyMap())
        val i = info ?: empty
        val d = data ?: empty
        val title = known?.title ?: d["name"].line() ?: i["name"].line() ?: i["o_name"].line() ?: return null
        return MovieDetails(
            movie = Movie(
                id = id,
                title = title,
                categoryId = known?.categoryId ?: d.categoryId(),
                posterUrl = known?.posterUrl ?: i.imageUrl("movie_image", "cover_big", "cover"),
                year = known?.year ?: i.year() ?: d.year(),
                rating = known?.rating ?: i.rating() ?: d.rating(),
                addedAtMs = known?.addedAtMs ?: d["added"].epochMs() ?: 0,
                extension = known?.extension ?: d["container_extension"].extension() ?: "mp4",
            ),
            description = i["plot"].text() ?: i["description"].text().orEmpty(),
            backdropUrl = i.imageUrl("backdrop_path"),
            durationMs = i.durationMs(),
            genre = i["genre"].joined(),
            director = i["director"].joined(),
            cast = i["cast"].joined().ifEmpty { i["actors"].joined() },
        )
    }

    /** [known] ist der Listeneintrag und hat Vorrang. null, wenn die Antwort nichts ueber die Serie enthaelt. */
    fun series(input: InputStream, id: String, known: Series?): SeriesDetails? {
        val root = root(input) ?: return null
        val info = root["info"].obj() ?: JsonObject(emptyMap())
        val episodes = episodes(root["episodes"], id, known?.title ?: info["name"].line().orEmpty())
        if (info.isEmpty() && episodes.isEmpty()) return null
        val title = known?.title ?: info["name"].line() ?: info["title"].line() ?: return null

        val names = (root["seasons"] as? JsonArray).orEmpty().mapNotNull { entry ->
            val season = entry.obj() ?: return@mapNotNull null
            val number = season["season_number"].int() ?: return@mapNotNull null
            season["name"].line()?.let { number to it }
        }.toMap()

        return SeriesDetails(
            series = Series(
                id = id,
                title = title,
                categoryId = known?.categoryId ?: info.categoryId(),
                posterUrl = known?.posterUrl ?: info.imageUrl("cover"),
                backdropUrl = info.imageUrl("backdrop_path") ?: known?.backdropUrl,
                description = info["plot"].text() ?: info["description"].text() ?: known?.description.orEmpty(),
                genre = info["genre"].joined().ifEmpty { known?.genre.orEmpty() },
                year = known?.year ?: info.year(),
                rating = known?.rating ?: info.rating(),
                updatedAtMs = known?.updatedAtMs ?: info["last_modified"].epochMs() ?: 0,
            ),
            seasons = episodes.groupBy { it.season }.toSortedMap().map { (number, list) ->
                Season(number, names[number] ?: "Staffel $number", list.sortedBy { it.number })
            },
        )
    }

    private fun root(input: InputStream): JsonObject? {
        val root = XtreamParser.document(input, MAX_BYTES)
        if (root is JsonArray && root.isEmpty()) return null
        val result = root?.obj() ?: if (root == null) return null else throw ProviderException.InvalidResponse()
        if (result["user_info"].obj()?.get("auth").flag() == false) throw ProviderException.WrongCredentials()
        return result
    }

    private val episodeCode = Regex("""\bS\d{1,3}[ ._-]?E\d{1,4}\b""", RegexOption.IGNORE_CASE)

    /** Viele Anbieter schreiben "Serie - S01E02 - Titel", uebrig bleibt der Titel. null, wenn keiner dabei ist. */
    internal fun episodeTitle(raw: String, seriesTitle: String): String? {
        val code = episodeCode.find(raw) ?: return raw
        fun clean(part: String) = part.trim { it.isWhitespace() || it in "-–:|._" }.ifEmpty { null }
        return clean(raw.substring(code.range.last + 1))
            ?: clean(raw.substring(0, code.range.first))?.takeIf { !it.contains(seriesTitle, ignoreCase = true) }
    }

    /** Je nach Server eine Zuordnung Staffel -> Liste, eine Liste von Listen oder eine flache Liste. */
    private fun episodes(element: JsonElement?, seriesId: String, seriesTitle: String): List<Episode> {
        val result = LinkedHashMap<String, Episode>()

        fun add(entry: JsonElement, season: Int?, position: Int) {
            val episode = entry.obj() ?: return
            val id = episode["id"].id()?.takeIf { it !in result } ?: return
            val info = episode["info"].obj() ?: JsonObject(emptyMap())
            val number = episode["episode_num"].int() ?: (position + 1)
            result[id] = Episode(
                id = id,
                seriesId = seriesId,
                season = season ?: episode["season"].int() ?: 1,
                number = number,
                title = episode["title"].line()?.let { episodeTitle(it, seriesTitle) } ?: "Folge $number",
                description = info["plot"].text() ?: info["description"].text().orEmpty(),
                imageUrl = info.imageUrl("movie_image", "cover_big"),
                durationMs = info.durationMs(),
                extension = episode["container_extension"].extension() ?: "mp4",
            )
        }

        when (element) {
            is JsonObject -> for ((key, list) in element) {
                (list as? JsonArray)?.forEachIndexed { position, entry -> add(entry, key.toIntOrNull(), position) }
            }
            is JsonArray -> element.forEachIndexed { index, item ->
                if (item is JsonArray) {
                    item.forEachIndexed { position, entry ->
                        add(entry, entry.obj()?.get("season").int() ?: (index + 1), position)
                    }
                } else {
                    add(item, null, index)
                }
            }
            else -> Unit
        }
        return result.values.toList()
    }
}
