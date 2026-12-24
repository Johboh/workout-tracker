package dev.johboh.workouttracker.domain.format

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import kotlin.math.roundToInt

/**
 * Recovers blocks from a logged workout, which has none: the port of the server's
 * `entries_to_blocks()`.
 * - A run of consecutive normal entries of one exercise is one exercise block.
 * - A run of consecutive entries with the same `specialset` is one circuit or EMOM.
 * - Within such a run, a new round starts each time the run's first exercise comes again.
 *
 * Used to show imported workouts by round, and for Train again, Save as template and editing a
 * workout with no stored structure.
 */
object BlockInference {

    /**
     * A set of an inferred block: the entry it came from, or null where a round lacks the exercise
     * (a set deleted at finish). Such a gap is filled with a copy of a neighbouring set when a
     * session or template is built, because those need every exercise in every round.
     */
    data class Exercise(val name: String, val sets: List<Entry?>)

    data class Block(
        val type: BlockType,
        val exercises: List<Exercise>,
        /** circuit and emom: the number of rounds; exercise blocks: 0. */
        val rounds: Int,
        /** emom only, estimated from the `checked` times. */
        val intervalSec: Int?,
    )

    const val DEFAULT_EMOM_INTERVAL_SEC = 60

    fun infer(entries: List<Entry>): List<Block> {
        val blocks = mutableListOf<Block>()
        var i = 0
        while (i < entries.size) {
            val first = entries[i]
            val special = first.specialsetOrNull
            var j = i + 1
            if (special == null) {
                while (j < entries.size && entries[j].specialsetOrNull == null && entries[j].exercise == first.exercise) j++
                blocks += Block(BlockType.Exercise, listOf(Exercise(first.exercise, entries.subList(i, j).toList())), 0, null)
            } else {
                while (j < entries.size && entries[j].specialsetOrNull == special) j++
                blocks += roundBlock(special, entries.subList(i, j))
            }
            i = j
        }
        return blocks
    }

    private fun roundBlock(special: String, run: List<Entry>): Block {
        val type = if (special == "emom") BlockType.Emom else BlockType.Circuit
        val leader = run.first().exercise
        val rounds = mutableListOf<MutableList<Entry>>()
        for (e in run) {
            if (rounds.isEmpty() || e.exercise == leader) rounds += mutableListOf<Entry>()
            rounds.last() += e
        }
        val names = run.map { it.exercise }.distinct()
        val exercises = names.map { name ->
            Exercise(name, rounds.map { round -> round.firstOrNull { it.exercise == name } })
        }
        val interval = if (type == BlockType.Emom) estimateIntervalSec(run) else null
        return Block(type, exercises, rounds.size, interval)
    }

    /** The median gap between consecutive ticks, in whole seconds; 60 when it cannot be told. */
    fun estimateIntervalSec(run: List<Entry>): Int {
        val gaps = run.mapNotNull { it.checked }.zipWithNext { a, b -> b - a }.filter { it > 0 }.sorted()
        if (gaps.isEmpty()) return DEFAULT_EMOM_INTERVAL_SEC
        val median = if (gaps.size % 2 == 1) gaps[gaps.size / 2].toDouble()
        else (gaps[gaps.size / 2 - 1] + gaps[gaps.size / 2]) / 2.0
        return (median / 1000).roundToInt().coerceAtLeast(1)
    }

    /** The planned sets as a template would hold them (what `/templates/from-history` returns). */
    fun toTemplate(name: String, entries: List<Entry>): Template =
        Template(name = name, blocks = infer(entries).map(::toTemplateBlock))

    fun toTemplateBlock(block: Block): TBlock = TBlock(
        type = block.type,
        rounds = block.rounds.takeIf { block.type != BlockType.Exercise },
        intervalSeconds = block.intervalSec,
        exercises = block.exercises.map { ex ->
            TExercise(exercise = ex.name, setup = ex.sets.firstNotNullOfOrNull { it?.setup }, sets = filledSets(ex).map(::toTemplateSet))
        },
    )

    /** The exercise's sets with gaps filled from the nearest earlier set, else the nearest later one. */
    fun filledSets(ex: Exercise): List<Entry> {
        val known = ex.sets.filterNotNull()
        require(known.isNotEmpty()) { "exercise ${ex.name} has no sets" }
        var last: Entry? = null
        return ex.sets.map { e -> (e ?: last ?: known.first()).also { last = it } }
    }

    private fun toTemplateSet(e: Entry) = TSet(
        weight = e.weight,
        reps = e.reps,
        extraWeight = e.extraWeight,
        distanceKM = e.distanceKM,
        distanceM = e.distanceM,
        time = e.time,
        warmup = e.warmup,
        max = e.max,
        fail = e.fail,
        comment = e.setComment?.takeIf { it.isNotBlank() },
    )
}
