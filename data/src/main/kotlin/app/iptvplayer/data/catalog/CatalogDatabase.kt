package app.iptvplayer.data.catalog

import android.content.Context
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Room
import androidx.room.RoomDatabase

// `position` ist die Reihenfolge des Anbieters, `searchName` das Ergebnis von searchKey().

@Entity(tableName = "categories", primaryKeys = ["kind", "id"], indices = [Index("kind", "position")])
internal data class CategoryRow(val kind: String, val id: String, val name: String, val position: Int)

@Entity(tableName = "channels", indices = [Index("number", "position"), Index("categoryId")])
internal data class ChannelRow(
    @PrimaryKey val id: String,
    val number: Int,
    val name: String,
    val categoryId: String,
    val logoUrl: String?,
    val epgId: String?,
    val position: Int,
)

@Entity(
    tableName = "movies",
    indices = [Index("position"), Index("categoryId", "position"), Index("addedAtMs")],
)
internal data class MovieRow(
    @PrimaryKey val id: String,
    val title: String,
    val categoryId: String,
    val posterUrl: String?,
    val year: Int?,
    val rating: Float?,
    val addedAtMs: Long,
    val extension: String,
    val position: Int,
    val searchName: String,
)

@Entity(
    tableName = "series",
    indices = [Index("position"), Index("categoryId", "position"), Index("updatedAtMs")],
)
internal data class SeriesRow(
    @PrimaryKey val id: String,
    val title: String,
    val categoryId: String,
    val posterUrl: String?,
    val backdropUrl: String?,
    val description: String,
    val genre: String,
    val year: Int?,
    val rating: Float?,
    val updatedAtMs: Long,
    val position: Int,
    val searchName: String,
)

/** Zwischenspeicher von get_vod_info, auch ohne Listeneintrag lesbar. */
@Entity(tableName = "movie_details")
internal data class MovieDetailsRow(
    @PrimaryKey val id: String,
    val title: String,
    val categoryId: String,
    val posterUrl: String?,
    val year: Int?,
    val rating: Float?,
    val addedAtMs: Long,
    val extension: String,
    val description: String,
    val backdropUrl: String?,
    val durationMs: Long?,
    val genre: String,
    val director: String,
    val cast: String,
    val fetchedAtMs: Long,
)

@Entity(tableName = "series_details")
internal data class SeriesDetailsRow(
    @PrimaryKey val id: String,
    val title: String,
    val categoryId: String,
    val posterUrl: String?,
    val backdropUrl: String?,
    val description: String,
    val genre: String,
    val year: Int?,
    val rating: Float?,
    val updatedAtMs: Long,
    val fetchedAtMs: Long,
)

@Entity(tableName = "seasons", primaryKeys = ["seriesId", "number"])
internal data class SeasonRow(val seriesId: String, val number: Int, val name: String)

@Entity(tableName = "episodes", primaryKeys = ["seriesId", "id"])
internal data class EpisodeRow(
    val seriesId: String,
    val id: String,
    val season: Int,
    val number: Int,
    val title: String,
    val description: String,
    val imageUrl: String?,
    val durationMs: Long?,
    val extension: String,
)

@Entity(tableName = "meta")
internal data class MetaRow(@PrimaryKey val name: String, val value: Long)

@Database(
    entities = [
        CategoryRow::class, ChannelRow::class, MovieRow::class, SeriesRow::class, MovieDetailsRow::class,
        SeriesDetailsRow::class, SeasonRow::class, EpisodeRow::class, MetaRow::class,
    ],
    version = 1,
    exportSchema = true,
)
internal abstract class CatalogDatabase : RoomDatabase() {
    abstract fun dao(): CatalogDao

    companion object {
        fun create(context: Context): CatalogDatabase =
            Room.databaseBuilder(context.applicationContext, CatalogDatabase::class.java, "catalog.db")
                // Alles hier laesst sich neu laden, eine Migration lohnt nicht.
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}
