package app.iptvplayer.data.user

import app.iptvplayer.core.SharedKind
import app.iptvplayer.core.SharedValues
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class SharedValuesImpl(
    private val store: UserStore,
    private val clock: () -> Long = System::currentTimeMillis,
) : SharedValues {
    private val dao = store.dao

    override fun all(kind: SharedKind): Flow<Map<String, String?>> = dao.shared(kind)
        .map { rows -> buildMap { rows.forEach { row -> store.reveal(row) { put(row.id, it) } } } }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    override suspend fun put(kind: SharedKind, id: String, value: String?) = withContext(Dispatchers.IO) {
        dao.saveShared(kind, id, store.protect(kind, value), clock())
    }

    override suspend fun putMissing(kind: SharedKind, id: String, value: String) = withContext(Dispatchers.IO) {
        dao.insertMissing(SharedRow(kind, id, store.protect(kind, value), 0, dirty = true))
    }
}
