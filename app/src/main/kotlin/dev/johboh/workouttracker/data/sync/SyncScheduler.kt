package dev.johboh.workouttracker.data.sync

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * When syncs run. Runs the user can see (foreground, Sync now) go straight to the engine, so they
 * start at once; the rest go through WorkManager, which retries them and survives the process.
 */
class SyncScheduler(
    private val workManager: () -> WorkManager,
    private val engine: SyncEngine,
    private val scope: CoroutineScope,
) {
    /** The app came to the foreground. */
    fun onForeground() {
        if (engine.running.value) return
        scope.launch { engine.run() }
    }

    /** The "Sync now" button: everything, including the history. */
    fun syncNow() {
        scope.launch { engine.run(forceHistory = true) }
    }

    /** After a local change that must reach the server: retried until it does. */
    fun request() {
        val work = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(connected)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        workManager().enqueueUniqueWork(UNIQUE, ExistingWorkPolicy.APPEND_OR_REPLACE, work)
    }

    /** The 6-hourly background sync. Safe to call on every start. */
    fun schedulePeriodic() {
        val work = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(connected)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setInputData(workDataOf(SyncWorker.KEY_FORCE_HISTORY to false))
            .build()
        workManager().enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, work)
    }

    private val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    companion object {
        const val UNIQUE = "sync"
        const val PERIODIC = "sync-periodic"
    }
}
