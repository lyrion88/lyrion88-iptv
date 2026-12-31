package app.iptvplayer.tv

import android.app.Application
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import app.iptvplayer.core.SharedKind
import app.iptvplayer.core.XtreamUrls
import app.iptvplayer.core.sync.SyncWire
import app.iptvplayer.data.account.AccountRepositoryImpl
import app.iptvplayer.data.account.AccountStore
import app.iptvplayer.data.account.HttpClients
import app.iptvplayer.data.catalog.CatalogRepositoryImpl
import app.iptvplayer.data.epg.EpgRefresh
import app.iptvplayer.data.epg.EpgRepositoryImpl
import app.iptvplayer.data.sync.AppUpdatesImpl
import app.iptvplayer.data.sync.DeviceSyncImpl
import app.iptvplayer.data.sync.Household
import app.iptvplayer.data.user.MAIN_SOURCE
import app.iptvplayer.data.user.ProfileRepositoryImpl
import app.iptvplayer.data.user.SharedValuesImpl
import app.iptvplayer.data.user.UserDataRepositoryImpl
import app.iptvplayer.data.user.UserStore
import app.iptvplayer.tv.ui.player.PlayerDefaults
import app.iptvplayer.tv.update.AppUpdater
import app.iptvplayer.tv.update.SystemInstaller
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class IptvApplication : Application() {
    val services: AppServices by lazy {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val http = HttpClients.create()
        val store = AccountStore(this)
        val catalog = CatalogRepositoryImpl(this, store.account, http)
        val epg = EpgRepositoryImpl(
            this, http,
            xmltvUrl = { store.account.first()?.let { XtreamUrls(it).xmltv() } },
            channels = { catalog.channels().first() },
            shortEpgUrl = { channelId ->
                store.account.first()?.let {
                    XtreamUrls(it).api("get_short_epg", "stream_id" to channelId, "limit" to "6")
                }
            },
        )
        val users = UserStore(this)
        val userData = UserDataRepositoryImpl(users)
        val shared = SharedValuesImpl(users)
        val devices = DeviceSyncImpl(users, http)
        val accounts = AccountRepositoryImpl(
            store, http,
            clearCatalog = catalog::clear,
            logoutHooks = listOf(devices::disconnect, userData::clear, epg::clear),
            onChange = { shared.put(SharedKind.Account, MAIN_SOURCE, SyncWire.accountText(it)) },
        )
        val household = Household(shared, accounts, epg, devices)
        val defaults = PlayerDefaults(getSharedPreferences("player", MODE_PRIVATE)) { key, value ->
            scope.launch { shared.put(SharedKind.Setting, key, value) }
        }
        // Der Name aus den Einstellungen des Fernsehers, etwa "Wohnzimmer".
        val deviceName = Settings.Global.getString(contentResolver, "device_name") ?: Build.MODEL
        val updates = AppUpdater(
            AppUpdatesImpl(devices, http), SystemInstaller(this), File(cacheDir, "update.apk"), BuildConfig.VERSION_CODE,
            scope, SystemClock::elapsedRealtime,
        )
        AppServices(
            accounts, catalog, epg, household.sharing(), epg.stored, userData, ProfileRepositoryImpl(users), shared,
            devices, updates, household, defaults, deviceName, scope,
            remapEpg = epg::remap,
        )
    }

    override fun onCreate() {
        super.onCreate()
        // WorkManager startet den Prozess auch ohne Oberflaeche.
        EpgRefresh.repository = { services.epg }
        EpgRefresh.schedule(this)
    }
}
