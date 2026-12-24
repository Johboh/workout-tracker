package dev.johboh.workouttracker.data.repo

import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.domain.model.Entry
import kotlinx.coroutines.withTimeoutOrNull

/**
 * "Start from last time?": the most recent session of an exercise in any workout. Asked of the server
 * (GET /exercises/history?limit=1); when it cannot be reached, the history kept on the phone answers
 * instead.
 */
class LastTimeRepo(private val api: ApiClient, private val history: HistoryRepo) {

    /** One session: when, in which workout, and its sets in order. */
    data class Session(val start: Long, val workout: String?, val sets: List<Entry>)

    /** Null when the exercise was never done (or only offline and not in the local history). */
    suspend fun of(exercise: String): Session? {
        val server = withTimeoutOrNull(SERVER_TIMEOUT_MS) { api.call { exerciseHistory(exercise, 1) } }
        if (server is ApiResult.Ok) {
            val s = server.value.sessions.firstOrNull() ?: return null
            return s.sets.takeIf { it.isNotEmpty() }?.let { Session(s.start, s.workout, it) }
        }
        val local = history.lastSession(exercise, Long.MAX_VALUE)
        return local.takeIf { it.isNotEmpty() }?.let { Session(it.first().start, it.first().workout, it) }
    }

    /**
     * The last time [exercise] was in an EMOM: its EMOM sets only. From the history kept on the
     * phone, which holds every workout; null when it never was.
     */
    suspend fun lastInEmom(exercise: String): Session? {
        for ((_, sets) in history.exerciseHistoryByWorkout(exercise)) {
            val emom = sets.filter { it.specialsetOrNull == "emom" }
            if (emom.isNotEmpty()) return Session(emom.first().start, emom.first().workout, emom)
        }
        return null
    }

    companion object {
        /** Without a connection the call fails fast; this only bounds a slow network. */
        const val SERVER_TIMEOUT_MS = 4_000L
    }
}
