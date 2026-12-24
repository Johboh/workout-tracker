package dev.johboh.workouttracker.data.muscles

import android.net.Uri
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.data.net.WorkoutMusclesDto
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.stats.Muscles
import dev.johboh.workouttracker.domain.stats.Readiness

/** One body figure: an image URL (without the theme) and the muscles it shows. */
data class BodyFigure(
    /** [Muscles.STRENGTH] (teal) or [Muscles.CARDIO] (blue). */
    val kind: String,
    val url: String,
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
 * Muscles worked, drawn by the server. A workout or template the server has gets the server's answer;
 * one it has not (in progress, not uploaded yet, changed here) is worked out here with the same
 * rules, and its figure asked for by muscle name. Offline, the local numbers are shown too; the
 * figures then come from the image cache, if they are in it.
 *
 * Figures are asked for by their muscles (`/body.svg?primary=…`), never by workout, so workouts and
 * templates that work the same muscles share one cached image. Each answer is kept in memory for the
 * app's run, so opening the same workout again shows it at once.
 */
class MusclesRepo(
    private val api: ApiClient,
    private val exercises: ExerciseRepo,
    private val baseUrl: suspend () -> String,
) {
    /**
     * A logged workout, by its client_id or start ([key]); [onServer] when the server has this
     * version of it.
     */
    suspend fun forWorkout(key: String, onServer: Boolean, entries: List<Entry>): MusclesView =
        remembered("w|$key|$onServer|${entries.hashCode()}") {
            (if (onServer) server(api.call { workoutMuscles(key) }) else null) ?: local(Muscles.facts(entries))
        }

    /** A saved workout ("My workouts"): the planned sets. */
    suspend fun forTemplate(id: String, onServer: Boolean, template: Template): MusclesView =
        remembered("t|$id|$onServer|${template.hashCode()}") {
            (if (onServer) server(api.call { templateMuscles(id) }) else null) ?: local(Muscles.facts(template))
        }

    /** The latest answers by what was asked (and the server address): a small LRU. */
    private val views = object : LinkedHashMap<String, MusclesView>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MusclesView>) = size > VIEWS_KEPT
    }

    private suspend fun remembered(what: String, make: suspend () -> MusclesView): MusclesView {
        val key = baseUrl() + "|" + what
        synchronized(views) { views[key] }?.let { return it }
        return make().also { v -> synchronized(views) { views[key] = v } }
    }

    /** A workout in progress: the sets done so far. */
    suspend fun forSession(session: Session): MusclesView = local(Muscles.facts(session))

    /** [Readiness] from the logged sets of the last weeks; null when they say nothing. */
    suspend fun readiness(entries: List<Entry>, now: Long): ReadinessView? {
        val v = Readiness.of(Readiness.sets(entries), exercises.muscleInfo(), now)
        if (v.isEmpty) return null
        val url = figureUrl(baseUrl(), v.recovering, v.almostReady, Muscles.STRENGTH)
        return ReadinessView(v, BodyFigure(Muscles.STRENGTH, url, v.recovering, v.almostReady))
    }

    private suspend fun server(r: ApiResult<WorkoutMusclesDto>): MusclesView? {
        val d = (r as? ApiResult.Ok)?.value ?: return null
        val base = baseUrl()
        // The server's own figure URL is per workout; the same figure by muscles is shared.
        fun figure(kind: String, g: dev.johboh.workouttracker.data.net.MuscleGroupDto?): BodyFigure {
            val primary = g?.primary.orEmpty().sorted()
            val secondary = g?.secondary.orEmpty().sorted()
            return BodyFigure(kind, figureUrl(base, primary, secondary, kind), primary, secondary)
        }
        val strength = d.body.strength?.let { figure(Muscles.STRENGTH, d.strength) }
        val cardio = d.body.cardio?.let { figure(Muscles.CARDIO, d.cardio) }
        val s = d.summary
        return MusclesView(
            strength = strength.takeUnless { cardio != null && it != null && it.primary.isEmpty() && it.secondary.isEmpty() },
            cardio = cardio,
            totals = Muscles.Totals(s.exercises, s.sets, s.reps, s.volumeKg, s.heaviestKg, s.averageKg),
            notInLibrary = d.notInLibrary,
        )
    }

    /** The figures from [facts]; the numbers from [totalsFrom] (by default the same sets). */
    suspend fun local(facts: List<Muscles.SetFacts>, totalsFrom: List<Muscles.SetFacts> = facts): MusclesView {
        val info = exercises.muscleInfo()
        val w = Muscles.of(facts, info).let { if (totalsFrom === facts) it else it.copy(totals = Muscles.of(totalsFrom, info).totals) }
        val base = baseUrl()
        fun figure(kind: String, g: Muscles.Group) = BodyFigure(kind, figureUrl(base, g.primary, g.secondary, kind), g.primary.sorted(), g.secondary.sorted())
        return MusclesView(
            strength = figure(Muscles.STRENGTH, w.strength).takeUnless { w.cardio != null && w.strength.isEmpty },
            cardio = w.cardio?.let { figure(Muscles.CARDIO, it) },
            totals = w.totals,
            notInLibrary = w.notInLibrary,
        )
    }

    companion object {
        private const val VIEWS_KEPT = 40

        /** `GET /body.svg?primary=…&secondary=…&kind=…`: any muscles, for what the server does not have. */
        fun figureUrl(base: String, primary: List<String>, secondary: List<String>, kind: String): String =
            "$base/body.svg?primary=${Uri.encode(primary.joinToString(","))}" +
                "&secondary=${Uri.encode(secondary.joinToString(","))}&kind=$kind"

        /** One exercise's figure: primary muscles strong, secondary light. [key]: its id, else its name. */
        /**
         * `GET /exercises/{key}/body.svg?v=…`. The server caches it for a day only with a v, which
         * must change with the muscles: [primary] and [secondary] give it.
         */
        fun exerciseUrl(base: String, key: String, primary: List<String>, secondary: List<String>): String =
            "$base/exercises/${Uri.encode(key)}/body.svg?v=" + version(primary, secondary)

        /** A short tag that changes whenever the muscles do, also when one moves from primary to secondary. */
        fun version(primary: List<String>, secondary: List<String>): String =
            Integer.toHexString((primary.joinToString(",") + "|" + secondary.joinToString(",")).hashCode())

        /** Every figure URL takes the theme, from the system's dark mode. */
        fun themed(url: String, dark: Boolean): String =
            url + (if ('?' in url) "&" else "?") + "theme=" + (if (dark) "dark" else "light")
    }
}
