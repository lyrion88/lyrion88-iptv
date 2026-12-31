package app.iptvplayer.data.catalog

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery
import app.iptvplayer.core.Channel
import app.iptvplayer.core.Movie
import app.iptvplayer.core.Series
import kotlinx.coroutines.flow.Flow

internal data class CategoryCount(val id: String, val name: String, val count: Int)

internal const val MOVIE_COLUMNS = "id, title, categoryId, posterUrl, year, rating, addedAtMs, extension"

/** Die Beschreibung ist fuer Listen gekuerzt, vollstaendig kommt sie mit den Details. */
internal const val SERIES_COLUMNS = "id, title, categoryId, posterUrl, backdropUrl, " +
    "substr(description, 1, 400) AS description, genre, year, rating, updatedAtMs"

private const val CATEGORIES = "SELECT c.id, c.name, (SELECT COUNT(*) FROM "
private const val CATEGORIES_END = " i WHERE i.categoryId = c.id) AS count FROM categories c WHERE c.kind = "

/** Alle Abfragen blockieren, der Aufrufer sorgt fuer den Hintergrund-Thread. */
@Dao
internal interface CatalogDao {
    @Query("$CATEGORIES channels$CATEGORIES_END'Live' ORDER BY c.position")
    fun liveCategories(): Flow<List<CategoryCount>>

    @Query("$CATEGORIES movies$CATEGORIES_END'Movie' ORDER BY c.position")
    fun movieCategories(): Flow<List<CategoryCount>>

    @Query("$CATEGORIES series$CATEGORIES_END'Series' ORDER BY c.position")
    fun seriesCategories(): Flow<List<CategoryCount>>

    @Query(
        "SELECT id, number, name, categoryId, logoUrl, epgId, '' AS streamUrl FROM channels ORDER BY number, position",
    )
    fun channels(): Flow<List<Channel>>

    @Query("SELECT $MOVIE_COLUMNS FROM movies ORDER BY position")
    fun movies(): List<Movie>

    @Query("SELECT $MOVIE_COLUMNS FROM movies WHERE categoryId = :categoryId ORDER BY position")
    fun moviesIn(categoryId: String): List<Movie>

    @Query("SELECT $MOVIE_COLUMNS FROM movies ORDER BY addedAtMs DESC, position LIMIT :limit")
    fun newestMovies(limit: Int): List<Movie>

    @Query("SELECT $MOVIE_COLUMNS FROM movies WHERE id = :id")
    fun movie(id: String): Movie?

    @Query("SELECT $SERIES_COLUMNS FROM series ORDER BY position")
    fun series(): List<Series>

    @Query("SELECT $SERIES_COLUMNS FROM series WHERE categoryId = :categoryId ORDER BY position")
    fun seriesIn(categoryId: String): List<Series>

    @Query("SELECT $SERIES_COLUMNS FROM series ORDER BY updatedAtMs DESC, position LIMIT :limit")
    fun newestSeries(limit: Int): List<Series>

    @Query(
        "SELECT id, title, categoryId, posterUrl, backdropUrl, description, genre, year, rating, updatedAtMs " +
            "FROM series WHERE id = :id",
    )
    fun seriesEntry(id: String): Series?

    @RawQuery
    fun searchMovies(query: SupportSQLiteQuery): List<Movie>

    @RawQuery
    fun searchSeries(query: SupportSQLiteQuery): List<Series>

    @Query("SELECT COUNT(*) FROM categories WHERE kind = :kind")
    fun categoryCount(kind: String): Int

    @Query("SELECT COUNT(*) FROM channels")
    fun channelCount(): Int

    @Query("SELECT COUNT(*) FROM movies")
    fun movieCount(): Int

    @Query("SELECT COUNT(*) FROM series")
    fun seriesCount(): Int

    // Doppelte Kennungen kommen bei Anbietern vor, der erste Eintrag gilt.
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertCategories(rows: List<CategoryRow>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertChannels(rows: List<ChannelRow>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertMovies(rows: List<MovieRow>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertSeries(rows: List<SeriesRow>)

    @Query("DELETE FROM categories WHERE kind = :kind")
    fun deleteCategories(kind: String)

    @Query("DELETE FROM channels")
    fun deleteChannels()

    @Query("DELETE FROM movies")
    fun deleteMovies()

    @Query("DELETE FROM series")
    fun deleteSeries()

    @Query("SELECT * FROM movie_details WHERE id = :id")
    fun movieDetails(id: String): MovieDetailsRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertMovieDetails(row: MovieDetailsRow)

    @Query("SELECT * FROM series_details WHERE id = :id")
    fun seriesDetails(id: String): SeriesDetailsRow?

    @Query("SELECT * FROM seasons WHERE seriesId = :seriesId ORDER BY number")
    fun seasons(seriesId: String): List<SeasonRow>

    @Query("SELECT * FROM episodes WHERE seriesId = :seriesId ORDER BY season, number, rowid")
    fun episodes(seriesId: String): List<EpisodeRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertSeriesDetails(row: SeriesDetailsRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertSeasons(rows: List<SeasonRow>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertEpisodes(rows: List<EpisodeRow>)

    @Query("DELETE FROM seasons WHERE seriesId = :seriesId")
    fun deleteSeasons(seriesId: String)

    @Query("DELETE FROM episodes WHERE seriesId = :seriesId")
    fun deleteEpisodes(seriesId: String)

    @Query("SELECT value FROM meta WHERE name = 'refreshedAt'")
    fun refreshedAt(): Flow<Long?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertMeta(row: MetaRow)

    @Query("DELETE FROM categories")
    fun deleteAllCategories()

    @Query("DELETE FROM movie_details")
    fun deleteAllMovieDetails()

    @Query("DELETE FROM series_details")
    fun deleteAllSeriesDetails()

    @Query("DELETE FROM seasons")
    fun deleteAllSeasons()

    @Query("DELETE FROM episodes")
    fun deleteAllEpisodes()

    @Query("DELETE FROM meta")
    fun deleteMeta()
}
