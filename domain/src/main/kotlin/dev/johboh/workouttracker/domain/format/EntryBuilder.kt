package dev.johboh.workouttracker.domain.format

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.SExercise
import dev.johboh.workouttracker.domain.model.SSet
import dev.johboh.workouttracker.domain.model.Session

/** What the Finish screen decides. */
data class FinishInfo(
    val name: String,
    val start: Long,
    val end: Long,
    val comment: String? = null,
)

/**
 * Turns a finished session into the logged format, one entry per set done, in the order of
 * performance.
 */
object EntryBuilder {

    fun build(session: Session, finish: FinishInfo): List<Entry> {
        val out = mutableListOf<Entry>()
        for (block in session.blocks) {
            when (block.type) {
                BlockType.Exercise -> for (ex in block.exercises) {
                    for (set in ex.sets) emit(out, session, finish, ex, set, null)
                }
                // Interleaved by round: A1, B1, A2, B2, …
                BlockType.Circuit, BlockType.Emom -> for (round in 0 until block.rounds) {
                    for (ex in block.exercises) {
                        val set = ex.sets.getOrNull(round) ?: continue
                        emit(out, session, finish, ex, set, block.type.specialset)
                    }
                }
            }
        }
        return out
    }

    private fun emit(
        out: MutableList<Entry>,
        session: Session,
        finish: FinishInfo,
        ex: SExercise,
        set: SSet,
        specialset: String?,
    ) {
        // Sets not done are left out, and so is an exercise with none done.
        val checked = set.checkedAt ?: return
        val fields = ex.fields.toSet()
        // A column of the exercise's kind that the user left empty is written as 0;
        // a column outside the kind is null. Bodyweight comes from the session.
        fun num(field: Field): Double? = when {
            field !in fields -> null
            field == Field.Bodyweight -> session.bodyweight
            else -> set.values[field] ?: 0.0
        }
        out += Entry(
            workout = finish.name,
            start = finish.start,
            end = finish.end,
            exercise = ex.name,
            specialset = specialset,
            weight = num(Field.Weight),
            bodyweight = num(Field.Bodyweight),
            extraWeight = num(Field.ExtraWeight),
            distanceKM = num(Field.DistanceKM),
            distanceM = num(Field.DistanceM),
            reps = if (Field.Reps in fields) set.values.reps ?: 0 else null,
            rpm = num(Field.Rpm),
            timePer500 = num(Field.TimePer500),
            calories = num(Field.Calories),
            time = if (Field.Time in fields) TimeCodec.format(set.values.timeSec ?: 0) else null,
            warmup = set.warmup,
            max = set.max,
            fail = set.fail,
            checked = checked,
            setComment = set.comment?.takeIf { it.isNotBlank() },
            workoutComment = finish.comment?.takeIf { it.isNotBlank() },
            setup = ex.setup,
            // Seldom measured, and a heart rate of 0 says nothing: left out when empty.
            heartRate = set.values.heartRate?.takeIf { it > 0 && Field.HeartRate in fields },
        )
    }
}
