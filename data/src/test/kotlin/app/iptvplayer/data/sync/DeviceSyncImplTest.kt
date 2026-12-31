package app.iptvplayer.data.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.iptvplayer.core.ContentKind
import app.iptvplayer.core.DeviceSyncException
import app.iptvplayer.core.DeviceSyncState
import app.iptvplayer.core.JoinStep
import app.iptvplayer.core.SharedKind
import app.iptvplayer.core.WatchItem
import app.iptvplayer.core.WatchKind
import app.iptvplayer.core.sync.HouseholdKey
import app.iptvplayer.data.user.DeviceRow
import app.iptvplayer.data.user.PlainCipher
import app.iptvplayer.data.user.ProfileRepositoryImpl
import app.iptvplayer.data.user.SharedValuesImpl
import app.iptvplayer.data.user.UserDataRepositoryImpl
import app.iptvplayer.data.user.UserStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val MINUTE = 60_000L

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class DeviceSyncImplTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var now = 1_000_000L
    private val service = FakeSyncServer({ now })
    private val web = MockWebServer()
    private val devices = mutableListOf<Device>()
    private var connected: Device? = null

    /** [skewMs]: so viel geht die Uhr des Geraets falsch. */
    private inner class Device(skewMs: Long = 0) {
        val store = UserStore(context, PlainCipher, inMemory = true)
        val user = UserDataRepositoryImpl(store) { now + skewMs }
        val profiles = ProfileRepositoryImpl(store) { now + skewMs }
        val sync = DeviceSyncImpl(store, OkHttpClient()) { now }
        val shared = SharedValuesImpl(store) { now + skewMs }

        init {
            devices += this
        }

        /** Das erste mit dem Code vom Server, jedes weitere mit dem Code des ersten. */
        suspend fun connect() {
            val code = connected?.sync?.pairCode()?.code ?: "1234 5678"
            sync.connect(web.url("/").toString(), code, "Test")
            if (connected == null) connected = this
        }

        suspend fun watch(id: String, minutes: Long) {
            now += 1_000
            user.saveWatched(WatchItem(WatchKind.Movie, id, "Film $id", positionMs = minutes * MINUTE, durationMs = 120 * MINUTE))
        }

        suspend fun minutes(id: String) = user.position(WatchKind.Movie, id) / MINUTE
        suspend fun problem() = (sync.state.first() as DeviceSyncState.On).problem
    }

    @Before
    fun start() {
        web.dispatcher = service
        web.start()
    }

    @After
    fun close() {
        devices.forEach { it.store.close() }
        web.close()
    }

    private suspend fun failure(block: suspend () -> Unit): Throwable? = runCatching { block() }.exceptionOrNull()

    @Test
    fun continuesOnAnotherDeviceWhereTheFirstStopped() = runBlocking {
        val living = Device().apply { connect() }
        val bedroom = Device().apply { connect() }
        living.watch("m", 30)
        living.user.setFavorite(ContentKind.Live, "zdf", true)
        assertTrue(living.sync.syncNow())
        assertTrue(bedroom.sync.syncNow())

        assertEquals(30L, bedroom.minutes("m"))
        assertEquals(listOf("m"), bedroom.user.continueWatching.first().map { it.id })
        assertEquals(setOf("zdf"), bedroom.user.favorites(ContentKind.Live).first())

        bedroom.watch("m", 45)
        bedroom.user.setFavorite(ContentKind.Live, "zdf", false)
        bedroom.sync.syncNow()
        living.sync.syncNow()
        assertEquals(45L, living.minutes("m"))
        assertEquals(emptySet<String>(), living.user.favorites(ContentKind.Live).first())
    }

    @Test
    fun whatWasWatchedBeforeConnectingIsMerged() = runBlocking {
        val first = Device()
        val second = Device()
        first.watch("a", 20)
        first.watch("both", 20)
        second.watch("b", 30)
        second.watch("both", 50)
        first.profiles.update(first.profiles.active.first().copy(name = "Familie"))

        second.connect()
        first.connect()
        second.sync.syncNow()

        for (device in devices) {
            assertEquals(listOf(20L, 30L, 50L), listOf("a", "b", "both").map { device.minutes(it) })
            assertEquals(listOf("Familie"), device.profiles.profiles.first().map { it.name })
        }
    }

    @Test
    fun aNewDeviceDoesNotRenameTheDefaultProfile() = runBlocking {
        val first = Device().apply { connect() }
        first.profiles.update(first.profiles.active.first().copy(name = "Familie"))
        first.sync.syncNow()

        assertEquals("Familie", Device().apply { connect() }.profiles.active.first().name)
        first.sync.syncNow()
        assertEquals("Familie", first.profiles.active.first().name)
    }

    @Test
    fun profilesTravelWithTheirData() = runBlocking {
        val first = Device().apply { connect() }
        val kid = first.profiles.create("Kind", 4, "orc")
        first.profiles.select(kid.id)
        first.watch("k", 12)
        first.sync.syncNow()

        val second = Device().apply { connect() }
        assertEquals(listOf("Profil 1", "Kind"), second.profiles.profiles.first().map { it.name })
        // Welches Profil laeuft, entscheidet jedes Geraet selbst.
        assertEquals("Profil 1", second.profiles.active.first().name)
        assertEquals(0L, second.minutes("k"))
        second.profiles.select(kid.id)
        assertEquals(kid, second.profiles.active.first())
        assertEquals(12L, second.minutes("k"))

        now += 1_000
        first.profiles.delete(kid.id)
        first.sync.syncNow()
        second.watch("k", 15)
        second.sync.syncNow()
        assertEquals(listOf("Profil 1"), second.profiles.profiles.first().map { it.name })
        assertEquals("Profil 1", second.profiles.active.first().name)
        second.profiles.select(kid.id)
        assertEquals(0L, second.minutes("k"))
        assertEquals(0L, Device().apply { connect() }.minutes("k"))
    }

    @Test
    fun changesMadeOfflineGoOutLater() = runBlocking {
        val first = Device().apply { connect() }
        val second = Device().apply { connect() }
        service.fail = 502
        first.watch("m", 40)
        assertFalse(first.sync.syncNow())
        assertTrue(first.problem() is DeviceSyncException.Unreachable)
        assertEquals(40L, first.minutes("m"))

        service.fail = null
        first.sync.syncNow()
        second.sync.syncNow()
        assertEquals(null, first.problem())
        assertEquals(40L, second.minutes("m"))
    }

    @Test
    fun wrongClocksDoNotLoseTheLastChange() = runBlocking {
        val fast = Device(skewMs = 3_600_000).apply { connect() }
        val slow = Device(skewMs = -3_600_000).apply { connect() }
        fast.watch("m", 10)
        fast.sync.syncNow()
        slow.sync.syncNow()
        slow.watch("m", 25)
        slow.sync.syncNow()
        fast.sync.syncNow()
        assertEquals(25L, fast.minutes("m"))
        fast.watch("m", 60)
        fast.sync.syncNow()
        slow.sync.syncNow()
        assertEquals(60L, slow.minutes("m"))
    }

    @Test
    fun manyEntriesTravelInSeveralSteps() = runBlocking {
        val first = Device()
        repeat(450) { first.watch("m$it", 20) }
        first.connect()
        assertTrue(service.bodies.size >= 3)
        val second = Device().apply { connect() }
        assertEquals(20L, second.minutes("m0"))
        assertEquals(20L, second.minutes("m449"))
        service.bodies.clear()
        assertTrue(first.sync.syncNow())
        assertEquals(1, service.bodies.size)
        assertTrue("\"entries\":[]" in service.bodies.single())
    }

    @Test
    fun theServerSeesNothingReadable() = runBlocking {
        val first = Device()
        first.watch("matrix", 20)
        first.user.setFavorite(ContentKind.Live, "zdf-hd", true)
        first.shared.put(SharedKind.Account, "main", "passwort1")
        first.connect()
        first.sync.pairCode()
        assertEquals(4, service.size)
        for (word in listOf("matrix", "Film", "zdf", "Account", "passwort1", "default", "Profil", "watch")) {
            assertTrue(word, service.bodies.none { word in it })
        }
    }

    @Test
    fun sharedValuesReachANewDevice() = runBlocking {
        val first = Device()
        first.shared.put(SharedKind.Setting, "audio", "de")
        first.shared.put(SharedKind.Account, "main", "zugang")
        first.connect()
        val second = Device()
        now += 1_000
        // Was das neue Geraet nur von frueher mitbringt, ueberschreibt nichts.
        second.shared.putMissing(SharedKind.Account, "main", "alt")
        second.shared.putMissing(SharedKind.EpgChoice, "main/1", "ard.de")
        second.connect()
        first.sync.syncNow()

        for (device in devices) {
            assertEquals(mapOf("main" to "zugang"), device.shared.all(SharedKind.Account).first())
            assertEquals(mapOf("audio" to "de"), device.shared.all(SharedKind.Setting).first())
            assertEquals(mapOf("main/1" to "ard.de"), device.shared.all(SharedKind.EpgChoice).first())
        }
        now += 1_000
        first.shared.put(SharedKind.EpgChoice, "main/1", null)
        first.sync.syncNow()
        second.sync.syncNow()
        assertEquals(mapOf("main/1" to null), second.shared.all(SharedKind.EpgChoice).first())
    }

    @Test
    fun connectingExplainsWhatIsWrong() = runBlocking {
        val device = Device()
        val address = web.url("/").toString()
        assertTrue(failure { device.sync.connect("http://example.org", "12345678", "x") } is DeviceSyncException.BadAddress)
        assertTrue(failure { device.sync.connect(address, "00000000", "x") } is DeviceSyncException.WrongCode)
        service.fail = 429
        assertTrue(failure { device.connect() } is DeviceSyncException.TooManyAttempts)
        service.fail = 404
        assertTrue(failure { device.connect() } is DeviceSyncException.NotASyncServer)
        assertTrue(failure { device.sync.connect(address, "1234", "x") } is DeviceSyncException.WrongCode)
        assertEquals(DeviceSyncState.Off, device.sync.state.first())
        assertFalse(device.sync.syncNow())

        service.fail = null
        device.connect()
        service.pairingLocked = true
        assertTrue(failure { device.sync.pairCode() } is DeviceSyncException.PairingLocked)
        assertTrue("der Abgleich selbst geht weiter", device.sync.syncNow())
        service.pairingLocked = false
        val code = device.sync.pairCode().code
        assertEquals(24, code.length)
        val other = Device()
        assertTrue(failure { other.sync.connect(address, "12345678", "x") } is DeviceSyncException.NeedsDeviceCode)
        val wrong = code.dropLast(1) + if (code.last() == '0') '1' else '0'
        assertTrue(failure { other.sync.connect(address, wrong, "x") } is DeviceSyncException.WrongCode)
        assertEquals(DeviceSyncState.Off, other.sync.state.first())
        service.fail = 401
        device.sync.syncNow()
        assertTrue(device.problem() is DeviceSyncException.Revoked)
        device.sync.disconnect()
        assertEquals(DeviceSyncState.Off, device.sync.state.first())
    }

    @Test
    fun aHostileServerGetsNowhere() = runBlocking {
        val device = Device().apply { connect() }
        service.bodies.clear()
        service.answer = """{"cursor":0,"more":true,"entries":[]}"""
        assertFalse(device.sync.syncNow())
        assertEquals("fragt nicht endlos weiter", 1, service.bodies.size)
        assertTrue(device.problem() is DeviceSyncException.NotASyncServer)
        service.answer = """{"cursor":9,"entries":[],"x":"${"a".repeat(5 * 1024 * 1024)}"}"""
        assertFalse(device.sync.syncNow())
        assertTrue(device.problem() is DeviceSyncException.NotASyncServer)
        service.answer = null
        assertTrue(device.sync.syncNow())

        val code = device.sync.pairCode().code
        service.withholdKey = true
        val other = Device()
        assertTrue(failure { other.sync.connect(web.url("/").toString(), code, "x") } is DeviceSyncException.NotASyncServer)
        assertEquals(DeviceSyncState.Off, other.sync.state.first())
    }

    /** Etwa nach einem neuen Haushaltsschluessel: Der Server ist leer, die Geraete fuellen ihn wieder. */
    @Test
    fun reconnectingBringsEverythingBack() = runBlocking {
        val device = Device().apply { connect() }
        device.watch("m", 30)
        device.sync.syncNow()
        val before = service.size
        service.reset()
        device.sync.connect(web.url("/").toString(), "12345678", "Test")
        assertEquals(before, service.size)
        assertEquals(30L, device.minutes("m"))
        connected = device
        assertEquals(30L, Device().apply { connect() }.minutes("m"))
    }

    @Test
    fun keepSyncedSendsSoonAfterAChange() = runBlocking {
        val device = Device().apply { connect() }
        val job = launch { device.sync.keepSynced() }
        device.watch("m", 33)
        withTimeout(10_000) { while (service.size < 2) delay(50) }
        job.cancel()
    }

    @Test
    fun joinsWithFourDigits() = runBlocking {
        val first = Device().apply { connect() }
        first.watch("m", 30)
        first.sync.syncNow()
        val computer = FakeComputer(HouseholdKey.decode(first.store.cipher.decrypt(first.store.dao.device(DeviceRow.SYNC_KEY)!!)!!)!!)
        val second = Device()
        val steps = mutableListOf<JoinStep>()
        val joining = launch {
            second.sync.join(web.url("/").toString(), "Schlafzimmer", { true }) { step ->
                if (steps.lastOrNull() != step) steps += step
                if (step is JoinStep.NotOpen) service.computer = computer
                if (step is JoinStep.ShowNumber) computer.type(step.number)
            }
        }
        withTimeout(20_000) { joining.join() }
        val number = steps.last() as JoinStep.ShowNumber
        assertEquals(listOf(JoinStep.NotOpen(false), JoinStep.Waiting, number), steps)
        assertEquals(computer.number, number.number)
        assertEquals("Schlafzimmer", computer.deviceName)
        assertEquals(30L, second.minutes("m"))
    }

    @Test
    fun aRefusedOrForeignJoinLeavesTheDeviceUnconnected() = runBlocking {
        val url = web.url("/").toString()
        suspend fun attempt(computer: FakeComputer, confirm: Boolean = true): Throwable? {
            service.computer = computer
            val device = Device()
            val error = failure {
                device.sync.join(url, "Test", { confirm }) { if (it is JoinStep.ShowNumber) computer.type(it.number) }
            }
            assertEquals(DeviceSyncState.Off, device.sync.state.first())
            return error
        }
        assertTrue(attempt(FakeComputer(HouseholdKey.create()).apply { refuse = true }) is DeviceSyncException.JoinClosed)
        assertTrue(attempt(FakeComputer(HouseholdKey.create()), confirm = false) is DeviceSyncException.JoinClosed)
        // Der Server schiebt seinen eigenen Schluessel unter, ohne ihn ausgehandelt zu haben.
        assertTrue(attempt(FakeComputer(HouseholdKey.create()).apply { box = "AAAA" }) is DeviceSyncException.NotASyncServer)
        assertTrue(attempt(FakeComputer(HouseholdKey.create()).apply { skipNumber = true }) is DeviceSyncException.NotASyncServer)
    }
}
