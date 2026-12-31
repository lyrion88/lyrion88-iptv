package app.iptvplayer.data.user

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import app.iptvplayer.core.ContentKind
import app.iptvplayer.core.WatchItem
import app.iptvplayer.core.WatchKind
import app.iptvplayer.data.account.SecretCipher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

/** Den Android Keystore gibt es unter Robolectric nicht. */
internal object PlainCipher : SecretCipher {
    override fun encrypt(plain: String) = "~" + plain.reversed()
    override fun decrypt(secret: String) = secret.drop(1).reversed()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class UserDataRepositoryImplTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var now = 1_000L
    private val store = UserStore(context, PlainCipher, inMemory = true)
    private val repository = UserDataRepositoryImpl(store, clock = { now })
    private val profiles = ProfileRepositoryImpl(store, clock = { now })

    @After
    fun close() = store.close()

    private fun movie(id: String, position: Long = 0, duration: Long = 2 * HOUR) =
        WatchItem(WatchKind.Movie, id, "Film $id", positionMs = position, durationMs = duration)

    private fun episode(id: String, series: String, position: Long = 0, duration: Long = HOUR) =
        WatchItem(WatchKind.Episode, id, "Folge $id", parentId = series, positionMs = position, durationMs = duration)

    private fun channel(id: String) = WatchItem(WatchKind.Channel, id, "Sender $id")

    private suspend fun save(item: WatchItem) {
        now += 1_000
        repository.saveWatched(item)
    }

    private suspend fun history() = repository.history.first().map { it.id }
    private suspend fun continueWatching() = repository.continueWatching.first().map { it.id }

    @Test
    fun savesAllFieldsWithTheClockTime() = runBlocking {
        val item = WatchItem(
            WatchKind.Episode, "e1", "Titel", "Staffel 1", "http://bild", "s1", 5 * MINUTE, HOUR, watchedAtMs = 7,
        )
        repository.saveWatched(item)

        assertEquals(listOf(item.copy(watchedAtMs = now)), repository.history.first())
    }

    @Test
    fun historyKeepsTheTenNewestOfAllKinds() = runBlocking {
        repeat(4) { save(channel("c$it")) }
        repeat(4) { save(movie("m$it")) }
        repeat(4) { save(episode("e$it", "series$it")) }

        assertEquals(listOf("e3", "e2", "e1", "e0", "m3", "m2", "m1", "m0", "c3", "c2"), history())
    }

    @Test
    fun recentChannelsAreNotDisplacedByMovies() = runBlocking {
        repeat(12) { save(channel("c$it")) }
        repeat(10) { save(movie("m$it")) }
        assertEquals((11 downTo 2).map { "c$it" }, repository.recent(ContentKind.Live).first())
        assertEquals((9 downTo 0).map { "m$it" }, repository.recent(ContentKind.Movie).first())
    }

    @Test
    fun recentSeriesListsEachSeriesOnceEvenWhenFinished() = runBlocking {
        save(episode("a1", "a", position = 10 * MINUTE))
        save(episode("b1", "b", position = 10 * MINUTE))
        repeat(12) { save(movie("m$it")) }
        save(episode("a2", "a", position = 45 * MINUTE, duration = 45 * MINUTE))

        assertEquals(listOf("a", "b"), repository.recent(ContentKind.Series).first())
    }

    @Test
    fun watchingAgainMovesAnEntryToTheFront() = runBlocking {
        save(movie("a"))
        save(movie("b"))
        save(movie("a"))

        assertEquals(listOf("a", "b"), history())
    }

    @Test
    fun historyShowsOnlyTheLatestEpisodeOfASeriesButKeepsPositions() = runBlocking {
        save(episode("e1", "s", position = 10 * MINUTE))
        save(movie("m"))
        save(episode("e2", "s", position = 20 * MINUTE))
        save(episode("x1", "other"))

        assertEquals(listOf("x1", "e2", "m"), history())
        assertEquals(10 * MINUTE, repository.position(WatchKind.Episode, "e1"))
        assertEquals(setOf("e1", "e2"), repository.episodePositions("s").keys)
    }

    @Test
    fun entriesWithTheSameTimeFollowTheWriteOrder() = runBlocking {
        repository.saveWatched(episode("e1", "s"))
        repository.saveWatched(episode("e2", "s"))
        repository.saveWatched(episode("e1", "s"))

        assertEquals(listOf("e1"), history())
    }

    @Test
    fun manyEpisodesDoNotPushOtherSeriesOutOfTheHistory() = runBlocking {
        save(movie("m"))
        repeat(30) { save(episode("e$it", "s")) }

        assertEquals(listOf("e29", "m"), history())
    }

