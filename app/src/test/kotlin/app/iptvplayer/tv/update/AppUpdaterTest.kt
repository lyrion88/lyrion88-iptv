package app.iptvplayer.tv.update

import app.iptvplayer.core.AppRelease
import app.iptvplayer.core.AppUpdateException
import app.iptvplayer.core.AppUpdates
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val HOUR = 60 * 60 * 1000L

class AppUpdaterTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val release = AppRelease(70, "0.2.70", 1, "0".repeat(64))
    private var now = 0L

    private inner class Server : AppUpdates {
        var release: AppRelease? = this@AppUpdaterTest.release
        var down = false
        var asked = 0
        var downloads = 0
        var failure: AppUpdateException? = null

        /** Gesetzt, hält das Laden an, bis der Test es freigibt. */
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun latest(): AppRelease? {
            asked++
            if (down) throw AppUpdateException.Unreachable()
            return release
        }

        override suspend fun download(release: AppRelease, target: File, onProgress: (Float) -> Unit) {
            downloads++
            onProgress(0.5f)
            gate?.await()
            failure?.let { throw it }
            target.writeText("apk")
        }
    }

    private class Installer : ApkInstaller {
        var allowed = true
        var hasPage = true
        var accepts = true
        var commits = 0

        override fun allowed() = allowed
        override fun openPermission() = hasPage
        override fun accepts(file: File) = accepts

        override suspend fun commit(file: File, onSession: (Int) -> Unit) {
            commits++
            onSession(commits)
        }
    }

    private val server = Server()
    private val installer = Installer()
    private val file by lazy { File(folder.root, "update.apk") }

    // Ohne Verteilen läuft alles sofort im Aufrufer, bis etwas wirklich wartet.
    private val updater by lazy {
        AppUpdater(server, installer, file, 60, CoroutineScope(Dispatchers.Unconfined)) { now }
    }
    private val state get() = updater.state.value

    private fun connect() {
        updater.serverChanged("https://example.invalid")
        updater.pageShown = true
    }

    @Test
    fun checksAtStartAndThenAtMostEverySixHours() {
        updater.resumed()
        assertEquals(0, server.asked)
        connect()
        assertEquals(release, state.release)
        now += 6 * HOUR - 1
        updater.resumed()
        updater.serverChanged("https://example.invalid")
        assertEquals(1, server.asked)
        now += 1
        updater.resumed()
        assertEquals(2, server.asked)
    }

    @Test
    fun staysSilentWithoutNetworkAndTriesAgain() {
        server.down = true
        connect()
        assertNull(state.notice)
        assertNull(state.release)
        updater.check()
        assertEquals(UpdateNotice.Unreachable, state.notice)
        server.down = false
        updater.resumed()
        assertEquals(release, state.release)
    }

    @Test
    fun offersOnlyNewerReleases() {
        server.release = release.copy(versionCode = 60)
        connect()
        assertNull(state.release)
        updater.check()
        assertEquals(UpdateNotice.Newest, state.notice)
        server.release = null
        updater.check()
        assertEquals(UpdateNotice.NoRelease, state.notice)
    }

    @Test
    fun forgetsTheReleaseWhenDisconnected() {
        connect()
        updater.serverChanged(null)
        assertFalse(state.connected)
        assertNull(state.release)
    }

    @Test
    fun downloadsOnceAndWaitsForTheSystem() {
        server.gate = CompletableDeferred()
        connect()
        updater.install()
        assertEquals(UpdatePhase.Loading, state.phase)
        assertEquals(0.5f, state.progress)
        updater.install()
        updater.check()
        assertEquals(1, server.downloads)
        assertEquals(1, server.asked)
        server.gate!!.complete(Unit)
        assertEquals(UpdatePhase.Installing, state.phase)
        assertFalse(file.exists())
        updater.install()
        assertEquals(1, installer.commits)
        updater.confirming(1)
        assertEquals(UpdatePhase.Confirming, state.phase)
        updater.finished(1, UpdateNotice.Aborted)
        assertEquals(UpdatePhase.Idle, state.phase)
        assertEquals(UpdateNotice.Aborted, state.notice)
    }

    @Test
    fun aQuestionWithoutAnswerCanBeRepeated() {
        connect()
        updater.install()
        updater.confirming(1)
        updater.install()
        assertEquals(2, installer.commits)
        // Die Absage für die alte Sitzung zählt nicht mehr.
        updater.finished(1, UpdateNotice.Aborted)
        assertNull(state.notice)
        assertEquals(UpdatePhase.Installing, state.phase)
    }

    @Test
    fun doesNotAskWhileSomethingElseIsOnScreen() {
        server.gate = CompletableDeferred()
        connect()
        updater.install()
        updater.pageShown = false
        server.gate!!.complete(Unit)
        assertEquals(UpdatePhase.Ready, state.phase)
        assertEquals(0, installer.commits)
        updater.pageShown = true
        updater.check()
        assertEquals(UpdatePhase.Ready, state.phase)
        updater.install()
        assertEquals(1, server.downloads)
        assertEquals(1, installer.commits)
    }

    @Test
    fun asksForThePermissionBeforeDownloading() {
        installer.allowed = false
        connect()
        updater.install()
        assertEquals(UpdateNotice.PermissionOpened, state.notice)
        installer.hasPage = false
        updater.install()
        assertEquals(UpdateNotice.PermissionMissing, state.notice)
        assertEquals(0, server.downloads)
    }

    @Test
    fun reportsFailuresAndAllowsANewAttempt() {
        connect()
        server.failure = AppUpdateException.Damaged()
        updater.install()
        assertEquals(UpdateNotice.Damaged, state.notice)
        assertEquals(UpdatePhase.Idle, state.phase)
        server.failure = null
        installer.accepts = false
        updater.install()
        assertEquals(UpdateNotice.WrongPackage, state.notice)
        assertEquals(0, installer.commits)
        assertFalse(file.exists())
        installer.accepts = true
        updater.install()
        assertTrue(installer.commits == 1)
    }
}
