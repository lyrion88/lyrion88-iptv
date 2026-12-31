package app.iptvplayer.core

enum class ContentKind { Live, Movie, Series }

/** Vom Anbieter vorgegeben, Reihenfolge inbegriffen. */
data class Category(val id: String, val name: String)

data class Channel(
    val id: String,
    val number: Int,
    val name: String,
    val categoryId: String = "",
    val logoUrl: String? = null,
    /** Kennung in den XMLTV-Daten, fehlt bei manchen Sendern. */
    val epgId: String? = null,
    /** Nur fuer Demo-Sender. Echte Adressen enthalten Zugangsdaten und entstehen erst beim Abspielen. */
    val streamUrl: String = "",
)

/** Listeneintrag. Alles Weitere steht in [MovieDetails]. */
data class Movie(
    val id: String,
    val title: String,
    val categoryId: String,
    val posterUrl: String?,
    val year: Int?,
    /** 0 bis 10 */
    val rating: Float?,
    val addedAtMs: Long,
    /** Dateiendung fuer die Wiedergabe, etwa "mkv". */
    val extension: String,
)

data class MovieDetails(
    val movie: Movie,
    val description: String,
    val backdropUrl: String?,
    val durationMs: Long?,
    val genre: String,
    val director: String,
    val cast: String,
)

data class Series(
    val id: String,
    val title: String,
    val categoryId: String,
    val posterUrl: String?,
    val backdropUrl: String?,
    val description: String,
    val genre: String,
    val year: Int?,
    val rating: Float?,
    val updatedAtMs: Long,
)

data class SeriesDetails(val series: Series, val seasons: List<Season>)

data class Season(val number: Int, val name: String, val episodes: List<Episode>)

data class Episode(
    val id: String,
    val seriesId: String,
    val season: Int,
    val number: Int,
    val title: String,
    val description: String,
    val imageUrl: String?,
    val durationMs: Long?,
    val extension: String,
)

/** Zeiten in Millisekunden seit 1970 (UTC). [endMs] gehoert nicht mehr zur Sendung. */
data class Programme(
    val channelId: String,
    val startMs: Long,
    val endMs: Long,
    val title: String,
    val description: String = "",
)