    @Test
    fun continueWatchingSkipsNotStartedFinishedAndChannels() = runBlocking {
        save(channel("c"))
        save(movie("opened", position = 9_999))
        save(movie("started", position = 10_000))
        save(movie("percent", position = 114 * MINUTE)) // 95 %
        save(movie("remaining", position = HOUR - 2 * MINUTE + 1, duration = HOUR))
        save(movie("almost", position = HOUR - 4 * MINUTE, duration = HOUR))
        save(movie("unknownDuration", position = 10 * HOUR, duration = 0))

        assertEquals(listOf("unknownDuration", "almost", "started"), continueWatching())
    }

    @Test
    fun shortClipIsNotFinishedAtItsStart() {
        assertTrue(WatchProgress.isResumable(20_000, 90_000))
        assertTrue(WatchProgress.isFinished(60_000, 90_000))
    }

    @Test
    fun continueWatchingShowsOneEpisodePerSeries() = runBlocking {
        save(episode("e1", "s", position = 10 * MINUTE))
        save(episode("e2", "s", position = 10 * MINUTE))
        save(movie("m", position = 10 * MINUTE))
        save(episode("e3", "s", position = HOUR))

        // Zu Ende gesehen: Die Serie bleibt, sie geht mit der naechsten Folge weiter.
        assertEquals(listOf("e3", "m"), continueWatching())
    }

    @Test
    fun positionIsZeroAtTheStartAndAfterTheEnd() = runBlocking {
        save(movie("start", position = 5_000))
        save(movie("middle", position = HOUR))
        save(movie("end", position = 2 * HOUR))
        save(movie("unknown", position = 5 * MINUTE, duration = 0))

        assertEquals(0L, repository.position(WatchKind.Movie, "start"))
        assertEquals(HOUR, repository.position(WatchKind.Movie, "middle"))
        assertEquals(0L, repository.position(WatchKind.Movie, "end"))
        assertEquals(5 * MINUTE, repository.position(WatchKind.Movie, "unknown"))
        assertEquals(0L, repository.position(WatchKind.Movie, "never"))
    }

    @Test
    fun sameIdOfAnotherKindIsAnotherEntry() = runBlocking {
        save(movie("1", position = HOUR))
        save(episode("1", "s", position = 10 * MINUTE))

        assertEquals(HOUR, repository.position(WatchKind.Movie, "1"))
        assertEquals(10 * MINUTE, repository.position(WatchKind.Episode, "1"))
    }

    @Test
    fun episodePositionsContainFinishedEpisodes() = runBlocking {
        save(episode("done", "s", position = HOUR))
        save(episode("half", "s", position = 30 * MINUTE))
        save(episode("foreign", "t", position = 30 * MINUTE))

        val positions = repository.episodePositions("s")

        assertEquals(setOf("done", "half"), positions.keys)
        val done = positions.getValue("done")
        assertTrue(WatchProgress.isFinished(done.positionMs, done.durationMs))
    }

    @Test
    fun unknownDurationKeepsTheKnownOne() = runBlocking {
        save(movie("m", position = 10 * MINUTE))
        save(movie("m", position = 20 * MINUTE, duration = 0))
        save(movie("n", position = -5, duration = Long.MIN_VALUE + 1))

        val items = repository.history.first().associateBy { it.id }
        assertEquals(2 * HOUR, items.getValue("m").durationMs)
        assertEquals(20 * MINUTE, items.getValue("m").positionMs)
        assertEquals(0L, items.getValue("n").durationMs)
        assertEquals(0L, items.getValue("n").positionMs)
    }

    @Test
    fun flowsFollowChanges() = runBlocking {
        save(movie("a"))
        assertEquals(listOf("a"), history())
        save(movie("b", position = HOUR))

        withTimeout(5_000) {
            repository.history.first { it.size == 2 }
            repository.continueWatching.first { it.isNotEmpty() }
        }
        Unit
    }

    @Test
    fun favoritesAreSeparatedByKind() = runBlocking {
        repository.setFavorite(ContentKind.Movie, "1", true)
        repository.setFavorite(ContentKind.Movie, "1", true)
        repository.setFavorite(ContentKind.Movie, "2", true)
        repository.setFavorite(ContentKind.Series, "1", true)
        repository.setFavorite(ContentKind.Movie, "2", false)

        assertEquals(setOf("1"), repository.favorites(ContentKind.Movie).first())
        assertEquals(setOf("1"), repository.favorites(ContentKind.Series).first())
        assertEquals(emptySet<String>(), repository.favorites(ContentKind.Live).first())
    }

