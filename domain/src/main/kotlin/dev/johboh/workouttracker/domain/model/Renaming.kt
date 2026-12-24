package dev.johboh.workouttracker.domain.model

import dev.johboh.workouttracker.domain.session.Swap

/** The same with [name] applied to every exercise's name: an exercise got a new one on the server. */
fun Session.renamed(name: (String) -> String): Session = copy(
    blocks = blocks.map { b ->
        b.copy(exercises = b.exercises.map { it.copy(name = name(it.name), swappedFrom = it.swappedFrom?.let(name)) })
    },
)

fun Template.renamed(name: (String) -> String): Template =
    copy(blocks = blocks.map { b -> b.copy(exercises = b.exercises.map { it.copy(exercise = name(it.exercise)) }) })

/** Two exercises can have become one: that is no longer a swap. */
fun List<Swap>.renamed(name: (String) -> String): List<Swap> =
    map { it.copy(from = name(it.from), to = name(it.to)) }.filter { it.from != it.to }
