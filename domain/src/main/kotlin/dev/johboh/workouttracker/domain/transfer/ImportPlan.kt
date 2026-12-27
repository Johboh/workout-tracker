package dev.johboh.workouttracker.domain.transfer

import dev.johboh.workouttracker.domain.model.Entry
import java.text.Normalizer
import java.util.Locale

/** The exercises there are, for finding those of a file: each name with its fields, and other names to their exercise. */
class KnownExercises(private val fields: Map<String, Set<String>>, others: Map<String, String>) {
    private val names: Map<String, String> = others.mapKeys { fold(it.key) } + fields.keys.associateBy(::fold)
    private val words = fields.keys.sorted().associateWith(::words)

    operator fun contains(name: String) = name in fields

    /** Without [name]. */
    fun fieldsBut(name: String?): Map<String, Set<String>> = fields.filterKeys { it != name }

    /** The exercise's own name: the same but for case, spaces and the kind of apostrophe, or another name it has or had. */
    fun find(name: String): String? = if (name in fields) name else names[fold(name)]

    /** Whether it can be made: nothing is called that, now or before. */
    fun creatable(name: String) = fold(name) !in names && name.length <= NAME_MAX

    /**
     * The closest ones with a score of 0 to 1, best first. Other equipment is another exercise; a name without any
     * means a barbell ("Squat").
     */
    fun similar(name: String, filled: Set<String>): List<Pair<Double, String>> {
        val want = words(name)
        val wanted = want.toSet()
        val gear = wanted intersect GEAR
        val plain = wanted - "barbell"
        val rough = words.mapNotNull { (n, have) ->
            val both = (wanted intersect have.toSet()).size
            if (both == 0) null else 2.0 * both / (wanted.size + have.toSet().size) to n
        }.sortedWith(ORDER)
        return rough.take(40).map { (s, n) ->
            val have = words.getValue(n)
            val set = have.toSet()
            val has = set intersect GEAR
            var score = 0.6 * s + 0.4 * ratio(want.sorted().joinToString(" "), have.sorted().joinToString(" "))
            if (set - "barbell" == plain) {
                score = 0.95
            } else if (gear.isNotEmpty() && FIXED.containsAll(gear) && set == plain - gear) {
                score = 0.9 // "Leg Extension (Machine)": it always is one
            } else if (has != gear && (has.isNotEmpty() || (gear - "barbell").isNotEmpty())) {
                score *= if (has.isNotEmpty() && gear.isNotEmpty() && (has intersect gear).isEmpty()) 0.6 else 0.85
            }
            score * (if (fields.getValue(n).containsAll(filled)) 1.0 else 0.75) to n
        }.sortedWith(ORDER).filter { it.first >= 0.35 }.take(3)
    }

