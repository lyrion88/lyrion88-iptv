package app.iptvplayer.data.epg

import android.content.Context
import android.os.Looper
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import app.iptvplayer.core.EpgRepository
import app.iptvplayer.core.Programme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.hours

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class EpgRefreshTest {
    private class Fake : EpgRepository {
        val refreshed = CountDownLatch(1)
        override val refreshedAtMs = MutableStateFlow<Long?>(null)
        override val version = MutableStateFlow(0)
        override suspend fun refresh() {
            refreshedAtMs.value = System.currentTimeMillis()
            refreshed.countDown()
        }

        override suspend fun load(channelId: String, fromMs: Long, toMs: Long) = emptyList<Programme>()
    }

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val fake = Fake()

    @After
    fun tearDown() {
        EpgRefresh.repository = null
    }

    @Test
    fun schedulesOnceAndRunsTheWorker() = runBlocking {
        WorkManager.initialize(context, Configuration.Builder().setMinimumLoggingLevel(Log.ASSERT).build())
        val work = WorkManager.getInstance(context)
        EpgRefresh.repository = { fake }

        EpgRefresh.schedule(context)
        val first = work.getWorkInfosForUniqueWork("epg-refresh").get().single()
        EpgRefresh.schedule(context)
        assertEquals(first.id, work.getWorkInfosForUniqueWork("epg-refresh").get().single().id)

        assertTrue(EpgRefresh.refreshIfStale(context, 6.hours))

        // Ohne Netzbedingung, damit WorkManager den Worker hier wirklich baut und ausführt.
        work.enqueue(OneTimeWorkRequestBuilder<EpgRefreshWorker>().build()).result.get()
        // WorkManager startet Worker über den Haupt-Thread, auf dem hier der Test läuft.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (fake.refreshed.count > 0 && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertEquals("Worker lief nicht", 0L, fake.refreshed.count)
        assertTrue(!EpgRefresh.refreshIfStale(context, 6.hours))

        EpgRefresh.cancel(context)
        assertTrue(work.getWorkInfosForUniqueWork("epg-refresh").get().all { it.state == WorkInfo.State.CANCELLED })
    }
}
