package dev.johboh.workouttracker.data.health

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest

/** One workout as Health Connect gets it: an exercise session. */
data class HealthWorkout(
    /** The workout's client_id; the record's clientRecordId is derived from it. */
    val id: String,
    val start: Long,
    val end: Long,
    val title: String,
    val notes: String?,
    /** Health Connect's session type ([HealthTypes.session]). */
    val exerciseType: Int,
    /**
     * Timed live in this app on this phone; false for a copy made with "Save as new workout",
     * or a workout made elsewhere (the chat, the web page), which are written as entered by hand.
     */
    val live: Boolean = true,
    /** One per set ticked live, and the rests between, in order and not overlapping. */
    val segments: List<Segment> = emptyList(),
    /** The cardio distances, as distance records; empty unless that is turned on. */
    val distances: List<Distance> = emptyList(),
    /** Estimated active calories, kcal, as one record over the workout; null unless turned on. */
    val calories: Double? = null,
) {
    /** A part of the session: Health Connect's segment type, and the reps of a set. */
    data class Segment(val start: Long, val end: Long, val type: Int, val reps: Int = 0)

    data class Distance(val start: Long, val end: Long, val meters: Double)

    /** Changes whenever anything Health Connect shows changes; decides what is written again. */
    val fingerprint: String
        get() = MessageDigest.getInstance("SHA-1")
            .digest("$start|$end|$exerciseType|$title|$notes|$live|$segments|$distances|${calories?.let { Math.round(it) }}".toByteArray())
            .joinToString("") { "%02x".format(it) }
}

/** Health Connect itself, behind an interface so the sync can be tested without it. */
interface HealthGateway {
    /** Installed and usable on this phone. */
    suspend fun available(): Boolean

    /** Allowed to write exercise sessions. */
    suspend fun canWrite(): Boolean

    /**
     * Inserts or replaces (same id) these sessions, with their distance and calorie records (and
     * removes ones written before that are gone); [version] must grow from one write to the next.
     */
    suspend fun upsert(workouts: List<HealthWorkout>, version: Long)

    /** Removes the sessions (and their other records) written for these workout ids; unknown ids are ignored. */
    suspend fun delete(ids: List<String>)
}

/** What was last written: workout id to [HealthWorkout.fingerprint]. Kept in the settings. */
interface HealthLedger {
    suspend fun written(): Map<String, String>
    suspend fun setWritten(written: Map<String, String>)
}

/**
 * Keeps Health Connect in step with the workouts logged in this app. It compares the workouts with
 * what was last written: new and changed ones are written (same record id, so a change replaces the
 * session), and ones that are gone (deleted here) are removed. It is safe to run any number of times;
 * a failed run is simply repeated next time. It only writes, never reads, and touches only the
 * sessions it wrote itself.
 */
class HealthSync(
    private val gateway: HealthGateway,
    private val ledger: HealthLedger,
    private val enabled: suspend () -> Boolean,
    private val workouts: suspend () -> List<HealthWorkout>,
    private val now: () -> Long,
) {
    sealed interface Status {
        data object Off : Status
        data object Unavailable : Status
        data object NoPermission : Status
        data class Done(val total: Int, val written: Int, val removed: Int) : Status
        data class Failed(val message: String) : Status
    }

    private val mutex = Mutex()
    private val _status = MutableStateFlow<Status?>(null)
    val status: StateFlow<Status?> = _status

    suspend fun run(): Status = mutex.withLock {
        val result = attempt()
        _status.value = result
        result
    }

    private suspend fun attempt(): Status {
        if (!enabled()) return Status.Off
        if (!gateway.available()) return Status.Unavailable
        if (!gateway.canWrite()) return Status.NoPermission
        val all = workouts()
        val before = ledger.written()
        val changed = all.filter { before[it.id] != it.fingerprint }
        val gone = before.keys - all.map { it.id }.toSet()
        try {
            changed.chunked(BATCH).forEach { gateway.upsert(it, now()) }
            gone.toList().chunked(BATCH).forEach { gateway.delete(it) }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            return Status.Failed(e.message ?: e.javaClass.simpleName)
        }
        ledger.setWritten(all.associate { it.id to it.fingerprint })
        return Status.Done(all.size, changed.size, gone.size)
    }

    private companion object {
        const val BATCH = 100
    }
}
