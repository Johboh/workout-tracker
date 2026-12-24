package dev.johboh.workouttracker.ui.blocks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.johboh.workouttracker.data.repo.LastTimeRepo
import dev.johboh.workouttracker.data.repo.SessionStarter
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.model.Setup
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.session.EmomPlan
import dev.johboh.workouttracker.domain.session.EmomPlans
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.template.LastTime
import dev.johboh.workouttracker.ui.common.Formats
import dev.johboh.workouttracker.ui.common.Values
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/**
 * "Start from last time?": exercises were picked, and at least one has been done before. [sessions]:
 * the last session of each picked exercise that has one.
 */
data class LastTimeOffer(
    val pick: PickFor,
    val refs: List<ExerciseRef>,
    val sessions: Map<String, LastTimeRepo.Session>,
)

/** Adding picked exercises, the same in the template editor and in a workout (and on the web). */
object AddExercises {

    /**
     * What to do once the picker returns: null when nothing needs asking (a change of exercise, or
     * none of them done before), else the offer to show.
     */
    suspend fun offer(pick: PickFor, refs: List<ExerciseRef>, lastTime: LastTimeRepo): LastTimeOffer? {
        if (pick is PickFor.Change) return null
        val found = coroutineScope {
            refs.map { r -> async { lastTime.of(r.name)?.let { r.name to it } } }.awaitAll()
        }.filterNotNull().toMap()
        return if (found.isEmpty()) null else LastTimeOffer(pick, refs, found)
    }

    /**
     * Adds [refs] for [pick]. [last]: per exercise, the planned sets to start from ("Use these
     * sets"); the others start empty. In a circuit or EMOM an exercise gets one set per round from
     * its working sets, the last one repeated if there are fewer. [setups]: per exercise, how the
     * equipment was set up last time (the bench notch, the damper), given to the added exercise.
     */
    fun apply(
        s: Session,
        pick: PickFor,
        refs: List<ExerciseRef>,
        last: Map<String, List<TSet>>,
        emptySets: Int,
        circuitRounds: Int,
        emomRounds: Int,
        setups: Map<String, JsonObject> = emptyMap(),
    ): Session = withSetups(s, added(s, pick, refs, last, emptySets, circuitRounds, emomRounds), setups)

    /**
     * The EMOM sheet to open for picked exercises: a new EMOM ([PickFor.Emom]), or the EMOM they
     * are added to. Null for any other pick (circuits and single exercises keep the last-time offer).
     * Each exercise's line starts from its last EMOM, else its last time (EmomPlans.prefill).
     */
    suspend fun emomPlan(s: Session, pick: PickFor, refs: List<ExerciseRef>, lastTime: LastTimeRepo): EmomPlan? {
        val existing = (pick as? PickFor.AddToBlock)?.let { p -> s.blocks.firstOrNull { it.id == p.blockId && it.type == BlockType.Emom } }
        if (pick !is PickFor.Emom && existing == null) return null
        val interval = existing?.intervalSec ?: EmomPlans.DEFAULT_INTERVAL_SEC
        val found = coroutineScope {
            refs.map { r -> async { Triple(r, lastTime.lastInEmom(r.name), lastTime.of(r.name)) } }.awaitAll()
        }
        val prefill = found.associate { (r, emom, last) ->
            r.name to EmomPlans.prefill(
                r.fields,
                emom = emom?.sets?.filter { !it.warmup }?.map(SessionStarter::valuesOf),
                last = last?.sets?.filter { !it.warmup }?.map(SessionStarter::valuesOf),
                intervalSec = interval,
                emomWhen = emom?.let { "on ${Formats.shortDay(it.start)}" },
                lastWhen = last?.let { Formats.shortDay(it.start) },
                describeTime = Values::duration,
            )
        }
        val setups = found.mapNotNull { (r, emom, last) ->
            (emom?.sets.orEmpty() + last?.sets.orEmpty()).lastOrNull { it.setup != null }?.setup?.let { r.name to it }
        }.toMap()
        return if (existing == null) EmomPlans.forNew(refs, prefill, setups)
        else EmomPlans.forBlock(s, existing.id)?.let { EmomPlans.withAdded(it, refs, prefill, setups) }
    }

    private fun withSetups(before: Session, after: Session, setups: Map<String, JsonObject>): Session {
        if (setups.isEmpty()) return after
        val old = before.blocks.flatMap { b -> b.exercises.map { it.id } }.toSet()
        return after.blocks.flatMap { it.exercises }.filter { it.id !in old && it.setup == null }.fold(after) { acc, ex ->
            val su = setups[ex.name] ?: return@fold acc
            Setup.KINDS.fold(acc) { a, k -> Setup.value(su, k.key)?.let { v -> SessionOps.setSetup(a, ex.id, k.key, v) } ?: a }
        }
    }

