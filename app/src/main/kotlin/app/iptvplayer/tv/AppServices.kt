package app.iptvplayer.tv

import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.iptvplayer.core.AccountRepository
import app.iptvplayer.core.CatalogRepository
import app.iptvplayer.core.DeviceSync
import app.iptvplayer.core.EpgAssignmentRepository
import app.iptvplayer.core.EpgRepository
import app.iptvplayer.core.Profile
import app.iptvplayer.core.ProfileRepository
import app.iptvplayer.core.ProgrammeSource
import app.iptvplayer.core.JoinStep
import app.iptvplayer.core.SharedKind
import app.iptvplayer.core.SharedValues
import app.iptvplayer.core.UserDataRepository
import app.iptvplayer.data.sync.Household
import app.iptvplayer.tv.ui.player.PlayerDefaults
import app.iptvplayer.tv.ui.photo.decodeProfilePhoto
import app.iptvplayer.tv.ui.profiles.ProfileDraft
import app.iptvplayer.tv.update.AppUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Weit mehr, als es Profile gibt. */
private const val MAX_IMAGES = 32

/** Alles, was laenger lebt als ein Bildschirm. */
class AppServices(
    val accounts: AccountRepository,
    val catalog: CatalogRepository,
    val epg: EpgRepository,
    val assignments: EpgAssignmentRepository,
    /** Wie [epg], aber ohne je beim Server nachzufragen. */
    val storedProgrammes: ProgrammeSource,
    val userData: UserDataRepository,
    val profiles: ProfileRepository,
    val shared: SharedValues,
    val devices: DeviceSync,
    val updates: AppUpdater,
    private val household: Household,
    val playerDefaults: PlayerDefaults,
    private val deviceName: String,
    val scope: CoroutineScope,
    remapEpg: suspend () -> Unit,
) {
    val sync = ContentSync(
        catalog, epg, scope,
        checkAccount = {
            accounts.account.first()?.let { accounts.login(it.serverUrl, it.username, it.password) }
        },
        remapEpg = remapEpg,
    )

    init {
        scope.launch { household.follow() }
        scope.launch { shared.all(SharedKind.Setting).collect(playerDefaults::adopt) }
    }

    /** Eigene Bilder nach Profil-ID. */
    val profileImages: Flow<Map<String, ImageBitmap>> = shared.all(SharedKind.Avatar).map { images ->
        buildMap {
            images.forEach { (id, text) ->
                if (size >= MAX_IMAGES) return@buildMap
                val bytes = text?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() } ?: return@forEach
                decodeProfilePhoto(bytes)?.let { put(id, it.asImageBitmap()) }
            }
        }
    }.flowOn(Dispatchers.Default)

    /** [id] null: neues Profil. */
    suspend fun saveProfile(id: String?, draft: ProfileDraft) {
        val profileId = id ?: profiles.create(draft.name, draft.color, draft.avatar).id
        draft.ownImage?.let { shared.put(SharedKind.Avatar, profileId, Base64.encodeToString(it, Base64.NO_WRAP)) }
        if (id != null) profiles.update(Profile(id, draft.name, draft.color, draft.avatar))
    }

    /** Wirft DeviceSyncException. Danach liegt alles vom Server schon auf dem Geraet. */
    suspend fun connect(server: String, code: String) {
        offerDefaults()
        household.connect(server, code, deviceName)
    }

    /** Wie [connect], aber die Ziffern stehen hier und werden am Rechner eingetippt. */
    suspend fun join(server: String, confirm: suspend () -> Boolean, onStep: (JoinStep) -> Unit) {
        offerDefaults()
        household.join(server, deviceName, confirm, onStep)
    }

    private suspend fun offerDefaults() =
        playerDefaults.chosen().forEach { (key, value) -> shared.putMissing(SharedKind.Setting, key, value) }
}