    companion object {
        const val NAME_MAX = 120
        private val ORDER = compareByDescending<Pair<Double, String>> { it.first }.thenBy { it.second }
        private val SHORT = mapOf("db" to "dumbbell", "bb" to "barbell", "kb" to "kettlebell", "bw" to "bodyweight", "ohp" to "overhead press")
        private val GEAR = setOf("barbell", "dumbbell", "kettlebell", "cable", "machine", "smith", "band", "flywheel", "bodyweight", "landmine", "trap")
        private val FIXED = setOf("machine", "cable", "bodyweight")
        private val WORD = Regex("""[\p{L}\p{N}]+""")
        private val SPACES = Regex("""\s+""")

        fun fold(name: String): String = Normalizer.normalize(name, Normalizer.Form.NFKC)
            .replace('’', '\'').replace('‘', '\'').replace('–', '-').lowercase(Locale.ROOT).trim().replace(SPACES, " ")

        private fun words(name: String): List<String> = WORD.findAll(fold(name)).flatMap { m ->
            val w = m.value
            (SHORT[w] ?: if (w.length > 3 && w.endsWith("s") && !w.endsWith("ss")) w.dropLast(1) else w).split(' ')
        }.toList()

        /** How alike two texts are, 0 to 1: Python's difflib.SequenceMatcher.ratio(). */
        internal fun ratio(a: String, b: String): Double {
            if (a.isEmpty() && b.isEmpty()) return 1.0
            fun matches(aFrom: Int, aTo: Int, bFrom: Int, bTo: Int): Int {
                if (aFrom >= aTo || bFrom >= bTo) return 0
                var best = 0
                var bestA = aFrom
                var bestB = bFrom
                var lengths = IntArray(b.length + 1)
                for (i in aFrom until aTo) {
                    val next = IntArray(b.length + 1)
                    for (j in bFrom until bTo) {
                        if (a[i] != b[j]) continue
                        val k = (if (j > bFrom) lengths[j] else 0) + 1
                        next[j + 1] = k
                        if (k > best) { best = k; bestA = i - k + 1; bestB = j - k + 1 }
                    }
                    lengths = next
                }
                if (best == 0) return 0
                return best + matches(aFrom, bestA, bFrom, bestB) + matches(bestA + best, aTo, bestB + best, bTo)
            }
            return 2.0 * matches(0, a.length, 0, b.length) / (a.length + b.length)
        }
    }
}

object SameSets {
    /** Whether two workouts have the same sets, by the values in [columns]; their starts are compared elsewhere. */
    fun same(a: List<Entry>, b: List<Entry>, columns: Set<String> = Columns.SHARED.toSet() + Columns.HEART_RATE + Columns.SETUP): Boolean {
        fun value(e: Entry, c: String) = Columns.of(e, c).let { if (c == "workout") (it as String).trim() else it }
        return a.size == b.size && a.zip(b).all { (x, y) -> (columns - "start").all { value(x, it) == value(y, it) } }
    }
}

/** A workout that is here already. */
data class WorkoutHere(val start: Long, val end: Long?, val name: String)

/** The workouts of a [file] sorted by what is to be done with them, with the names the [exercises] have here. */
class ImportPlan private constructor(val file: WorkoutFile, private val exercises: KnownExercises) {
    class Planned(val start: Long, val entries: List<Entry>, /** The one here at the same time. */ val other: WorkoutHere? = null) {
        val name get() = entries.first().workout
    }

    /** Not here; here with the same sets; here with others (never changed); at the same time as another one here. */
    val new = mutableListOf<Planned>()
    val same = mutableListOf<Planned>()
    val different = mutableListOf<Planned>()
    val overlap = mutableListOf<Planned>()

    /** A name in the file to the exercise it is here. */
    val matched = sortedMapOf<String, String>()

    /** An exercise there is none of here. */
    data class Unknown(
        val name: String,
        val sets: Int,
        val workouts: Int,
        val fields: List<String>,
        val suggestions: List<String>,
        val canCreate: Boolean,
        val onlyInOverlapping: Boolean,
        /** What to do with it, unless the user says otherwise. */
        val default: Choice,
    )

    sealed interface Choice {
        data class As(val name: String) : Choice
        data object Create : Choice
        data object LeaveOut : Choice
    }

    val unknown: List<Unknown> by lazy {
        uses(new + overlap).map { (name, uses) ->
            val fields = filled(uses.map { it.second })
            val close = exercises.similar(name, fields.toSet())
            val canCreate = exercises.creatable(name)
            Unknown(
                name = name,
                sets = uses.size,
                workouts = uses.distinctBy { it.first.start }.size,
                fields = fields,
                suggestions = close.map { it.second },
                canCreate = canCreate,
                onlyInOverlapping = uses.all { it.first.other != null },
                default = close.firstOrNull()?.takeIf { it.first >= 0.8 }?.let { Choice.As(it.second) } ?: if (canCreate) Choice.Create else Choice.LeaveOut,
            )
        }.sortedWith(compareByDescending<Unknown> { it.sets }.thenBy { it.name })
    }

