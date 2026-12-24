package dev.johboh.workouttracker.data.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters

/** Runs the sync in the background. Offline and server trouble are retried with backoff. */
class SyncWorker(
    context: Context,
    params: WorkerParameters,
    private val engine: SyncEngine,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result =
        when (val r = engine.run(forceHistory = inputData.getBoolean(KEY_FORCE_HISTORY, false))) {
            SyncResult.Ok -> Result.success()
            SyncResult.Offline -> Result.retry()
            // A permanent error is recorded for the badge; retrying would not change it.
            is SyncResult.Failed -> if (r.retryable) Result.retry() else Result.success()
        }

    companion object {
        const val KEY_FORCE_HISTORY = "force_history"
    }
}

/** Gives workers the app's dependencies. */
class AppWorkerFactory(private val engine: () -> SyncEngine) : WorkerFactory() {
    override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker? =
        when (workerClassName) {
            SyncWorker::class.java.name -> SyncWorker(appContext, workerParameters, engine())
            else -> null
        }
}
