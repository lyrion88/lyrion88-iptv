package app.iptvplayer.data.user

import app.iptvplayer.core.Profile
import app.iptvplayer.core.ProfileRepository
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map

class ProfileRepositoryImpl(
    store: UserStore,
    private val clock: () -> Long = System::currentTimeMillis,
) : ProfileRepository {
    private val dao = store.dao

    override val profiles: Flow<List<Profile>> =
        dao.profiles().map { rows -> rows.map { it.toProfile() } }.distinctUntilChanged()

    override val active: Flow<Profile> = dao.active().filterNotNull().map { it.toProfile() }.distinctUntilChanged()

    override suspend fun select(id: String) = dao.insert(DeviceRow(DeviceRow.ACTIVE_PROFILE, id))

    override suspend fun create(name: String, color: Int, avatar: String?): Profile {
        val now = clock()
        val row = ProfileRow(UUID.randomUUID().toString(), clean(name), color, avatar, now, now, deleted = false, dirty = true)
        dao.insert(row)
        return row.toProfile()
    }

    override suspend fun update(profile: Profile) = dao.updateProfile(profile.copy(name = clean(profile.name)), clock())

    override suspend fun delete(id: String) = dao.deleteProfile(id, clock())

    private fun clean(name: String) = name.trim().take(Profile.MAX_NAME).trim().ifEmpty { "Profil" }
}