    private fun added(
        s: Session,
        pick: PickFor,
        refs: List<ExerciseRef>,
        last: Map<String, List<TSet>>,
        emptySets: Int,
        circuitRounds: Int,
        emomRounds: Int,
    ): Session {
        fun perRound(rounds: Int) = refs.mapNotNull { r ->
            last[r.name]?.let { LastTime.perRound(it, rounds) }?.takeIf { it.isNotEmpty() }?.let { r.name to it }
        }.toMap()
        return when (pick) {
            PickFor.Exercises -> refs.fold(s) { acc, r ->
                val planned = last[r.name].orEmpty()
                if (planned.isNotEmpty()) SessionOps.addPlannedExercise(acc, r, planned)
                else SessionOps.addExerciseBlock(acc, r, List(emptySets) { SetValues() })
            }
            PickFor.Circuit -> SessionOps.addRoundBlock(s, BlockType.Circuit, refs, rounds = circuitRounds, planned = perRound(circuitRounds))
            PickFor.Emom -> SessionOps.addRoundBlock(s, BlockType.Emom, refs, rounds = emomRounds, intervalSec = 60, planned = perRound(emomRounds))
            is PickFor.AddToBlock -> {
                val rounds = s.blocks.firstOrNull { it.id == pick.blockId }?.rounds ?: 0
                val planned = perRound(rounds)
                refs.fold(s) { acc, r -> SessionOps.addExerciseToBlock(acc, pick.blockId, r, planned = planned[r.name]) }
            }
            is PickFor.Change -> SessionOps.changeExercise(s, pick.exerciseId, refs.first())
        }
    }

    /** How each offered exercise's equipment was set up last time; kept also when starting empty. */
    fun setups(offer: LastTimeOffer): Map<String, JsonObject> =
        offer.sessions.mapNotNull { (name, last) -> last.sets.lastOrNull { it.setup != null }?.setup?.let { name to it } }.toMap()

    /** The answer to an offer: the planned sets to use, or none ("Start empty"). */
    fun planned(offer: LastTimeOffer, use: Boolean): Map<String, List<TSet>> =
        if (!use) emptyMap() else offer.sessions.mapValues { LastTime.planned(it.value.sets) }

    /** "3 × 8 @ 31 kg", "warm-up 10 @ 40 kg, 3 × 8 @ 80 kg", "2 × 24 kg · 32 m". */
    fun summary(sets: List<Entry>, fields: List<Field>): String {
        data class Group(val warmup: Boolean, val text: String, var count: Int)
        val groups = mutableListOf<Group>()
        for (e in sets) {
            val text = short(SessionStarter.valuesOf(e).planned(), fields)   // what is offered: no results
            val last = groups.lastOrNull()
            if (last != null && last.warmup == e.warmup && last.text == text) last.count++ else groups += Group(e.warmup, text, 1)
        }
        return groups.joinToString(", ") { g ->
            (if (g.warmup) "warm-up " else "") + (if (g.count > 1) "${g.count} × " else "") + g.text
        }
    }

    private fun short(v: SetValues, fields: List<Field>): String {
        val reps = v.reps
        return when {
            reps != null && v.weight != null && Field.Weight in fields -> "$reps @ ${Values.number(v.weight)} kg"
            reps != null && (v.extraWeight ?: 0.0) != 0.0 && Field.ExtraWeight in fields -> "$reps @ +${Values.number(v.extraWeight)} kg"
            else -> Values.describe(v, fields)
        }
    }
}

@Composable
fun LastTimeDialog(offer: LastTimeOffer, onUse: () -> Unit, onEmpty: () -> Unit, onDismiss: () -> Unit) {
    val rounds = offer.pick !is PickFor.Exercises
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Start from last time?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("last_time_offer")) {
                offer.refs.forEach { r ->
                    val s = offer.sessions[r.name]
                    if (s == null) {
                        Text("${r.name}: not done before, starts empty", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        val where = listOfNotNull(Formats.shortDay(s.start), s.workout?.let { "($it)" }).joinToString(" ")
                        Text("${r.name}, $where: ${AddExercises.summary(s.sets, r.fields)}")
                    }
                }
                if (rounds) {
                    Text(
                        "One set per round, from the working sets.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onUse, modifier = Modifier.testTag("last_time_use")) { Text("Use these sets") } },
        dismissButton = { TextButton(onClick = onEmpty, modifier = Modifier.testTag("last_time_empty")) { Text("Start empty") } },
    )
}
