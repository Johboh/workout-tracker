package dev.johboh.workouttracker.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.HowLogged
import kotlinx.coroutines.launch
import dev.johboh.workouttracker.domain.plates.Plates
import dev.johboh.workouttracker.domain.session.SessionOps

/** The plate helper under the number pad: what goes on each side of the bar for this weight. */
object PlateHint {
    /** Said in the set list when the bar stays as it is. */
    const val SAME = "Same"

    /**
     * The hint for typing [targetKg] into set [index] of an exercise whose sets weigh [weights]
     * (the earlier ones say what is on the bar now), on a [barKg] bar. Null when there is nothing
     * to say.
     */
    fun text(targetKg: Double?, weights: List<Double?>, index: Int, barKg: Double = Plates.BAR_KG): String? {
        if (targetKg == null || targetKg <= 0) return null
        val before = Plates.sequence(weights.take(index), barKg).lastOrNull { it != null }
        val plan = Plates.plan(targetKg, before?.perSide, barKg)
            ?: return "Lighter than the ${kg(barKg)} kg bar"
        val side = if (plan.perSide.isEmpty()) "Just the bar" else "Each side: " + plan.perSide.joinToString(" + ", transform = ::kg)
        val first = if (plan.exact) side else "Closest: ${kg(plan.weightKg)} kg. $side"
        if (before == null) return first
        return "$first\n${change(plan, "Same as the set before")}"
    }

    /**
     * For the set list: per set of an exercise whose sets weigh [weights], in order on a [barKg]
     * bar, only what to do to the bar. The first loaded set says the whole load ("Each side: 10");
     * each later one what changes from the set loaded before it ("Put on 10", "Take off 5",
     * "Same"). Null for a set with no weight.
     */
    fun changes(weights: List<Double?>, barKg: Double): List<String?> {
        val plans = Plates.sequence(weights, barKg)
        var loaded = false
        return weights.mapIndexed { i, w ->
            if (w == null || w <= 0) return@mapIndexed null
            val plan = plans[i] ?: return@mapIndexed "Lighter than the ${kg(barKg)} kg bar"
            val text = if (!loaded) {
                if (plan.perSide.isEmpty()) "Just the bar" else "Each side: " + plan.perSide.joinToString(" + ", transform = ::kg)
            } else {
                change(plan, SAME)
            }
            loaded = true
            if (plan.exact) text else "Closest: ${kg(plan.weightKg)} kg. $text"
        }
    }

    /** What to change from the set before: "Put on 2.5", "Take off 5, put on 2.5", or [same]. */
    private fun change(plan: Plates.Plan, same: String): String = when {
        plan.same -> same
        plan.remove.isEmpty() -> "Put on " + plan.add.joinToString(" + ", transform = ::kg)
        plan.add.isEmpty() -> "Take off " + plan.remove.joinToString(" + ", transform = ::kg)
        else -> "Take off " + plan.remove.joinToString(" + ", transform = ::kg) + ", put on " + plan.add.joinToString(" + ", transform = ::kg)
    }

    private fun kg(v: Double) = Values.number(v)
}

/** How each exercise's numbers are logged, for the screens: exercises not in it are plain totals. */
@Composable
fun howLogged(): Map<String, HowLogged> {
    val all by LocalContext.current.container.howLogged.collectAsState()
    return all
}

/**
 * Under an exercise's name: "Weight per hand · reps per side", when its numbers are not totals;
 * nothing otherwise. The same in a workout, a saved workout and a workout from the history.
 */
@Composable
fun HowLoggedLine(exercise: String, tag: String) {
    val line = howLogged()[exercise]?.subtitle ?: return
    Text(
        line,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        modifier = Modifier.testTag(tag),
    )
}

/**
 * [PlateHint] for the set the pad is on, when it edits the weight of an exercise loaded with plates
 * on both sides of a bar (the library gives it a usual bar). The bar starts as the one the user
 * last chose for the exercise, else the usual one, else 20 kg; a choice is kept for next time.
 */
@Composable
fun plateHint(loc: SessionOps.SetLocation?, buffer: PadBuffer): PadHint? {
    val bar = barState(loc?.exercise?.name) ?: return null
    if (loc == null || buffer.field != Field.Weight) return null
    // The set being typed counts as its buffer, not its stored value. "" while there is nothing
    // to say keeps the pad's height steady.
    val text = PlateHint.text(buffer.value, loc.exercise.sets.map { it.values.weight }, loc.index, bar.kg) ?: ""
    return PadHint(text, bar.kg, bar.usualKg, bar.choose)
}

/**
 * The bar of an exercise loaded with plates on a bar: [kg] the one in use (the same for all its
 * sets), [usualKg] the library's usual one; [choose] changes it for this exercise from now on.
 */
class BarState(val kg: Double, val usualKg: Double, val choose: (Double) -> Unit)

/**
 * The bar for [exercise], or null when it is not loaded on a bar. It is the one the user last
 * chose for the exercise, else the usual one, else 20 kg; the pad and the set list share it.
 */
@Composable
fun barState(exercise: String?): BarState? {
    val c = LocalContext.current.container
    val how = howLogged()
    val chosen by c.bars.collectAsState()
    val scope = rememberCoroutineScope()
    val name = exercise ?: return null
    val usual = how[name]?.barKg ?: return null
    return BarState(HowLogged.startingBar(chosen[name], usual), usual) { kg -> scope.launch { c.settings.setBar(name, kg) } }
}
