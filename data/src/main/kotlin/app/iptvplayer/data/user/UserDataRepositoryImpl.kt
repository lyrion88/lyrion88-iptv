package app.iptvplayer.data.user

import app.iptvplayer.core.ContentKind
import app.iptvplayer.core.UserDataRepository
import app.iptvplayer.core.WatchItem
import app.iptvplayer.core.WatchKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

private const val HISTORY_SIZE = 10

/**
 * Verlauf, gemerkte Stellen und Favoriten des aktiven Profils.
 *
 * - [saveWatched] stempelt die Zeit selbst, [WatchItem.watchedAtMs] des Arguments wird ignoriert. Eine
 *   Dauer von 0 oder weniger überschreibt keine bekannte Dauer.
 * - [episodePositions] liefert auch zu Ende gesehene Folgen mit ihrer rohen Stelle. Gesehen ist eine Folge,
 *   wenn [WatchProgress.isFinished] für Stelle und Dauer gilt. Am Ende der Wiedergabe speichert der Player
 *   deshalb Stelle = Dauer.
 * - [continueWatching] zeigt je Serie nur die zuletzt gesehene Folge, auch wenn sie zu Ende ist.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UserDataRepositoryImpl(
    store: UserStore,
    private val clock: () -> Long = System::currentTimeMillis,
) : UserDataRepository {
    private val dao = store.dao

    private fun <T> ofProfile(query: (String) -> Flow<T>): Flow<T> =
        dao.active().filterNotNull().map { it.id }.distinctUntilChanged().flatMapLatest(query).distinctUntilChanged()

    override val history: Flow<List<WatchItem>> = ofProfile { profile ->
        dao.history(profile, HISTORY_SIZE).map { rows -> rows.map { it.toItem() } }
    }

    override fun recent(kind: ContentKind): Flow<List<String>> = ofProfile { profile ->
        when (kind) {
            ContentKind.Live -> dao.recent(profile, WatchKind.Channel, HISTORY_SIZE)
            ContentKind.Movie -> dao.recent(profile, WatchKind.Movie, HISTORY_SIZE)
            ContentKind.Series -> dao.recentSeries(profile, HISTORY_SIZE)
        }
    }

    override val continueWatching: Flow<List<WatchItem>> = ofProfile { profile ->
        dao.positioned(profile).map { rows ->
            rows.filter { WatchProgress.isStarted(it.positionMs) }
                .distinctBy { row -> row.parentId?.takeIf { row.kind == WatchKind.Episode } ?: (row.kind to row.id) }
                .filter { it.kind == WatchKind.Episode || !WatchProgress.isFinished(it.positionMs, it.durationMs) }
                .map { it.toItem() }
        }
    }.flowOn(Dispatchers.Default)

    override suspend fun saveWatched(item: WatchItem) = dao.save(item, clock())

    override suspend fun position(kind: WatchKind, id: String): Long {
        val row = dao.find(dao.activeProfile(), MAIN_SOURCE, kind, id) ?: return 0
        return WatchProgress.resumePosition(row.positionMs, row.durationMs)
    }

    override suspend fun episodePositions(seriesId: String): Map<String, WatchItem> =
        dao.episodes(dao.activeProfile(), seriesId).associate { it.id to it.toItem() }

    override fun favorites(kind: ContentKind): Flow<Set<String>> =
        ofProfile { profile -> dao.favorites(profile, kind).map { it.toSet() } }

    override suspend fun setFavorite(kind: ContentKind, id: String, favorite: Boolean) =
        dao.saveFavorite(kind, id, favorite, clock())

    override suspend fun clear() = dao.clear()
}