    @Test
    fun clearRemovesEverything() = runBlocking {
        save(movie("m", position = HOUR))
        repository.setFavorite(ContentKind.Live, "c", true)

        repository.clear()

        assertEquals(emptyList<String>(), history())
        assertEquals(emptyList<String>(), continueWatching())
        assertEquals(0L, repository.position(WatchKind.Movie, "m"))
        assertEquals(emptySet<String>(), repository.favorites(ContentKind.Live).first())
    }

    @Test
    fun dataSurvivesReopeningTheFile() = runBlocking {
        context.deleteDatabase("user.db")
        UserStore(context, PlainCipher).use {
            val user = UserDataRepositoryImpl(it, clock = { now })
            user.saveWatched(movie("m", position = HOUR))
            user.setFavorite(ContentKind.Movie, "m", true)
        }

        UserStore(context, PlainCipher).use {
            val user = UserDataRepositoryImpl(it)
            assertEquals(HOUR, user.position(WatchKind.Movie, "m"))
            assertEquals(setOf("m"), user.favorites(ContentKind.Movie).first())
        }
        assertTrue(context.getDatabasePath("user.db").exists())
    }

    @Test
    fun everyProfileHasItsOwnData() = runBlocking {
        save(movie("m", position = HOUR))
        repository.setFavorite(ContentKind.Movie, "m", true)
        val second = profiles.create("  Kind  ", 3)
        assertEquals(listOf("Profil 1", "Kind"), profiles.profiles.first().map { it.name })
        assertEquals("Profil 1", profiles.active.first().name)

        profiles.select(second.id)
        assertEquals(second, profiles.active.first())
        assertEquals(emptyList<String>(), history())
        assertEquals(0L, repository.position(WatchKind.Movie, "m"))
        assertEquals(emptySet<String>(), repository.favorites(ContentKind.Movie).first())
        save(movie("m", position = 10 * MINUTE))
        save(episode("e", "s", position = 10 * MINUTE))

        profiles.select("default")
        assertEquals(listOf("m"), history())
        assertEquals(HOUR, repository.position(WatchKind.Movie, "m"))
        assertEquals(emptySet<String>(), repository.episodePositions("s").keys)
    }

    @Test
    fun deletingAProfileFallsBackToTheFirstAndKeepsTheLast() = runBlocking {
        val second = profiles.create("Zwei", 1)
        profiles.select(second.id)
        save(movie("m", position = HOUR))
        profiles.update(second.copy(name = "", color = 2))
        assertEquals("Profil", profiles.active.first().name)

        profiles.delete(second.id)
        profiles.delete("default")

        assertEquals(listOf("default"), profiles.profiles.first().map { it.id })
        assertEquals("default", profiles.active.first().id)
        assertEquals(emptyList<String>(), history())
        profiles.update(second.copy(name = "Wieder da"))
        assertEquals(1, profiles.profiles.first().size)
    }

    @Test
    fun dataFromBeforeProfilesMovesToTheDefaultProfile() = runBlocking {
        context.deleteDatabase("user.db")
        val file = context.getDatabasePath("user.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            old.execSQL(
                "CREATE TABLE watch (kind TEXT NOT NULL, id TEXT NOT NULL, title TEXT NOT NULL, subtitle TEXT NOT NULL, imageUrl TEXT, " +
                    "parentId TEXT, positionMs INTEGER NOT NULL, durationMs INTEGER NOT NULL, watchedAtMs INTEGER NOT NULL, PRIMARY KEY(kind, id))",
            )
            old.execSQL("CREATE INDEX index_watch_watchedAtMs ON watch (watchedAtMs)")
            old.execSQL("CREATE INDEX index_watch_parentId_watchedAtMs ON watch (parentId, watchedAtMs)")
            old.execSQL("CREATE TABLE favorite (kind TEXT NOT NULL, id TEXT NOT NULL, addedAtMs INTEGER NOT NULL, PRIMARY KEY(kind, id))")
            old.execSQL("INSERT INTO watch VALUES ('Episode', 'e', 'Serie', 'Folge 1', NULL, 's', $HOUR, ${2 * HOUR}, 5)")
            old.execSQL("INSERT INTO watch VALUES ('Channel', 'c', 'Sender', '', 'http://bild', NULL, 0, 0, 5)")
            old.execSQL("INSERT INTO favorite VALUES ('Live', 'c', 5)")
            old.version = 1
        }

        UserStore(context, PlainCipher).use { migrated ->
            val user = UserDataRepositoryImpl(migrated)
            assertEquals(listOf("c", "e"), user.history.first().map { it.id })
            assertEquals(HOUR, user.position(WatchKind.Episode, "e"))
            assertEquals(setOf("c"), user.favorites(ContentKind.Live).first())
            assertEquals("Profil 1", ProfileRepositoryImpl(migrated).active.first().name)
        }
    }
}
