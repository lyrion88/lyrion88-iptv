package app.iptvplayer.data.user

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import app.iptvplayer.core.ContentKind
import app.iptvplayer.core.Profile
import app.iptvplayer.core.SharedKind
import app.iptvplayer.core.WatchItem
import app.iptvplayer.core.WatchKind
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/** Heisst auf jedem Geraet gleich, damit die ersten Profile beim Abgleich verschmelzen. */
internal const val DEFAULT_PROFILE = "default"

/** Der bisher einzige Anbieter, siehe docs/SYNC.md. */
const val MAIN_SOURCE = "main"

/**
 * Eine Zeile je gesehenem Sender, Film oder Folge. Bleibt auch nach dem Verlauf der letzten 10 erhalten.
 * [dirty] heisst in allen Tabellen: noch nicht beim Abgleich-Server.
 */
@Entity(
    tableName = "watch",
    primaryKeys = ["profileId", "source", "kind", "id"],
    indices = [Index("profileId", "watchedAtMs"), Index("parentId", "watchedAtMs"), Index("dirty")],
)
internal data class WatchRow(
    val profileId: String,
    val source: String,
    val kind: WatchKind,
    val id: String,
    val title: String,
    val subtitle: String,
    val imageUrl: String?,
    val parentId: String?,
    val positionMs: Long,
    val durationMs: Long,
    val watchedAtMs: Long,
    val dirty: Boolean,
) {
    fun toItem() = WatchItem(kind, id, title, subtitle, imageUrl, parentId, positionMs, durationMs, watchedAtMs)
}

/** Entfernte Favoriten bleiben mit [favorite] = false stehen, sonst kaemen sie beim Abgleich zurueck. */
@Entity(tableName = "favorite", primaryKeys = ["profileId", "source", "kind", "id"], indices = [Index("dirty")])
internal data class FavoriteRow(
    val profileId: String,
    val source: String,
    val kind: ContentKind,
    val id: String,
    val favorite: Boolean,
    val updatedAtMs: Long,
    val dirty: Boolean,
)

/** Geloeschte bleiben als Marke, sonst kaemen sie beim Abgleich zurueck. */
@Entity(tableName = "profile")
internal data class ProfileRow(
    @PrimaryKey val id: String,
    val name: String,
    val color: Int,
    val avatar: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val deleted: Boolean,
    val dirty: Boolean,
) {
    fun toProfile() = Profile(id, name, color.coerceIn(0, Profile.COLORS - 1), avatar)
}

/** Einzelwerte dieses Geraets: aktives Profil und Verbindung zum Abgleich-Server. */
@Entity(tableName = "device")
internal data class DeviceRow(@PrimaryKey val key: String, val value: String) {
    companion object {
        const val ACTIVE_PROFILE = "active_profile"
        const val SYNC_SERVER = "sync_server"
        const val SYNC_TOKEN = "sync_token"
        const val SYNC_KEY = "sync_key"
        const val SYNC_CURSOR = "sync_cursor"
    }
}

/** Siehe SharedValues. Zugaenge liegen in [value] verschluesselt, null steht fuer geloescht. */
@Entity(tableName = "shared", primaryKeys = ["kind", "id"])
internal data class SharedRow(
    val kind: SharedKind,
    val id: String,
    val value: String?,
    val updatedAtMs: Long,
    val dirty: Boolean,
)

internal class Pending(
    val profiles: List<ProfileRow>,
    val watch: List<WatchRow>,
    val favorites: List<FavoriteRow>,
    val shared: List<SharedRow>,
) {
    val size get() = profiles.size + watch.size + favorites.size + shared.size
}

@Dao
internal abstract class UserDao {
    /**
     * Je Serie zählt nur die zuletzt gesehene Folge. Bei gleicher Zeit entscheidet die Schreibreihenfolge
     * (rowid), die REPLACE bei jedem Speichern erneuert.
     */
    @Query(
        """
        SELECT * FROM watch AS w
        WHERE w.profileId = :profile AND w.source = '$MAIN_SOURCE'
            AND (w.kind != 'Episode' OR w.parentId IS NULL OR NOT EXISTS (
                SELECT 1 FROM watch AS n
                WHERE n.parentId = w.parentId AND n.kind = 'Episode' AND n.watchedAtMs >= w.watchedAtMs
                    AND n.profileId = w.profileId AND n.source = w.source
                    AND (n.watchedAtMs > w.watchedAtMs OR n.rowid > w.rowid)
            ))
        ORDER BY w.watchedAtMs DESC, w.rowid DESC
        LIMIT :limit
        """,
    )
    abstract fun history(profile: String, limit: Int): Flow<List<WatchRow>>

