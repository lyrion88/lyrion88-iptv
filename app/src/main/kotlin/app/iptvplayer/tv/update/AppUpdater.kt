package app.iptvplayer.tv.update

import app.iptvplayer.core.AppRelease
import app.iptvplayer.core.AppUpdateException
import app.iptvplayer.core.AppUpdates
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val CHECK_AGAIN_MS = 6 * 60 * 60 * 1000L

enum class UpdatePhase {
    Idle,
    Checking,
    Loading,

    /** Heruntergeladen, aber noch nicht installiert. */
    Ready,
    Installing,

    /** Das System fragt nach. Bricht man dort ohne Antwort ab, muss ein neuer Versuch gehen. */
    Confirming;

    val busy get() = this == Checking || this == Loading || this == Installing
}

enum class UpdateNotice {
    Newest,
    NoRelease,
    Unreachable,
    NotAvailable,
    Damaged,
    NoSpace,
    WrongPackage,

    /** Die Seite zum Erlauben ist offen. */
    PermissionOpened,

    /** Das Gerät hat keine solche Seite, der Weg muss dastehen. */
    PermissionMissing,
    Aborted,
    Signature,
    Blocked,
    Failed,
}

data class UpdateState(
    val connected: Boolean = false,
    /** Nur gesetzt, wenn neuer als die installierte App. */
    val release: AppRelease? = null,
    val phase: UpdatePhase = UpdatePhase.Idle,
    /** Von 0 bis 1, solange geladen wird. */
    val progress: Float = 0f,
    val notice: UpdateNotice? = null,
)

/** Was nur Android kann. */
interface ApkInstaller {
    fun allowed(): Boolean

    /** false, wenn das Gerät keine Seite zum Erlauben hat. */
    fun openPermission(): Boolean

    /** Dieselbe App in einer höheren Version. */
    fun accepts(file: File): Boolean

    /**
     * Reicht [file] beim System ein. [onSession] kommt, bevor das System antworten kann, das Ergebnis selbst geht an
     * [AppUpdater.confirming] und [AppUpdater.finished].
     */
    suspend fun commit(file: File, onSession: (Int) -> Unit)
}

/** Sucht, lädt und installiert die App. Alle Aufrufe auf dem Haupt-Thread. */
class AppUpdater(
    private val updates: AppUpdates,
    private val installer: ApkInstaller,
    private val file: File,
    private val installedCode: Int,
    private val scope: CoroutineScope,
    /** Läuft auch im Standby weiter. */
    private val clock: () -> Long,
) {
    private val mutable = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = mutable.asStateFlow()

    /** Nur dann darf nach dem Laden gleich die Frage des Systems erscheinen, nie über einer Wiedergabe. */
    var pageShown = false

    private var server: String? = null
    private var job: Job? = null
    private var checkedAtMs: Long? = null
    private var session: Int? = null

    init {
        // Rest eines Ladens, das der Prozess nicht überlebt hat.
        file.delete()
    }

    /** [address] null: nicht verbunden. Gilt auch für den ersten Stand beim Start. */
    fun serverChanged(address: String?) {
        if (address == server) return
        server = address
        job?.cancel()
        file.delete()
        session = null
        checkedAtMs = null
        mutable.value = UpdateState(connected = address != null)
        if (address != null) check(silent = true)
    }

    /** Bei der Rückkehr in die App. */
    fun resumed() {
        val phase = state.value.phase
        if (phase != UpdatePhase.Idle && phase != UpdatePhase.Confirming) return
        val last = checkedAtMs
        if (last == null || clock() - last >= CHECK_AGAIN_MS) check(silent = true)
    }

    /** [silent]: ohne Meldung, egal wie es ausgeht. */
    fun check(silent: Boolean = false) {
        if (!state.value.connected || state.value.phase.busy) return
        val before = state.value.phase
        mutable.update { it.copy(phase = UpdatePhase.Checking, notice = if (silent) it.notice else null) }
        job = scope.launch {
            val latest = try {
                updates.latest()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // Beim nächsten Mal gleich wieder, nach dem Standby fehlt oft noch das Netz.
                checkedAtMs = null
                settle(before, if (silent) null else UpdateNotice.Unreachable)
                return@launch
            }
            checkedAtMs = clock()
            val newer = latest?.takeIf { it.versionCode > installedCode }
            val same = newer == state.value.release
            if (!same) file.delete()
            mutable.update { it.copy(release = newer) }
            val notice = when {
                silent -> null
                latest == null -> UpdateNotice.NoRelease
                newer == null -> UpdateNotice.Newest
                else -> null
            }
            settle(if (same) before else UpdatePhase.Idle, notice)
        }
    }

    /** Laden, falls nötig, und installieren. */
    fun install() {
        val current = state.value
        val release = current.release ?: return
        if (current.phase.busy) return
        if (!installer.allowed()) {
            val notice = if (installer.openPermission()) UpdateNotice.PermissionOpened else UpdateNotice.PermissionMissing
            mutable.update { it.copy(notice = notice) }
            return
        }
        val loaded = current.phase == UpdatePhase.Ready && file.exists()
        session = null
        mutable.update {
            it.copy(phase = if (loaded) UpdatePhase.Installing else UpdatePhase.Loading, progress = 0f, notice = null)
        }
        job = scope.launch {
            if (!loaded) {
                try {
                    updates.download(release, file) { progress -> mutable.update { it.copy(progress = progress) } }
                } catch (e: AppUpdateException) {
                    settle(UpdatePhase.Idle, e.notice())
                    return@launch
                }
                if (!pageShown) {
                    settle(UpdatePhase.Ready, null)
                    return@launch
                }
                mutable.update { it.copy(phase = UpdatePhase.Installing) }
            }
            submit()
        }
    }

    private suspend fun submit() {
        try {
            if (!installer.accepts(file)) {
                settle(UpdatePhase.Idle, UpdateNotice.WrongPackage)
                return
            }
            installer.commit(file) { session = it }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            session = null
            settle(UpdatePhase.Idle, UpdateNotice.Failed)
        } finally {
            // Die Sitzung hat ihre eigene Kopie.
            file.delete()
        }
    }

    fun confirming(id: Int) {
        if (id != session) return
        settle(UpdatePhase.Confirming, null)
    }

    /** [notice] null: gelungen. */
    fun finished(id: Int, notice: UpdateNotice?) {
        if (id != session) return
        session = null
        settle(UpdatePhase.Idle, notice)
    }

    private fun settle(phase: UpdatePhase, notice: UpdateNotice?) {
        mutable.update { it.copy(phase = phase, notice = notice ?: it.notice) }
    }

    private fun AppUpdateException.notice() = when (this) {
        is AppUpdateException.Unreachable -> UpdateNotice.Unreachable
        is AppUpdateException.NotAvailable -> UpdateNotice.NotAvailable
        is AppUpdateException.Damaged -> UpdateNotice.Damaged
        is AppUpdateException.Storage -> UpdateNotice.NoSpace
    }
}
