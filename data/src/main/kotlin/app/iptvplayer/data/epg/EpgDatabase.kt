package app.iptvplayer.data.epg

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

// Jede Zeile gehört zu einer Generation. Gelesen wird nur die in [StateRow] genannte,
// ein Import schreibt in die nächste und schaltet erst am Ende um.

@Entity(tableName = "programme", indices = [Index("generation", "epgChannelId", "startMs", unique = true)])
internal data class ProgrammeRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val generation: Int,
    val epgChannelId: String,
    val startMs: Long,
    val stopMs: Long,
    val title: String,
    val subTitle: String,
    val description: String,
)

/** [displayNames] sind durch Zeilenumbrüche getrennt. */
@Entity(tableName = "epg_channel", primaryKeys = ["generation", "id"])
internal data class EpgChannelRow(val generation: Int, val id: String, val displayNames: String)

@Entity(tableName = "mapping", primaryKeys = ["generation", "channelId"])
internal data class MappingRow(val generation: Int, val channelId: String, val epgChannelId: String)

@Entity(tableName = "state")
internal data class StateRow(
    @PrimaryKey val id: Int = 0,
    val generation: Int,
    val version: Int,
    val refreshedAtMs: Long?,
)

internal data class ProgrammeSlot(
    val startMs: Long,
    val stopMs: Long,
    val title: String,
    val subTitle: String,
    val description: String,
)

@Dao
internal abstract class EpgDao {
    @Query("SELECT * FROM state WHERE id = 0")
    abstract fun state(): StateRow?

    @Query("SELECT version FROM state WHERE id = 0")
    abstract fun version(): Flow<Int?>

    @Query("SELECT refreshedAtMs FROM state WHERE id = 0")
    abstract fun refreshedAtMs(): Flow<Long?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun putState(state: StateRow)