    @Query(
        """
        SELECT id FROM watch WHERE profileId = :profile AND source = '$MAIN_SOURCE' AND kind = :kind
        ORDER BY watchedAtMs DESC, rowid DESC LIMIT :limit
        """,
    )
    abstract fun recent(profile: String, kind: WatchKind, limit: Int): Flow<List<String>>

    @Query(
        """
        SELECT parentId FROM watch
        WHERE profileId = :profile AND source = '$MAIN_SOURCE' AND kind = 'Episode' AND parentId IS NOT NULL
        GROUP BY parentId ORDER BY MAX(watchedAtMs) DESC, MAX(rowid) DESC LIMIT :limit
        """,
    )
    abstract fun recentSeries(profile: String, limit: Int): Flow<List<String>>

    /** Vorauswahl für "Weiterschauen", die genauen Regeln stehen in [WatchProgress]. */
    @Query(
        """
        SELECT * FROM watch WHERE profileId = :profile AND source = '$MAIN_SOURCE' AND kind != 'Channel' AND positionMs > 0
        ORDER BY watchedAtMs DESC, rowid DESC
        """,
    )
    abstract fun positioned(profile: String): Flow<List<WatchRow>>

    @Query("SELECT * FROM watch WHERE profileId = :profile AND source = :source AND kind = :kind AND id = :id")
    abstract suspend fun find(profile: String, source: String, kind: WatchKind, id: String): WatchRow?

    @Query(
        """
        SELECT * FROM watch
        WHERE parentId = :seriesId AND profileId = :profile AND source = '$MAIN_SOURCE' AND kind = 'Episode'
        """,
    )
    abstract suspend fun episodes(profile: String, seriesId: String): List<WatchRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insert(row: WatchRow)

    /** Speichert fuer das aktive Profil. */
    @Transaction
    open suspend fun save(item: WatchItem, nowMs: Long) {
        val profile = activeProfile()
        val known = find(profile, MAIN_SOURCE, item.kind, item.id)
        insert(
            WatchRow(
                profile, MAIN_SOURCE, item.kind, item.id, item.title, item.subtitle, item.imageUrl, item.parentId,
                positionMs = item.positionMs.coerceAtLeast(0),
                // Der Player kennt die Dauer nicht in jedem Moment, eine bekannte bleibt dann stehen.
                durationMs = if (item.durationMs > 0) item.durationMs else known?.durationMs ?: 0,
                watchedAtMs = after(known?.watchedAtMs, nowMs),
                dirty = true,
            ),
        )
    }

    @Query(
        """
        SELECT id FROM favorite WHERE profileId = :profile AND source = '$MAIN_SOURCE' AND kind = :kind AND favorite
        ORDER BY updatedAtMs DESC, rowid DESC
        """,
    )
    abstract fun favorites(profile: String, kind: ContentKind): Flow<List<String>>

    @Query("SELECT * FROM favorite WHERE profileId = :profile AND source = :source AND kind = :kind AND id = :id")
    abstract suspend fun findFavorite(profile: String, source: String, kind: ContentKind, id: String): FavoriteRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insert(row: FavoriteRow)

    @Transaction
    open suspend fun saveFavorite(kind: ContentKind, id: String, favorite: Boolean, nowMs: Long) {
        val profile = activeProfile()
        val known = findFavorite(profile, MAIN_SOURCE, kind, id)
        if ((known?.favorite ?: false) == favorite) return
        insert(FavoriteRow(profile, MAIN_SOURCE, kind, id, favorite, after(known?.updatedAtMs, nowMs), dirty = true))
    }

    @Query("SELECT * FROM profile WHERE NOT deleted ORDER BY createdAtMs, id")
    abstract fun profiles(): Flow<List<ProfileRow>>

    @Query("SELECT * FROM profile WHERE id = :id")
    abstract suspend fun profile(id: String): ProfileRow?

    /** Fehlt das gewaehlte, etwa weil ein anderes Geraet es geloescht hat, gilt das erste. */
    @Query(
        """
        SELECT * FROM profile WHERE NOT deleted
        ORDER BY id != IFNULL((SELECT value FROM device WHERE `key` = '${DeviceRow.ACTIVE_PROFILE}'), ''), createdAtMs, id
        LIMIT 1
        """,
    )
    abstract fun active(): Flow<ProfileRow?>

    @Query(
        """
        SELECT id FROM profile WHERE NOT deleted
        ORDER BY id != IFNULL((SELECT value FROM device WHERE `key` = '${DeviceRow.ACTIVE_PROFILE}'), ''), createdAtMs, id
        LIMIT 1
        """,
    )
    protected abstract suspend fun activeId(): String?

