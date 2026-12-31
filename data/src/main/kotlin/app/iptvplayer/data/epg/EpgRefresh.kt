package app.iptvplayer.data.epg

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.iptvplayer.core.EpgRepository
import app.iptvplayer.core.ProviderException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

/**
 * Aktualisierung im Hintergrund.
 *
 * Verdrahtung in der Application-Klasse, denn WorkManager kann den Prozess ohne Oberfläche starten:
 * ```
 * override fun onCreate() {
 *     super.onCreate()
 *     EpgRefresh.repository = { epgRepository }  // dieselbe Instanz wie in der Oberfläche
 *     EpgRefresh.schedule(this)
 * }
 * ```
 */
object EpgRefresh {
    @Volatile
    var repository: ((Context) -> EpgRepository)? = null

    private const val PERIODIC = "epg-refresh"
    private const val ONCE = "epg-refresh-now"
    internal const val MAX_AGE = "maxAgeMs"

    /** Etwa alle 12 Stunden bei bestehendem Netz. Mehrfacher Aufruf ändert nichts. */
    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<EpgRefreshWorker>(12, TimeUnit.HOURS)
            .setConstraints(constraints())
            // Kurz nach einer anderen Aktualisierung nicht noch einmal laden.
            .setInputData(workDataOf(MAX_AGE to 6.hours.inWholeMilliseconds))
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /**
     * Stößt eine Aktualisierung an, wenn die letzte länger als [maxAge] zurückliegt oder es noch keine gibt.
     * Kehrt sofort zurück, geladen wird im Hintergrund. true, wenn angestoßen.
     */
    suspend fun refreshIfStale(context: Context, maxAge: Duration): Boolean {
        val epg = repository?.invoke(context.applicationContext) ?: return false
        if (!isStale(epg.refreshedAtMs.first(), System.currentTimeMillis(), maxAge)) return false
        val request = OneTimeWorkRequestBuilder<EpgRefreshWorker>()
            .setConstraints(constraints())
            .setInputData(workDataOf(MAX_AGE to maxAge.inWholeMilliseconds))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(ONCE, ExistingWorkPolicy.KEEP, request)
        return true
    }

    /** Beim Abmelden. */
    fun cancel(context: Context) {
        val work = WorkManager.getInstance(context)
        work.cancelUniqueWork(PERIODIC)
        work.cancelUniqueWork(ONCE)
    }

    internal fun isStale(refreshedAtMs: Long?, nowMs: Long, maxAge: Duration): Boolean {
        if (refreshedAtMs == null) return true
        val age = (nowMs - refreshedAtMs).milliseconds
        // Ein Zeitpunkt in der Zukunft heißt, dass die Uhr verstellt wurde.
        return age >= maxAge || age.isNegative()
    }

    private fun constraints() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
}

private const val MAX_ATTEMPTS = 4

internal enum class Outcome { Success, Retry, Failure }

internal suspend fun refreshOutcome(repository: EpgRepository, maxAge: Duration, attempt: Int, nowMs: Long): Outcome {
    if (!EpgRefresh.isStale(repository.refreshedAtMs.first(), nowMs, maxAge)) return Outcome.Success
    return try {
        repository.refresh()
        Outcome.Success
    } catch (e: CancellationException) {
        throw e
    } catch (_: ProviderException.WrongCredentials) {
        Outcome.Failure
    } catch (_: ProviderException.AccountInactive) {
        Outcome.Failure
    } catch (_: Exception) {
        // Nichts protokollieren, Meldungen könnten Adressen enthalten.
        if (attempt < MAX_ATTEMPTS - 1) Outcome.Retry else Outcome.Failure
    }
}

internal class EpgRefreshWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val repository = EpgRefresh.repository?.invoke(applicationContext) ?: return Result.failure()
        val maxAge = inputData.getLong(EpgRefresh.MAX_AGE, 0).milliseconds
        return when (refreshOutcome(repository, maxAge, runAttemptCount, System.currentTimeMillis())) {
            Outcome.Success -> Result.success()
            Outcome.Retry -> Result.retry()
            Outcome.Failure -> Result.failure()
        }
    }
}
