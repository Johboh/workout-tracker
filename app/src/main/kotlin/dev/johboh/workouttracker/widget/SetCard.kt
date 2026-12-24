package dev.johboh.workouttracker.widget

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.HowLogged
import dev.johboh.workouttracker.domain.model.SExercise
import dev.johboh.workouttracker.domain.model.SSet
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.Setup
import dev.johboh.workouttracker.domain.session.UpNext
import dev.johboh.workouttracker.domain.time.EmomMath
import dev.johboh.workouttracker.ui.common.PlateHint
import dev.johboh.workouttracker.ui.common.Values

/**
 * What the widget shows of a workout in progress: the exercise being trained with all its sets, or
 * the round of a circuit or EMOM with a set of each exercise ([UpNext.focus]). It moves on by
 * itself when they are all done.
 */
data class SetCard(
    /** The workout the sets belong to, for ticking them. */
    val clientId: String,
    /** "Romanian Deadlift", "Circuit · round 2 of 4", "EMOM · minute 3 of 10". */
    val title: String,
    /** "Bar 20 kg · Reps per side"; null when there is nothing to say. */
    val details: String?,
    val rows: List<Row>,
) {
    data class Row(
        val setId: Long,
        /** In the circle: the set's number, "W" for a warm-up, the round or the minute. */
        val label: String,
        /** Over the values in a circuit or EMOM; null when the card is one exercise. */
        val exercise: String?,
        val cells: List<Cell>,
        /** Under the values: "Each side: 25 + 5", "Same", "MAX", the set's comment. */
        val hint: String?,
        val done: Boolean,
        /** The set to do next. */
        val next: Boolean,
    )

    data class Cell(val value: String, val unit: String)

    companion object {
        /** Null when there is nothing to train: no sets yet, all done, or a past workout is edited. */
        fun of(s: Session, now: Long, how: Map<String, HowLogged>, bars: Map<String, Double>): SetCard? {
            val focus = UpNext.focus(s, now) ?: return null
            val block = focus.block
            val round = focus.round
            if (round == null) {
                val ex = block.exercises.first()
                val bar = how[ex.name]?.barKg?.takeIf { Field.Weight in ex.fields }?.let { HowLogged.startingBar(bars[ex.name], it) }
                val plates = bar?.let { PlateHint.changes(ex.sets.map { set -> set.values.weight }, it) }
                var working = 0
                return SetCard(
                    clientId = s.clientId,
                    title = ex.name,
                    details = listOfNotNull(bar?.let { "Bar ${Values.number(it)} kg" }, how[ex.name]?.subtitle, Setup.text(ex.setup)).joined(),
                    rows = ex.sets.mapIndexed { i, set ->
                        row(ex, set, if (set.warmup) "W" else "${++working}", null, plates?.get(i), focus.setId)
                    },
                )
            }
            val n = block.exercises.size
            val emom = block.type == BlockType.Emom
            val current = block.exercises.indexOfFirst { e -> e.sets.getOrNull(round)?.id == focus.setId }.coerceAtLeast(0)
            return SetCard(
                clientId = s.clientId,
                title = if (emom) {
                    "EMOM · ${Values.intervalWord(block)} ${round * n + current + 1} of ${EmomMath.intervalCount(block)}"
                } else {
                    "Circuit · round ${round + 1} of ${block.rounds}"
                },
                details = null,
                rows = block.exercises.mapIndexedNotNull { i, ex ->
                    val set = ex.sets.getOrNull(round) ?: return@mapIndexedNotNull null
                    row(ex, set, "${if (emom) round * n + i + 1 else round + 1}", ex.name, Setup.text(ex.setup), focus.setId)
                },
            )
        }

        private fun row(ex: SExercise, set: SSet, label: String, exercise: String?, hint: String?, next: Long) = Row(
            setId = set.id,
            label = label,
            exercise = exercise,
            cells = Values.inputFields(ex, live = true).map { f -> Cell(Values.format(f, set.values[f]).ifEmpty { "–" }, Values.label(f)) },
            hint = listOfNotNull(
                "Warm-up".takeIf { exercise != null && set.warmup },
                "MAX".takeIf { set.max },
                "FAIL".takeIf { set.fail },
                hint,
                set.comment?.takeIf { it.isNotBlank() }?.let { "“$it”" },
            ).joined(),
            done = set.done,
            next = set.id == next,
        )

        private fun List<String>.joined(): String? = joinToString(" · ").ifEmpty { null }
    }
}