    suspend fun activeProfile(): String = activeId() ?: DEFAULT_PROFILE

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insert(row: ProfileRow)

    @Transaction
    open suspend fun updateProfile(changed: Profile, nowMs: Long) {
        val known = profile(changed.id)?.takeIf { !it.deleted } ?: return
        val row = known.copy(name = changed.name, color = changed.color, avatar = changed.avatar)
        insert(row.copy(updatedAtMs = after(known.updatedAtMs, nowMs), dirty = true))
    }

    @Query("SELECT COUNT(*) FROM profile WHERE NOT deleted")
    protected abstract suspend fun profileCount(): Int

    @Transaction
    open suspend fun deleteProfile(id: String, nowMs: Long) {
        val known = profile(id) ?: return
        if (known.deleted || profileCount() <= 1) return
        if (findShared(SharedKind.Avatar, id) != null) saveShared(SharedKind.Avatar, id, null, nowMs)
        insert(known.copy(deleted = true, avatar = null, updatedAtMs = after(known.updatedAtMs, nowMs), dirty = true))
        clearProfile(id)
    }

    @Query("DELETE FROM watch WHERE profileId = :id")
    protected abstract suspend fun clearWatched(id: String)

    @Query("DELETE FROM favorite WHERE profileId = :id")
    protected abstract suspend fun clearFavorites(id: String)

    private suspend fun clearProfile(id: String) {
        clearWatched(id)
        clearFavorites(id)
    }

    @Query("SELECT * FROM shared WHERE kind = :kind")
    abstract fun shared(kind: SharedKind): Flow<List<SharedRow>>

    @Query("SELECT * FROM shared WHERE kind = :kind AND id = :id")
    abstract suspend fun findShared(kind: SharedKind, id: String): SharedRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insert(row: SharedRow)

    @Transaction
    open suspend fun saveShared(kind: SharedKind, id: String, value: String?, nowMs: Long) =
        insert(SharedRow(kind, id, value, after(findShared(kind, id)?.updatedAtMs, nowMs), dirty = true))

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertMissing(row: SharedRow)

    @Query("SELECT value FROM device WHERE `key` = :key")
    abstract suspend fun device(key: String): String?

    @Query("SELECT value FROM device WHERE `key` = :key")
    abstract fun deviceFlow(key: String): Flow<String?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insert(row: DeviceRow)

    @Query("DELETE FROM device WHERE `key` LIKE 'sync%'")
    abstract suspend fun forgetServer()

    @Transaction
    open suspend fun rememberServer(server: String, token: String, key: String) {
        insert(DeviceRow(DeviceRow.SYNC_SERVER, server))
        insert(DeviceRow(DeviceRow.SYNC_TOKEN, token))
        insert(DeviceRow(DeviceRow.SYNC_KEY, key))
        // Der neue Server kennt noch nichts von hier.
        insert(DeviceRow(DeviceRow.SYNC_CURSOR, "0"))
        allProfilesDirty()
        allWatchDirty()
        allFavoritesDirty()
        allSharedDirty()
    }

    @Query("UPDATE profile SET dirty = 1")
    protected abstract suspend fun allProfilesDirty()

    @Query("UPDATE watch SET dirty = 1")
    protected abstract suspend fun allWatchDirty()

    @Query("UPDATE favorite SET dirty = 1")
    protected abstract suspend fun allFavoritesDirty()

    @Query("UPDATE shared SET dirty = 1")
    protected abstract suspend fun allSharedDirty()

    @Query(
        """
        SELECT EXISTS (SELECT 1 FROM watch WHERE dirty) OR EXISTS (SELECT 1 FROM favorite WHERE dirty)
            OR EXISTS (SELECT 1 FROM profile WHERE dirty) OR EXISTS (SELECT 1 FROM shared WHERE dirty)
        """,
    )
    abstract fun hasPending(): Flow<Boolean>

    @Query("SELECT * FROM profile WHERE dirty LIMIT :limit")
    protected abstract suspend fun dirtyProfiles(limit: Int): List<ProfileRow>

    @Query("SELECT * FROM watch WHERE dirty ORDER BY watchedAtMs DESC LIMIT :limit")
    protected abstract suspend fun dirtyWatch(limit: Int): List<WatchRow>

    @Query("SELECT * FROM favorite WHERE dirty LIMIT :limit")
    protected abstract suspend fun dirtyFavorites(limit: Int): List<FavoriteRow>

    @Query("SELECT * FROM shared WHERE dirty LIMIT :limit")
    protected abstract suspend fun dirtyShared(limit: Int): List<SharedRow>

