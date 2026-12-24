package dev.johboh.workouttracker.data.repo

import androidx.room.withTransaction
import dev.johboh.workouttracker.data.db.AppDatabase
import dev.johboh.workouttracker.data.db.MetaKeys
import dev.johboh.workouttracker.data.db.SyncMetaEntity
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.renamed

/**
 * An exercise can get another name on the server, which says what it was called before
 * (`former_names`). Everything here goes by the name, so it follows: the logged workouts, the
 * templates, the workout in progress, and the bar, rest and fields chosen for the exercise.
 */
class ExerciseRenames(
    private val db: AppDatabase,
    private val sessions: SessionRepo,
    private val settings: SettingsStore,
) {
    /** Follows the names of [library], once per change. Safe to repeat when interrupted. */
    suspend fun follow(library: List<ExerciseDto>) {
        val current = library.mapTo(HashSet()) { it.name }
        val names = library.flatMap { e -> e.formerNames.filter { it !in current }.map { it to e.name } }.toMap()
        val mark = names.toSortedMap().toString().hashCode().toString()
        if (names.isEmpty() || db.syncMeta().get(MetaKeys.EXERCISE_NAMES) == mark) return
        val name = { n: String -> names[n] ?: n }
        settings.renameExercises(names)
        sessions.update { it.renamed(name) }
        db.withTransaction {
            overrides(names)
            workouts(name)
            templates(name)
            db.syncMeta().put(SyncMetaEntity(MetaKeys.EXERCISE_NAMES, mark))
        }
    }

    private suspend fun overrides(names: Map<String, String>) {
        val dao = db.exercises()
        val all = dao.overrides()
        for (o in all) {
            val new = names[o.name] ?: continue
            if (all.none { it.name == new }) dao.putOverride(o.copy(name = new))
            dao.deleteOverrides(listOf(o.name))
        }
    }

    private suspend fun workouts(name: (String) -> String) {
        val dao = db.workouts()
        for (u in dao.exerciseUses()) if (name(u.exercise) != u.exercise) dao.renameEntries(u.exercise, name(u.exercise))
        for (w in dao.all()) {
            val new = w.copy(
                exercises = w.exercises.map(name).distinct(),
                swaps = w.swaps.renamed(name),
                structure = w.structure?.let { s ->
                    runCatching {
                        val old = DomainJson.local.decodeFromString(Session.serializer(), s)
                        old.renamed(name).let { if (it == old) s else DomainJson.local.encodeToString(Session.serializer(), it) }
                    }.getOrDefault(s)
                },
            )
            if (new != w) dao.update(new)
        }
    }

    /** The server's copy has the new names already: nothing to upload. */
    private suspend fun templates(name: (String) -> String) {
        val dao = db.templates()
        for (t in dao.all()) {
            val old = TemplateRepo.decode(t.body)
            val new = old.renamed(name)
            if (new != old) dao.upsert(t.copy(body = TemplateRepo.encode(new)))
        }
    }
}