    /** Eine einzige Abfrage, damit ein Umschalten dazwischen keine halben Ergebnisse liefert. */
    @Query(
        """
        SELECT p.startMs, p.stopMs, p.title, p.subTitle, p.description
        FROM state s CROSS JOIN mapping m CROSS JOIN programme p
        WHERE s.id = 0 AND m.generation = s.generation AND m.channelId = :channelId
            AND p.generation = s.generation AND p.epgChannelId = m.epgChannelId
            AND p.startMs >= :earliestStartMs AND p.startMs < :toMs AND p.stopMs > :fromMs
        ORDER BY p.startMs
        """,
    )
    abstract suspend fun load(channelId: String, earliestStartMs: Long, fromMs: Long, toMs: Long): List<ProgrammeSlot>

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM state s CROSS JOIN mapping m CROSS JOIN programme p
            WHERE s.id = 0 AND m.generation = s.generation AND m.channelId = :channelId
                AND p.generation = s.generation AND p.epgChannelId = m.epgChannelId AND p.stopMs > :afterMs
        )
        """,
    )
    abstract suspend fun hasUpcoming(channelId: String, afterMs: Long): Boolean

    @Query(
        """
        SELECT startMs, stopMs, title, subTitle, description FROM programme
        WHERE generation = :generation AND epgChannelId = :epgChannelId
            AND startMs >= :earliestStartMs AND startMs < :toMs AND stopMs > :fromMs
        ORDER BY startMs
        """,
    )
    abstract fun programmesOf(
        generation: Int,
        epgChannelId: String,
        earliestStartMs: Long,
        fromMs: Long,
        toMs: Long,
    ): List<ProgrammeSlot>

    @Query("SELECT DISTINCT epgChannelId FROM programme WHERE generation = :generation AND stopMs > :afterMs")
    abstract fun channelsWithProgrammesAfter(generation: Int, afterMs: Long): List<String>

    @Query("SELECT epgChannelId FROM mapping WHERE generation = :generation AND channelId = :channelId")
    abstract fun mappingOf(generation: Int, channelId: String): String?

    @Query("DELETE FROM mapping WHERE generation = :generation AND channelId = :channelId")
    abstract fun deleteMapping(generation: Int, channelId: String)

    /** Ändert die Zuordnung eines Senders der aktiven Generation, null entfernt sie. */
    @Transaction
    open fun setMapping(channelId: String, epgChannelId: String?) {
        val state = state() ?: return
        deleteMapping(state.generation, channelId)
        if (epgChannelId != null) insertMappings(listOf(MappingRow(state.generation, channelId, epgChannelId)))
        putState(state.copy(version = state.version + 1))
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract fun insertProgrammes(rows: List<ProgrammeRow>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun insertChannels(rows: List<EpgChannelRow>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun insertMappings(rows: List<MappingRow>)

    @Query(
        """
        SELECT id FROM epg_channel WHERE generation = :generation AND id = :id COLLATE NOCASE
        ORDER BY id = :id DESC LIMIT 1
        """,
    )
    abstract fun findChannelId(generation: Int, id: String): String?

    @Query("SELECT * FROM epg_channel WHERE generation = :generation ORDER BY rowid")
    abstract fun channels(generation: Int): List<EpgChannelRow>

    @Query("SELECT DISTINCT epgChannelId FROM programme WHERE generation = :generation")
    abstract fun channelsWithProgrammes(generation: Int): List<String>

    @Query("SELECT COUNT(*) FROM programme WHERE generation = :generation")
    abstract fun countProgrammes(generation: Int): Int

    @Query("SELECT EXISTS(SELECT 1 FROM programme WHERE generation = :generation AND stopMs > :afterMs)")
    abstract fun hasProgrammesAfter(generation: Int, afterMs: Long): Boolean

    /** Kürzt Überschneidungen, damit je Kanal höchstens eine Sendung gleichzeitig läuft. */
    @Query(
        """
        UPDATE programme SET stopMs = (
            SELECT MIN(n.startMs) FROM programme n
            WHERE n.generation = programme.generation AND n.epgChannelId = programme.epgChannelId
                AND n.startMs > programme.startMs
        )
        WHERE generation = :generation AND epgChannelId = :epgChannelId AND stopMs > (
            SELECT MIN(n.startMs) FROM programme n
            WHERE n.generation = programme.generation AND n.epgChannelId = programme.epgChannelId
                AND n.startMs > programme.startMs
        )
        """,
    )
    abstract fun cutOverlaps(generation: Int, epgChannelId: String)

    @Query("DELETE FROM programme WHERE generation = :generation AND epgChannelId = :epgChannelId")
    abstract fun deleteProgrammes(generation: Int, epgChannelId: String)

    // Zwei Bereichsabfragen statt "!=", damit beide den Index nutzen.
    @Query("DELETE FROM programme WHERE id IN (SELECT id FROM programme WHERE generation < :keep LIMIT :limit)")
    abstract fun deleteProgrammesBelow(keep: Int, limit: Int): Int

    @Query("DELETE FROM programme WHERE id IN (SELECT id FROM programme WHERE generation > :keep LIMIT :limit)")
    abstract fun deleteProgrammesAbove(keep: Int, limit: Int): Int

    @Query("DELETE FROM epg_channel WHERE generation != :keep")
    abstract fun deleteChannelsExcept(keep: Int)

    @Query("DELETE FROM mapping WHERE generation != :keep")
    abstract fun deleteMappingsExcept(keep: Int)

    @Query("DELETE FROM mapping WHERE generation = :generation")
    abstract fun deleteMappings(generation: Int)

    /** Räumt fertig importierte Kanäle auf, je Block in einer Transaktion. */
    @Transaction
    open fun tidy(generation: Int, epgChannelIds: List<String>, used: Set<String>) {
        for (id in epgChannelIds) {
            if (id in used) cutOverlaps(generation, id) else deleteProgrammes(generation, id)
        }
    }

    @Transaction
    open fun replaceMappings(generation: Int, rows: List<MappingRow>) {
        deleteMappings(generation)
        insertMappings(rows)
        state()?.let { putState(it.copy(version = it.version + 1)) }
    }

    /** Macht [generation] sichtbar. */
    @Transaction
    open fun activate(generation: Int, refreshedAtMs: Long?) {
        putState(StateRow(generation = generation, version = (state()?.version ?: 0) + 1, refreshedAtMs = refreshedAtMs))
    }
}

@Database(
    entities = [ProgrammeRow::class, EpgChannelRow::class, MappingRow::class, StateRow::class],
    version = 1,
)
internal abstract class EpgDatabase : RoomDatabase() {
    abstract fun dao(): EpgDao

    companion object {
        fun open(context: Context): EpgDatabase =
            Room.databaseBuilder(context.applicationContext, EpgDatabase::class.java, "epg.db")
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                // Nur ein Zwischenspeicher: beim Schemawechsel lieber neu laden als migrieren.
                .fallbackToDestructiveMigration(true)
                .build()
    }
}