    /** Zugang und Profile zuerst, damit ein neues Geraet schnell etwas zeigen kann. */
    @Transaction
    open suspend fun pending(limit: Int): Pending {
        val shared = dirtyShared(limit)
        var left = limit - shared.size
        val profiles = dirtyProfiles(left)
        left -= profiles.size
        val watch = dirtyWatch(left)
        return Pending(profiles, watch, dirtyFavorites(left - watch.size), shared)
    }

    @Query("UPDATE shared SET dirty = 0 WHERE kind = :kind AND id = :id AND updatedAtMs = :sentMs")
    protected abstract suspend fun sharedSent(kind: SharedKind, id: String, sentMs: Long)

    @Query("UPDATE profile SET dirty = 0 WHERE id = :id AND updatedAtMs = :sentMs")
    protected abstract suspend fun profileSent(id: String, sentMs: Long)

    @Query(
        """
        UPDATE watch SET dirty = 0
        WHERE profileId = :profile AND source = :source AND kind = :kind AND id = :id AND watchedAtMs = :sentMs
        """,
    )
    protected abstract suspend fun watchSent(profile: String, source: String, kind: WatchKind, id: String, sentMs: Long)

    @Query(
        """
        UPDATE favorite SET dirty = 0
        WHERE profileId = :profile AND source = :source AND kind = :kind AND id = :id AND updatedAtMs = :sentMs
        """,
    )
    protected abstract suspend fun favoriteSent(profile: String, source: String, kind: ContentKind, id: String, sentMs: Long)

    /** Uebernimmt die Antwort des Servers auf [sent]. Was sich seit dem Senden hier geaendert hat, bleibt. */
    @Transaction
    open suspend fun merge(sent: Pending, received: Pending, cursor: Long) {
        sent.profiles.forEach { profileSent(it.id, it.updatedAtMs) }
        sent.watch.forEach { watchSent(it.profileId, it.source, it.kind, it.id, it.watchedAtMs) }
        sent.shared.forEach { sharedSent(it.kind, it.id, it.updatedAtMs) }
        sent.favorites.forEach { favoriteSent(it.profileId, it.source, it.kind, it.id, it.updatedAtMs) }

        var next = cursor
        for (row in received.profiles) {
            val known = profile(row.id)
            if (row == known || known != null && known.dirty && known.updatedAtMs > row.updatedAtMs) continue
            insert(row)
            if (row.deleted) clearProfile(row.id)
            // Hier schon geloescht, woanders spaeter geaendert: der Verlauf fehlt und muss noch einmal her.
            if (!row.deleted && known?.deleted == true) next = 0
        }
        if (profileCount() == 0) insert(defaultProfile().copy(id = UUID.randomUUID().toString()))
        val deleted = HashMap<String, Boolean>()
        suspend fun isDeleted(id: String) = deleted.getOrPut(id) { profile(id)?.deleted == true }
        for (row in received.watch) {
            if (isDeleted(row.profileId)) continue
            val known = find(row.profileId, row.source, row.kind, row.id)
            if (row == known || known != null && known.dirty && known.watchedAtMs > row.watchedAtMs) continue
            insert(row)
        }
        for (row in received.favorites) {
            if (isDeleted(row.profileId)) continue
            val known = findFavorite(row.profileId, row.source, row.kind, row.id)
            if (row == known || known != null && known.dirty && known.updatedAtMs > row.updatedAtMs) continue
            insert(row)
        }
        for (row in received.shared) {
            val known = findShared(row.kind, row.id)
            if (known == null || !known.dirty || known.updatedAtMs <= row.updatedAtMs) insert(row)
        }
        insert(DeviceRow(DeviceRow.SYNC_CURSOR, next.toString()))
    }

    @Query("DELETE FROM watch")
    protected abstract suspend fun clearWatched()

    @Query("DELETE FROM favorite")
    protected abstract suspend fun clearFavorites()

    @Query("DELETE FROM profile")
    protected abstract suspend fun clearProfiles()

    @Query("DELETE FROM shared")
    protected abstract suspend fun clearShared()

    @Query("DELETE FROM device")
    protected abstract suspend fun clearDevice()

    @Transaction
    open suspend fun clear() {
        clearWatched()
        clearFavorites()
        clearProfiles()
        clearShared()
        clearDevice()
        insert(defaultProfile())
    }

