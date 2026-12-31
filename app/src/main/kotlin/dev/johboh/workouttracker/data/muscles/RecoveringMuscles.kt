package dev.johboh.workouttracker.data.muscles

import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.data.repo.HistoryRepo
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.domain.stats.Muscles
import dev.johboh.workouttracker.domain.stats.Readiness
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import java.util.concurrent.ConcurrentHashMap

/** The muscles still recovering from the finished workouts, asked for by exercise. */
class RecoveringMuscles(private val at: Map<String, Long>, private val info: (String) -> Muscles.Info?) {
    private val known = ConcurrentHashMap<String, List<Readiness.Recovering>>()

    /** The main muscles of [exercise] that are recovering; empty when it is ready to be done. */
    fun of(exercise: String): List<Readiness.Recovering> =
        if (at.isEmpty()) emptyList() else known.getOrPut(exercise) { Readiness.recovering(info(exercise), at) }

    companion object {
        val NONE = RecoveringMuscles(emptyMap()) { null }
    }
}

/**
 * [RecoveringMuscles] now; none with the setting off. The workout in progress is not in the history yet, so
 * its first exercise does not mark the next one. Worked out again when the history or the library changes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun recoveringMuscles(history: HistoryRepo, exercises: ExerciseRepo, settings: SettingsStore, now: () -> Long): Flow<RecoveringMuscles> =
    combine(settings.showRecovering, history.observeWorkouts(), exercises.observeCount()) { on, _, _ -> on }
        .mapLatest { on ->
            if (!on) return@mapLatest RecoveringMuscles.NONE
            val t = now()
            // From a workout's start, and its sets come later: a day more, so a long one is not missed.
            val sets = Readiness.sets(history.entriesSince(t - Readiness.RECOVERING_MS - DAY_MS))
            val info = exercises.muscleInfo()
            RecoveringMuscles(Readiness.recovering(sets, info, t), info)
        }
        .flowOn(Dispatchers.Default)

private const val DAY_MS = 24 * 3_600_000L