    private fun uses(workouts: List<Planned>): Map<String, List<Pair<Planned, Entry>>> =
        workouts.flatMap { w -> w.entries.map { w to it } }.filter { it.second.exercise !in exercises }.groupBy { it.second.exercise }

    /** What the import writes. [created]: new exercises, with their fields. */
    class Result(val workouts: List<List<Entry>>, val skippedSets: Int, val created: Map<String, List<String>>)

    /** [choices]: for each exercise in [unknown] that is needed. Throws [UnreadableWorkouts] when it cannot be done. */
    fun result(choices: Map<String, Choice>, overlapping: Boolean): Result {
        val chosen = if (overlapping) new + overlap else new
        val names = HashMap<String, String?>()
        val created = sortedMapOf<String, List<String>>()
        for ((name, uses) in uses(chosen)) {
            names[name] = when (val c = choices[name] ?: throw UnreadableWorkouts("There is no decision for the exercise $name.")) {
                is Choice.As -> if (c.name in exercises) c.name else throw UnreadableWorkouts("The library has no exercise called ${c.name}.")
                Choice.Create -> {
                    if (!exercises.creatable(name)) throw UnreadableWorkouts("$name cannot be created: there is an exercise with that name.")
                    created[name] = filled(uses.map { it.second })
                    name
                }
                Choice.LeaveOut -> null
            }
        }
        var skipped = 0
        val out = chosen.sortedBy { it.start }.map { w ->
            w.entries.mapNotNull { e ->
                val name = if (e.exercise in names) names[e.exercise] else e.exercise
                if (name == null) { skipped++; null } else e.copy(exercise = name)
            }
        }.filter { it.isNotEmpty() }
        if (out.isEmpty()) throw UnreadableWorkouts("There is nothing to import: no new workouts in the file.")
        return Result(out, skipped, created)
    }

    companion object {
        /** [sets]: those of the workouts here that start with one of the file, by their start. */
        fun of(file: WorkoutFile, exercises: KnownExercises, here: List<WorkoutHere>, sets: Map<Long, List<Entry>>): ImportPlan {
            val plan = ImportPlan(file, exercises)
            val byStart = here.associateBy { it.start }
            val spans = here.filter { it.end != null && it.end > it.start }.sortedWith(compareBy({ it.start }, { it.end }))
            val spelled = HashMap<String, String>()
            for ((start, read) in file.workouts.toSortedMap()) {
                val entries = read.map { e ->
                    val known = exercises.find(e.exercise)
                    if (known != null && known != e.exercise) plan.matched[e.exercise] = known
                    // One there is none of: the same however it is spelled in the file.
                    e.copy(exercise = known ?: spelled.getOrPut(KnownExercises.fold(e.exercise)) { e.exercise.trim().replace(Regex("""\s+"""), " ") })
                }
                if (start in byStart) {
                    (if (SameSets.same(entries, sets[start].orEmpty(), file.columns)) plan.same else plan.different) += Planned(start, entries)
                    continue
                }
                val end = entries.first().end ?: start
                val other = spans.firstOrNull { s -> s.start <= maxOf(end, start) && s.end!! > start && (s.start < end || s.start <= start) }
                if (other == null) plan.new += Planned(start, entries) else plan.overlap += Planned(start, entries, other)
            }
            return plan
        }

        /** The columns with values in these sets, as an exercise's fields. */
        private fun filled(entries: List<Entry>): List<String> = Columns.VALUES.filter { c ->
            val values = entries.mapNotNull { Columns.of(it, c) }
            // 0 in these means "not filled in" when nothing else says so.
            values.isNotEmpty() && (c !in ZERO_IS_NOTHING || values.any { it != 0.0 })
        }

        private val ZERO_IS_NOTHING = setOf("rpm", "calories", "time-per-500")
    }
}
