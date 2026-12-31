package app.iptvplayer.data.user

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import app.iptvplayer.core.SharedKind
import app.iptvplayer.data.account.KeystoreCipher
import app.iptvplayer.data.account.SecretCipher
import java.io.Closeable

private const val DATABASE_NAME = "user.db"

/** Profile, Verlauf und Favoriten. Eine Instanz je Prozess, sonst erfahren die Flows nichts von Änderungen der anderen. */
class UserStore(
    context: Context,
    internal val cipher: SecretCipher = KeystoreCipher("iptv_user"),
    inMemory: Boolean = false,
) : Closeable {
    private val database: UserDatabase = run {
        val app = context.applicationContext
        val builder = if (inMemory) {
            Room.inMemoryDatabaseBuilder(app, UserDatabase::class.java)
        } else {
            Room.databaseBuilder(app, UserDatabase::class.java, DATABASE_NAME)
                .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
        }
        builder.addMigrations(UserDatabase.PROFILES).addCallback(UserDatabase.CREATED).build()
    }
    internal val dao = database.dao()

    /** Zugaenge liegen auch hier nicht im Klartext, der Rest ist nicht vertraulich. */
    internal fun protect(kind: SharedKind, value: String?): String? =
        if (kind == SharedKind.Account && value != null) cipher.encrypt(value) else value

    /** false, wenn der Wert nicht mehr lesbar ist. */
    internal fun reveal(row: SharedRow, use: (String?) -> Unit): Boolean {
        val stored = row.value
        val value = if (row.kind == SharedKind.Account && stored != null) cipher.decrypt(stored) ?: return false else stored
        use(value)
        return true
    }

    override fun close() = database.close()
}
