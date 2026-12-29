package dev.johboh.workouttracker.data.diagnostics

import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.RestTimer
import dev.johboh.workouttracker.domain.model.SBlock
import dev.johboh.workouttracker.domain.model.SExercise
import dev.johboh.workouttracker.domain.model.SSet
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.ui.common.Values

/**
 * What changed in the workout, in words for the diagnostics log: "Rowing (Machine) #12, set 2: done". Comments, notes and the
 * body weight are only said to have changed.
 */
object SessionChanges {
    fun started(s: Session): String {
        val how = when (val m = s.mode) {
            SessionMode.Live -> "Started"
            is SessionMode.Edit -> if (m.asNew) "Opened a copy of" else "Opened to edit"
        }
        val exercises = s.blocks.flatMap { b -> b.exercises.map { "${name(it)} × ${it.sets.size}" + if (b.exercises.size > 1) " (${b.type})" else "" } }
        return "$how \"${s.name}\", ${s.sets.count()} sets: ${exercises.joinToString().ifEmpty { "empty" }}"
    }

    fun of(a: Session, b: Session): List<String> = buildList {
        if (a.name != b.name) add("Workout renamed to \"${b.name}\"")
        if (a.comment != b.comment) add("Workout comment changed")
        if (a.startedAt != b.startedAt) add("Start moved by ${(b.startedAt - a.startedAt) / 1000} s")
        if (a.bodyweight != b.bodyweight) add("Body weight changed")
        blocks(a, b)
        if (a.rest != b.rest) add("Rest timer: ${rest(b.rest)}")
        if (a.hold != b.hold) add("Held set: ${b.hold?.let { "set #${it.setId}, ${it.targetMs?.let { ms -> "${ms / 1000} s" } ?: "stopwatch"}, ${it.sides} side(s)" } ?: "ended"}")
    }

    private fun MutableList<String>.blocks(a: Session, b: Session) {
        val old = a.blocks.associateBy { it.id }
        val new = b.blocks.associateBy { it.id }
        (old.keys - new.keys).forEach { id -> add("Removed ${old.getValue(id).exercises.joinToString { name(it) }}") }
        for (block in b.blocks) {
            val was = old[block.id]
            if (was == null) add("Added ${block.type}: ${block.exercises.joinToString { "${name(it)} × ${it.sets.size}" }}") else block(was, block)
        }
        if (a.blocks.map { it.id }.filter { it in new } != b.blocks.map { it.id }.filter { it in old }) add("Exercises moved")
    }

    private fun MutableList<String>.block(a: SBlock, b: SBlock) {
        val what = "${b.type} #${b.id}"
        if (a.type != b.type) add("$what: was ${a.type}")
        if (a.rounds != b.rounds) add("$what: ${b.rounds} rounds, was ${a.rounds}")
        if (a.intervalSec != b.intervalSec) add("$what: every ${b.intervalSec} s, was ${a.intervalSec}")
        if (a.selectedRound != b.selectedRound || a.selectedInterval != b.selectedInterval) add("$what: shows round ${b.selectedRound + 1}, interval ${b.selectedInterval + 1}")
        if (a.emom != b.emom) add("$what: ${b.emom ?: "not started"}")
        val old = a.exercises.associateBy { it.id }
        (old.keys - b.exercises.map { it.id }.toSet()).forEach { add("Removed ${name(old.getValue(it))}") }
        for (e in b.exercises) {
            val was = old[e.id]
            if (was == null) add("Added ${name(e)} × ${e.sets.size}") else exercise(was, e)
        }
    }

    private fun MutableList<String>.exercise(a: SExercise, b: SExercise) {
        if (a.name != b.name) add("${name(a)} is now ${b.name}")
        if (a.note != b.note) add("${name(b)}: note changed")
        if (a.setup != b.setup) add("${name(b)}: setup ${b.setup ?: "none"}")
        if (a.keepSwap != b.keepSwap) add("${name(b)}: keep the swap ${b.keepSwap}")
        if (a.showAllFields != b.showAllFields) add("${name(b)}: all fields shown ${b.showAllFields}")
        val old = a.sets.associateBy { it.id }
        a.sets.forEachIndexed { i, s -> if (b.sets.none { it.id == s.id }) add("${name(b)}: removed set ${i + 1} (#${s.id})") }
        b.sets.forEachIndexed { i, s ->
            val what = "${name(b)}, set ${i + 1} (#${s.id})"
            val was = old[s.id]
            if (was == null) add("$what: added, ${Values.describe(s.values, b.fields)}${if (s.done) ", done" else ""}") else set(what, was, s)
        }
    }

    private fun MutableList<String>.set(what: String, a: SSet, b: SSet) {
        val parts = Field.entries.filter { a.values[it] != b.values[it] }
            .map { "${Values.label(it)} ${Values.format(it, a.values[it]).ifEmpty { "–" }} → ${Values.format(it, b.values[it]).ifEmpty { "–" }}" }.toMutableList()
        if (a.done != b.done) parts += if (b.done) "done" else "not done any more"
        if (a.warmup != b.warmup) parts += "warm-up ${b.warmup}"
        if (a.max != b.max) parts += "max ${b.max}"
        if (a.fail != b.fail) parts += "to failure ${b.fail}"
        if (a.comment != b.comment) parts += "comment changed"
        if (parts.isNotEmpty()) add("$what: ${parts.joinToString()}")
    }

    private fun name(e: SExercise) = "${e.name} #${e.id}"

    private fun rest(r: RestTimer?) = when (r) {
        null -> "none"
        is RestTimer.Running -> "${r.durationMs / 1000} s, until ${r.endsAt}"
        is RestTimer.Paused -> "paused with ${r.remainingMs / 1000} s left"
    }
}
