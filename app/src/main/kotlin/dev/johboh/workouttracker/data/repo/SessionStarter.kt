package dev.johboh.workouttracker.data.repo

import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.domain.format.TimeCodec
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.time.Clock
import java.util.UUID

/** Starts a workout: from a template, empty, or from a logged workout (Train again, Edit, Save as new). */
class SessionStarter(
    private val sessions: SessionRepo,
    private val templates: TemplateRepo,
    private val exercises: ExerciseRepo,
    private val history: HistoryRepo,
    private val settings: SettingsStore,
    private val clock: Clock,
) {
    sealed interface Result {
        data object Started : Result
        /** A workout is already in progress: there is never a second one. */
        data object AlreadyRunning : Result
        data object NotFound : Result
    }

    suspend fun fromTemplate(templateId: String): Result {
        val t = templates.get(templateId)?.template ?: return Result.NotFound
        val s = SessionFactory.fromTemplate(
            template = t,
            templateId = templateId,
            clientId = newClientId(),
            now = clock.now(),
            bodyweight = settings.currentBodyweight().kg,
            lookup = exercises.lookup(),
        )
        if (!sessions.start(s)) return Result.AlreadyRunning
        templates.markUsed(templateId)
        return Result.Started
    }

    /**
     * A generated workout ("I feel lucky"), started like a template but linked to none: it
     * uploads without template_id, and nothing carries over.
     */
    suspend fun fromGenerated(template: Template): Result {
        val s = SessionFactory.fromTemplate(
            template = template,
            templateId = null,
            clientId = newClientId(),
            now = clock.now(),
            bodyweight = settings.currentBodyweight().kg,
            lookup = exercises.lookup(),
        )
        return start(s)
    }

    suspend fun empty(name: String = DEFAULT_NAME): Result {
        val s = SessionFactory.empty(newClientId(), name, clock.now(), settings.currentBodyweight().kg)
        return if (sessions.start(s)) Result.Started else Result.AlreadyRunning
    }

    /**
     * Train again: a new workout with the same exercises, sets and planned values, none done. What
     * was measured (rpm, /500m, kcal, bpm) stays with the old one.
     */
    suspend fun trainAgain(workoutKey: String): Result {
        val entries = history.entries(workoutKey).ifEmpty { return Result.NotFound }
        val s = SessionFactory.fromEntries(
            entries = entries,
            clientId = newClientId(),
            keepTicks = false,
            now = clock.now(),
            fallbackBodyweight = settings.currentBodyweight().kg,
            lookup = exercises.lookup(),
        )
        return start(SessionOps.withoutResults(s))
    }

    /**
     * Edit a finished app workout: the session keeps its client_id, ticks and times, so saving
     * replaces the workout here and on the server. The stored blocks are used while they still
     * describe the entries; otherwise they are inferred from the entries.
     */
    suspend fun edit(workoutKey: String): Result {
        val w = history.workout(workoutKey) ?: return Result.NotFound
        // Any workout with a client_id: the app's own, and imported ones (the server gives them one).
        if (w.clientId == null) return Result.NotFound
        return start(logged(w, workoutKey) ?: return Result.NotFound)
    }

    /**
     * Save as new workout: a copy of any logged workout (imported ones too) with every set as it was,
     * under a new client_id, so saving adds a workout and leaves the original alone. It ends now and
     * lasts as long as the original; the Finish screen changes that.
     */
    suspend fun asNew(workoutKey: String): Result {
        val w = history.workout(workoutKey) ?: return Result.NotFound
        val logged = logged(w, workoutKey) ?: return Result.NotFound
        return start(SessionFactory.asNew(logged, newClientId(), w.start, w.end ?: w.start, clock.now()))
    }

    /** A logged workout as a session with its ticks: the stored blocks if they still fit, else inferred. */
    private suspend fun logged(w: dev.johboh.workouttracker.data.db.WorkoutEntity, workoutKey: String): Session? {
        val end = w.end ?: w.start
        val stored = w.structure?.let {
            runCatching { dev.johboh.workouttracker.domain.format.DomainJson.local.decodeFromString(Session.serializer(), it) }.getOrNull()
        }
        return if (stored != null) {
            stored.copy(
                clientId = workoutKey,
                mode = dev.johboh.workouttracker.domain.model.SessionMode.Edit(w.start, end),
                name = w.name,
                comment = w.comment,
                startedAt = w.start,
                rest = null,
                blocks = stored.blocks.map { it.copy(emom = null) },
            )
        } else {
            val entries = history.entries(workoutKey).ifEmpty { return null }
            SessionFactory.fromEntries(entries, workoutKey, keepTicks = true, now = clock.now(), fallbackBodyweight = settings.currentBodyweight().kg, lookup = exercises.lookup())
                .copy(templateId = w.templateId)
                .let { dev.johboh.workouttracker.domain.session.Swaps.restore(it, w.swaps) }
        }
    }

    suspend fun start(s: Session): Result = if (sessions.start(s)) Result.Started else Result.AlreadyRunning

    companion object {
        const val DEFAULT_NAME = "Workout"

        fun newClientId(): String = UUID.randomUUID().toString()

        /** A logged set's values, for "last time" and pre-filling. */
        fun valuesOf(e: Entry) = SetValues(
            weight = e.weight,
            reps = e.reps,
            extraWeight = e.extraWeight,
            distanceKM = e.distanceKM,
            distanceM = e.distanceM,
            timeSec = e.time?.let(TimeCodec::parse),
            rpm = e.rpm,
            timePer500 = e.timePer500,
            calories = e.calories,
            heartRate = e.heartRate,
        )
    }
}