    companion object {
        const val DEFAULT_NAME = "Profil 1"

        /** Zeit 0: Auf einem neuen Geraet darf es den Namen von einem anderen nicht ueberschreiben. */
        fun defaultProfile() = ProfileRow(DEFAULT_PROFILE, DEFAULT_NAME, 0, null, 0, 0, deleted = false, dirty = true)

        /** Eine Aenderung gewinnt immer gegen den Stand, auf dem sie beruht, auch wenn die Uhr hier nachgeht. */
        private fun after(previousMs: Long?, nowMs: Long) = if (previousMs == null) nowMs else maxOf(nowMs, previousMs + 1)
    }
}

/** Eigene Datenbank, damit eine Aktualisierung des Katalogs die Daten des Nutzers nicht berührt. */
@Database(
    entities = [WatchRow::class, FavoriteRow::class, ProfileRow::class, SharedRow::class, DeviceRow::class],
    version = 2,
    exportSchema = true,
)
internal abstract class UserDatabase : RoomDatabase() {
    abstract fun dao(): UserDao

    companion object {
        val CREATED = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) = insertDefaultProfile(db)
        }

        /** Der bisherige Verlauf gehoert danach dem vorgegebenen Profil. */
        val PROFILES = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE watch RENAME TO watch_1")
                db.execSQL("ALTER TABLE favorite RENAME TO favorite_1")
                db.execSQL("DROP INDEX index_watch_watchedAtMs")
                db.execSQL("DROP INDEX index_watch_parentId_watchedAtMs")
                db.execSQL(
                    "CREATE TABLE watch (profileId TEXT NOT NULL, source TEXT NOT NULL, kind TEXT NOT NULL, id TEXT NOT NULL, " +
                        "title TEXT NOT NULL, subtitle TEXT NOT NULL, imageUrl TEXT, parentId TEXT, positionMs INTEGER NOT NULL, " +
                        "durationMs INTEGER NOT NULL, watchedAtMs INTEGER NOT NULL, dirty INTEGER NOT NULL, " +
                        "PRIMARY KEY(profileId, source, kind, id))",
                )
                db.execSQL("CREATE INDEX index_watch_profileId_watchedAtMs ON watch (profileId, watchedAtMs)")
                db.execSQL("CREATE INDEX index_watch_parentId_watchedAtMs ON watch (parentId, watchedAtMs)")
                db.execSQL("CREATE INDEX index_watch_dirty ON watch (dirty)")
                db.execSQL(
                    "CREATE TABLE favorite (profileId TEXT NOT NULL, source TEXT NOT NULL, kind TEXT NOT NULL, id TEXT NOT NULL, " +
                        "favorite INTEGER NOT NULL, updatedAtMs INTEGER NOT NULL, dirty INTEGER NOT NULL, " +
                        "PRIMARY KEY(profileId, source, kind, id))",
                )
                db.execSQL("CREATE INDEX index_favorite_dirty ON favorite (dirty)")
                db.execSQL(
                    "CREATE TABLE profile (id TEXT NOT NULL, name TEXT NOT NULL, color INTEGER NOT NULL, avatar TEXT, " +
                        "createdAtMs INTEGER NOT NULL, updatedAtMs INTEGER NOT NULL, deleted INTEGER NOT NULL, dirty INTEGER NOT NULL, PRIMARY KEY(id))",
                )
                db.execSQL(
                    "CREATE TABLE shared (kind TEXT NOT NULL, id TEXT NOT NULL, value TEXT, updatedAtMs INTEGER NOT NULL, " +
                        "dirty INTEGER NOT NULL, PRIMARY KEY(kind, id))",
                )
                db.execSQL("CREATE TABLE device (`key` TEXT NOT NULL, value TEXT NOT NULL, PRIMARY KEY(`key`))")
                db.execSQL(
                    "INSERT INTO watch SELECT '$DEFAULT_PROFILE', '$MAIN_SOURCE', kind, id, title, subtitle, imageUrl, parentId, " +
                        "positionMs, durationMs, watchedAtMs, 1 FROM watch_1 ORDER BY rowid",
                )
                db.execSQL(
                    "INSERT INTO favorite SELECT '$DEFAULT_PROFILE', '$MAIN_SOURCE', kind, id, 1, addedAtMs, 1 FROM favorite_1 ORDER BY rowid",
                )
                db.execSQL("DROP TABLE watch_1")
                db.execSQL("DROP TABLE favorite_1")
                insertDefaultProfile(db)
            }
        }

        private fun insertDefaultProfile(db: SupportSQLiteDatabase) = with(UserDao.defaultProfile()) {
            db.execSQL("INSERT INTO profile (id, name, color, createdAtMs, updatedAtMs, deleted, dirty) VALUES (?, ?, ?, ?, ?, 0, 1)", arrayOf<Any>(id, name, color, createdAtMs, updatedAtMs))
        }
    }
}
