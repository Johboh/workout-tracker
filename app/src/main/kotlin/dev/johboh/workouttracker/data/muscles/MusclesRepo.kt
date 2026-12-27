package dev.johboh.workouttracker.data.muscles

import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.data.net.WorkoutMusclesDto
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.stats.Muscles
import dev.johboh.workouttracker.domain.stats.Readiness

/** One body figure: the muscles it shows. */
data class BodyFigure(
    /** [Muscles.STRENGTH] (teal) or [Muscles.CARDIO] (blue). */
    val kind: String,
    val primary: List<String>,
    val secondary: List<String>,
)

/** The "Muscles worked" section: up to two figures and the numbers. */
data class MusclesView(
    val strength: BodyFigure?,
    val cardio: BodyFigure?,
    val totals: Muscles.Totals,
    val notInLibrary: List<String>,
)

/** How rested the muscles are, and the figure of it (strong: recovering, light: almost ready). */
data class ReadinessView(val view: Readiness.View, val figure: BodyFigure)

/**
 * Muscles worked in a workout or a template, by the same rules as the server's body.py. Each answer is kept in
 * memory for the app's run, so opening the same workout again shows it at once.
 */
class MusclesRepo(private val exercises: ExerciseRepo) {
    /** A logged workout, by its client_id or start ([key]). */
    suspend fun forWorkout(key: String, entries: List<Entry>): MusclesView =
        remembered("w|$key|${entries.hashCode()}") { local(Muscles.facts(entries)) }

    /** A saved workout ("My workouts"): the planned sets. */
    suspend fun forTemplate(id: String, template: Template): MusclesView =
        remembered("t|$id|${template.hashCode()}") { local(Muscles.facts(template)) }

    /** The latest answers by what was asked: a small LRU, empty again when the exercises change. */
    private val views = object : LinkedHashMap<String, MusclesView>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MusclesView>) = size > VIEWS_KEPT
    }

    private suspend fun remembered(what: String, make: suspend () -> MusclesView): MusclesView {
        val key = exercises.version().toString() + "|" + what
        synchronized(views) { views[key] }?.let { return it }
        return make().also { v -> synchronized(views) { views[key] = v } }
    }

    /** A workout in progress: the sets done so far. */
    suspend fun forSession(session: Session): MusclesView = local(Muscles.facts(session))

    /** [Readiness] from the logged sets of the last weeks; null when they say nothing. */
    suspend fun readiness(entries: List<Entry>, now: Long): ReadinessView? {
        val v = Readiness.of(Readiness.sets(entries), exercises.muscleInfo(), now)
        return if (v.isEmpty) null else ReadinessView(v, BodyFigure(Muscles.STRENGTH, v.recovering, v.almostReady))
    }

    /** The figures from [facts]; the numbers from [totalsFrom] (by default the same sets). */
    suspend fun local(facts: List<Muscles.SetFacts>, totalsFrom: List<Muscles.SetFacts> = facts): MusclesView {
        val info = exercises.muscleInfo()
        val w = Muscles.of(facts, info).let { if (totalsFrom === facts) it else it.copy(totals = Muscles.of(totalsFrom, info).totals) }
        fun figure(kind: String, g: Muscles.Group) = BodyFigure(kind, g.primary.sorted(), g.secondary.sorted())
        return MusclesView(
            strength = figure(Muscles.STRENGTH, w.strength).takeUnless { w.cardio != null && w.strength.isEmpty },
            cardio = w.cardio?.let { figure(Muscles.CARDIO, it) },
            totals = w.totals,
            notInLibrary = w.notInLibrary,
        )
    }

    private companion object {
        const val VIEWS_KEPT = 40
    }
}
