package dev.johboh.workouttracker.domain.session

import dev.johboh.workouttracker.domain.format.BlockInference
import dev.johboh.workouttracker.domain.format.TimeCodec
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.SBlock
import dev.johboh.workouttracker.domain.model.SExercise
import dev.johboh.workouttracker.domain.model.SSet
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template

/** Looks up an exercise's fields and volume factor by name (library, local override or guess). */
fun interface ExerciseLookup {
    fun ref(name: String): ExerciseRef
}

/** Builds sessions: from a template, empty, or from a logged workout (Train again, Edit). */
object SessionFactory {

    fun empty(clientId: String, name: String, now: Long, bodyweight: Double) =
        Session(clientId = clientId, name = name, startedAt = now, bodyweight = bodyweight)

    /** A new session with all planned values copied in; the template itself never changes. */
    fun fromTemplate(
        template: Template,
        templateId: String?,
        clientId: String,
        now: Long,
        bodyweight: Double,
        lookup: ExerciseLookup,
    ): Session {
        val ids = IdGen(1)
        val blocks = template.blocks.map { b -> blockFromTemplate(b, ids, lookup) }
        return Session(
            clientId = clientId,
            templateId = templateId,
            name = template.name,
            startedAt = now,
            bodyweight = bodyweight,
            blocks = blocks,
            nextId = ids.next,
        )
    }

    internal fun blockFromTemplate(b: TBlock, ids: IdGen, lookup: ExerciseLookup): SBlock = SBlock(
        id = ids.take(),
        type = b.type,
        rounds = if (b.type == BlockType.Exercise) 0 else b.rounds ?: b.exercises.maxOf { it.sets.size },
        intervalSec = if (b.type == BlockType.Emom) b.intervalSeconds ?: BlockInference.DEFAULT_EMOM_INTERVAL_SEC else null,
        exercises = b.exercises.map { exerciseFromTemplate(it, ids, lookup) },
    )

    private fun exerciseFromTemplate(e: TExercise, ids: IdGen, lookup: ExerciseLookup): SExercise {
        val ref = lookup.ref(e.exercise)
        return SExercise(
            id = ids.take(),
            name = e.exercise,
            fields = ref.fields,
            volumeFactor = ref.volumeFactor,
            note = e.note,
            setup = e.setup,
            sets = e.sets.map { s -> setFromTemplate(s, ids) },
        )
    }

    internal fun setFromTemplate(s: TSet, ids: IdGen) = SSet(
        id = ids.take(),
        values = SetValues(
            weight = s.weight,
            reps = s.reps,
            extraWeight = s.extraWeight,
            distanceKM = s.distanceKM,
            distanceM = s.distanceM,
            timeSec = TimeCodec.parse(s.time),
        ),
        warmup = s.warmup,
        max = s.max,
        fail = s.fail,
        comment = s.comment,
    )

    /**
     * A session from a logged workout, with every value it holds, cardio results included.
     * - [keepTicks] true (Edit): the `checked` times are kept and the mode is [SessionMode.Edit].
     *   Re-finishing it unchanged gives the same entries.
     * - [keepTicks] false (Train again): nothing is ticked and it starts [now].
     *
     * An exercise's fields are the columns its entries fill, so a re-upload matches the original,
     * and the heart rate where the exercise has it (empty, it is left out of the entry); the lookup
     * is otherwise only used for the volume factor, and for fields if the entries fill none.
     */
    fun fromEntries(
        entries: List<Entry>,
        clientId: String,
        keepTicks: Boolean,
        now: Long,
        fallbackBodyweight: Double,
        lookup: ExerciseLookup,
    ): Session {
        require(entries.isNotEmpty()) { "no entries" }
        val first = entries.first()
        val ids = IdGen(1)
        val blocks = BlockInference.infer(entries).map { b ->
            SBlock(
                id = ids.take(),
                type = b.type,
                rounds = b.rounds,
                intervalSec = b.intervalSec,
                exercises = b.exercises.map { ex ->
                    val ref = lookup.ref(ex.name)
                    val filled = BlockInference.filledSets(ex)
                    val known = ex.sets.filterNotNull()
                    val used = Field.entries.filter { f -> known.any { it.has(f) } }.ifEmpty { ref.fields }
                    val fields = if (Field.HeartRate in ref.fields) (used + Field.HeartRate).distinct().sorted() else used
                    SExercise(
                        id = ids.take(),
                        name = ex.name,
                        fields = fields,
                        volumeFactor = ref.volumeFactor,
                        setup = known.firstNotNullOfOrNull { it.setup },
                        sets = filled.mapIndexed { i, e ->
                            // A filled gap stays not done, so it is left out again at finish.
                            val real = ex.sets[i] != null
                            setFromEntry(e, ids, checked = if (keepTicks && real) e.checked else null)
                        },
                    )
                },
            )
        }
        val bodyweight = entries.firstNotNullOfOrNull { it.bodyweight?.takeIf { bw -> bw > 0 } } ?: fallbackBodyweight
        return Session(
            clientId = clientId,
            mode = if (keepTicks) SessionMode.Edit(first.start, first.end ?: first.start) else SessionMode.Live,
            name = first.workout,
            comment = if (keepTicks) first.workoutComment else null,
            startedAt = if (keepTicks) first.start else now,
            bodyweight = bodyweight,
            blocks = blocks,
            nextId = ids.next,
        )
    }

    /**
     * Save as new workout: [logged] (a logged workout opened with its ticks, as for Edit) becomes a
     * new workout with [clientId] that ends at [now] and lasts as long as the original. Ticks move
     * with it, so the sets keep their order and stay done; the template link and timers are dropped.
     */
    fun asNew(logged: Session, clientId: String, originalStart: Long, originalEnd: Long, now: Long): Session {
        val length = (originalEnd - originalStart).coerceAtLeast(MIN_LENGTH_MS)
        val start = now - length
        val shift = start - originalStart
        return logged.copy(
            clientId = clientId,
            mode = SessionMode.Edit(start, now, asNew = true),
            templateId = null,
            startedAt = start,
            rest = null,
            blocks = logged.blocks.map { b ->
                b.copy(
                    emom = null,
                    exercises = b.exercises.map { e ->
                        // Not from a template, so nothing is swapped.
                        e.copy(
                            sets = e.sets.map { s -> s.copy(checkedAt = s.checkedAt?.let { (it + shift).coerceIn(start, now) }, added = false) },
                            swappedFrom = null,
                            keepSwap = false,
                        )
                    },
                )
            },
        )
    }

    /** A copy of a workout with no length (start = end) still needs an end after its start. */
    const val MIN_LENGTH_MS = 60_000L

    private fun setFromEntry(e: Entry, ids: IdGen, checked: Long?) = SSet(
        id = ids.take(),
        values = SetValues(
            weight = e.weight,
            reps = e.reps,
            extraWeight = e.extraWeight,
            distanceKM = e.distanceKM,
            distanceM = e.distanceM,
            timeSec = TimeCodec.parse(e.time),
            rpm = e.rpm,
            timePer500 = e.timePer500,
            calories = e.calories,
            heartRate = e.heartRate,
        ),
        warmup = e.warmup,
        max = e.max,
        fail = e.fail,
        comment = e.setComment,
        checkedAt = checked,
    )
}

/** Hands out the ids of one session. */
internal class IdGen(var next: Long) {
    fun take(): Long = next++
}
