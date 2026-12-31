package app.iptvplayer.data.sync

import app.iptvplayer.core.AccountRepository
import app.iptvplayer.core.DeviceSync
import app.iptvplayer.core.EpgAssignment
import app.iptvplayer.core.EpgAssignmentRepository
import app.iptvplayer.core.EpgChoice
import app.iptvplayer.core.JoinStep
import app.iptvplayer.core.SharedKind
import app.iptvplayer.core.SharedValues
import app.iptvplayer.core.sync.SyncWire
import app.iptvplayer.data.user.MAIN_SOURCE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Haelt Zugang und EPG-Zuordnung dieses Geraets auf dem Stand des Haushalts. */
class Household(
    private val shared: SharedValues,
    private val accounts: AccountRepository,
    private val assignments: EpgAssignmentRepository,
    private val devices: DeviceSync,
) {
    /** Laeuft, bis der Aufrufer abbricht. */
    suspend fun follow() = coroutineScope {
        launch {
            shared.all(SharedKind.Account).collect {
                // Innen noch einmal lesen: Waehrend des Wartens kann sich jemand abgemeldet haben.
                attempt { accounts.adopt { shared.all(SharedKind.Account).first()[MAIN_SOURCE]?.let(SyncWire::account) } }
            }
        }
        launch {
            shared.all(SharedKind.EpgChoice).collect { wanted ->
                attempt {
                    val current = assignments.choices()
                    for ((id, value) in wanted) {
                        val channelId = id.removePrefix(EPG_PREFIX).takeIf { it != id } ?: continue
                        val choice = choice(value)
                        if ((current[channelId] ?: EpgChoice.Automatic) != choice) assignments.assign(channelId, choice)
                    }
                }
            }
        }
    }

    /** Wirft DeviceSyncException. Was dieses Geraet schon hat, geht mit, ohne Vorhandenes zu ueberschreiben. */
    suspend fun connect(server: String, code: String, deviceName: String) {
        offerOwn()
        devices.connect(server, code, deviceName)
    }

    /** Wie [connect], siehe [DeviceSync.join]. */
    suspend fun join(server: String, deviceName: String, confirm: suspend () -> Boolean, onStep: (JoinStep) -> Unit) {
        offerOwn()
        devices.join(server, deviceName, confirm, onStep)
    }

    private suspend fun offerOwn() {
        accounts.account.first()?.let { shared.putMissing(SharedKind.Account, MAIN_SOURCE, SyncWire.accountText(it)) }
        assignments.choices().forEach { (channelId, choice) ->
            shared.putMissing(SharedKind.EpgChoice, EPG_PREFIX + channelId, text(choice).orEmpty())
        }
    }

    /** Eine Zuordnung von Hand gilt fuer alle Geraete. */
    fun sharing(): EpgAssignmentRepository = object : EpgAssignmentRepository by assignments {
        override suspend fun assign(channelId: String, choice: EpgChoice): EpgAssignment {
            shared.put(SharedKind.EpgChoice, EPG_PREFIX + channelId, text(choice))
            return assignments.assign(channelId, choice)
        }
    }

    private fun text(choice: EpgChoice): String? = when (choice) {
        EpgChoice.Automatic -> null
        EpgChoice.Off -> ""
        is EpgChoice.Manual -> choice.epgChannelId
    }

    private fun choice(text: String?): EpgChoice = when {
        text == null -> EpgChoice.Automatic
        text.isEmpty() -> EpgChoice.Off
        else -> EpgChoice.Manual(text)
    }

    /** Etwa bei vollem Speicher. Die naechste Aenderung versucht es wieder. */
    private suspend fun attempt(block: suspend () -> Unit) = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
    }

    private companion object {
        const val EPG_PREFIX = "$MAIN_SOURCE/"
    }
}
