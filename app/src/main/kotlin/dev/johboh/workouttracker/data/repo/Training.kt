package dev.johboh.workouttracker.data.repo

import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.domain.session.Rotation
import dev.johboh.workouttracker.domain.stats.Estimate
import dev.johboh.workouttracker.domain.stats.Weeks
import dev.johboh.workouttracker.ui.common.Formats
import java.time.ZoneId

/** "Up next" and "This week" from the stored templates and workouts, for Home and the widget. */
object Training {
    fun upNext(templates: List<TemplateItem>, workouts: List<WorkoutEntity>, now: Long): Rotation.Next? {
        val done = workouts.map { Rotation.Done(it.templateId, it.name, it.end ?: it.start) } +
            // Done elsewhere (the server's last_done), before the history has it.
            templates.mapNotNull { t -> Formats.isoMs(t.template.lastDone)?.let { Rotation.Done(t.id, t.template.name, it) } }
        return Rotation.next(templates.map { Rotation.Template(it.id, it.template.name) }, done, now)
    }

    /** About how long each template takes ([Estimate]), by template id. [workouts]: newest first. */
    fun estimates(templates: List<TemplateItem>, workouts: List<WorkoutEntity>): Map<String, Long> {
        val lengths = workouts.groupBy({ it.name }, { w -> w.end?.let { it - w.start } })
        return templates.associate { t ->
            t.id to Estimate.of(t.template, lengths[t.template.name].orEmpty().filterNotNull().take(Estimate.RECENT)).ms
        }.filterValues { it > 0 }
    }

    fun week(workouts: List<WorkoutEntity>, now: Long, zone: ZoneId = ZoneId.systemDefault()): Weeks.Week =
        Weeks.of(workouts.map { it.start }, now, zone)

    /** "This week: 2 of 3 · 6-week streak". */
    fun weekText(w: Weeks.Week): String =
        "This week: ${w.count} of ${w.target}" + if (w.streak > 0) " · ${w.streak}-week streak" else ""

    /** "Four day split" for "Four day split: Day A"; null outside a rotation. */
    fun rotationName(next: Rotation.Next): String? =
        if (!next.inRotation) null else next.name.trim().removeSuffix(next.short).trimEnd(' ', ':', '-', '–', '—', '|').ifBlank { null }
}
