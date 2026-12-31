package app.iptvplayer.data.epg

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase

/** Von Hand gewählte Programmquelle je Sender. Ein leeres [epgChannelId] heißt "Kein Programm". */
@Entity(tableName = "choice")
internal data class ChoiceRow(@PrimaryKey val channelId: String, val epgChannelId: String)

@Dao
internal interface ChoiceDao {
    @Query("SELECT * FROM choice")
    suspend fun all(): List<ChoiceRow>

    @Query("SELECT epgChannelId FROM choice WHERE channelId = :channelId")
    suspend fun find(channelId: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: ChoiceRow)

    @Query("DELETE FROM choice WHERE channelId = :channelId")
    suspend fun delete(channelId: String)

    @Query("DELETE FROM choice")
    suspend fun clear()
}

/**
 * Bewusst getrennt von "epg.db": die ist nur ein Zwischenspeicher und wird bei einem Schemawechsel verworfen.
 * Die Wahl des Nutzers lässt sich nicht neu laden, hier braucht jede Änderung eine Migration.
 */
@Database(entities = [ChoiceRow::class], version = 1, exportSchema = true)
internal abstract class EpgChoiceDatabase : RoomDatabase() {
    abstract fun dao(): ChoiceDao

    companion object {
        fun open(context: Context): EpgChoiceDatabase =
            Room.databaseBuilder(context.applicationContext, EpgChoiceDatabase::class.java, "epg_choice.db")
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
    }
}
