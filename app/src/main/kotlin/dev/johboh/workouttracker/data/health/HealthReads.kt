package dev.johboh.workouttracker.data.health

import android.util.Log
import dev.johboh.workouttracker.data.diagnostics.DiagnosticsLog
import dev.johboh.workouttracker.data.settings.SettingsStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/**
 * What the app reads from Health Connect, each only with its switch on and its permission: the
 * body weight from a scale, and other apps' activities for the history. Run while the app is in
 * front (no background permission).
 */
class HealthReads(
    private val gateway: HealthConnectGateway,
    private val settings: SettingsStore,
    private val activities: HealthActivities,
    private val now: () -> Long,
) {
    private val mutex = Mutex()

    suspend fun run() = mutex.withLock {
        // Turned off: the activities read before go.
        if (!settings.healthActivities.first()) activities.replace(emptyList())
        runCatching {
            if (gateway.available()) {
                weight()
                readActivities()
            }
        }.onFailure { e ->
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w(TAG, "Reading Health Connect failed", e)
            DiagnosticsLog.log("health") { "Reading Health Connect failed: $e" }
        }
    }

    /**
     * The latest weight of the last [WEIGHT_DAYS] days becomes the body weight, rounded to 0.1 kg,
     * when it is from a later day than the one set here (the same rule as the server's).
     */
    private suspend fun weight() {
        if (!settings.healthWeight.first() || !gateway.allowed(HealthConnectGateway.READ_WEIGHT)) return
        val (kg, at) = gateway.latestWeight(Instant.ofEpochMilli(now()).minus(WEIGHT_DAYS, ChronoUnit.DAYS)) ?: return
        val date = at.atZone(ZoneId.systemDefault()).toLocalDate()
        settings.adoptBodyweight((kg * 10).roundToInt() / 10.0, date.toString())
    }

    /** Other apps' exercise sessions of the last [ACTIVITY_DAYS] days, for the history. */
    private suspend fun readActivities() {
        if (!settings.healthActivities.first() || !gateway.allowed(HealthConnectGateway.READ_EXERCISE)) return
        activities.replace(gateway.otherSessions(Instant.ofEpochMilli(now()).minus(ACTIVITY_DAYS, ChronoUnit.DAYS)))
    }

    private companion object {
        const val TAG = "HealthReads"
        const val WEIGHT_DAYS = 60L
        const val ACTIVITY_DAYS = 365L
    }
}
