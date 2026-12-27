package dev.johboh.workouttracker.ui.muscles

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.johboh.workouttracker.data.muscles.BodyFigure
import dev.johboh.workouttracker.data.muscles.MusclesView
import dev.johboh.workouttracker.domain.stats.Muscles
import dev.johboh.workouttracker.ui.common.Values
import kotlinx.coroutines.CancellationException

/** The colours of worked muscles, in the figures and the legend next to them. */
object MuscleColors {
    fun primary(kind: String, dark: Boolean): Color = when {
        kind == Muscles.CARDIO && dark -> Color(0xFF5AA2F2)
        kind == Muscles.CARDIO -> Color(0xFF257DE0)
        dark -> Color(0xFF3CC3B6)
        else -> Color(0xFF008F84)
    }

    fun secondary(kind: String, dark: Boolean): Color = when {
        kind == Muscles.CARDIO && dark -> Color(0xFF24538C)
        kind == Muscles.CARDIO -> Color(0xFFA8CDF6)
        dark -> Color(0xFF1D6E68)
        else -> Color(0xFF8FD6CF)
    }
}

/** The rest of the figure's colours. */
private class FigureColors(val body: Color, val outline: Color, val muscle: Color, val other: Color)

private val LIGHT = FigureColors(Color(0xFFDAE5E3), Color(0xFF6F7978), Color(0xFFBEC9C7), Color(0xFFA9B4B2))
private val DARK = FigureColors(Color(0xFF2F3635), Color(0xFF899392), Color(0xFF4A5352), Color(0xFF3A4241))

/** A body, front and back (square): the [primary] muscles strong, the [secondary] ones light. Drawn as on the web page. */
@Composable
fun BodyFigureImage(primary: List<String>, secondary: List<String>, kind: String, description: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val shapes by produceState(BodyShapes.ready) { value = BodyShapes.load(context) }
    val levels = remember(primary, secondary) { BodyShapes.levels(primary, secondary) }
    val colors = if (dark) DARK else LIGHT
    Canvas(modifier.aspectRatio(1f).semantics { contentDescription = description; role = Role.Image }) {
        val s = shapes ?: return@Canvas
        val fit = minOf(size.width / s.width, size.height / s.height)
        withTransform({
            translate((size.width - s.width * fit) / 2, (size.height - s.height * fit) / 2)
            scale(fit, fit, Offset.Zero)
        }) {
            s.views.forEach { (name, view) ->
                drawPath(view.outline, colors.body)
                drawPath(view.outline, colors.outline, style = Stroke(3f))
                view.regions.forEach { (region, paths) ->
                    val color = when (levels[name to region]) {
                        true -> MuscleColors.primary(kind, dark)
                        false -> MuscleColors.secondary(kind, dark)
                        null -> if (region in BodyShapes.NOT_MUSCLE) colors.other else colors.muscle
                    }
                    paths.forEach { drawPath(it, color) }
                }
            }
        }
    }
}

/** Strong colour = [strong], light colour = [light]. */
@Composable
fun MuscleLegend(kind: String, strong: String = "Primary", light: String = "Secondary", modifier: Modifier = Modifier) {
    val dark = isSystemInDarkTheme()
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        LegendItem(MuscleColors.primary(kind, dark), strong)
        LegendItem(MuscleColors.secondary(kind, dark), light)
    }
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).background(color, CircleShape))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private sealed interface Load {
    data object Waiting : Load
    data class Shown(val view: MusclesView) : Load
    data object Failed : Load
}

/**
 * "Muscles worked": the figures with their muscles, a legend and the numbers. Loaded when it first
 * scrolls into view, and again whenever [key] changes (an upload changes the figures' version).
 */
@Composable
fun MusclesWorked(
    key: Any?,
    modifier: Modifier = Modifier,
    title: String = "Muscles worked",
    /** For a template: its numbers are the plan. */
    planned: Boolean = false,
    /** Said before the note under the numbers, e.g. what they count. */
    numbers: String? = null,
    load: suspend () -> MusclesView,
) {
    val window = LocalView.current
    var seen by remember { mutableStateOf(false) }
    var state by remember { mutableStateOf<Load>(Load.Waiting) }
    LaunchedEffect(seen, key) {
        if (!seen) return@LaunchedEffect
        state = try {
            Load.Shown(load())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Load.Failed
        }
    }
    Column(
        modifier
            .fillMaxWidth()
            .onGloballyPositioned { c ->
                if (!seen) {
                    val b = c.boundsInWindow()
                    if (b.bottom > 0 && b.top < window.height) seen = true
                }
            }
            .testTag("muscles_worked"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        when (val s = state) {
            Load.Waiting -> Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            Load.Failed -> Text("Could not work out the muscles.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            is Load.Shown -> Shown(s.view, planned, numbers)
        }
    }
}

@Composable
private fun Shown(v: MusclesView, planned: Boolean, numbers: String?) {
    val figures = listOfNotNull(v.strength, v.cardio)
    if (figures.isNotEmpty()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
            figures.forEach { f -> FigureColumn(f, single = figures.size == 1, modifier = Modifier.weight(1f, fill = figures.size > 1)) }
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            MuscleLegend(figures.first().kind, strong = "Primary", light = "Secondary only")
        }
    }
    if (v.notInLibrary.isNotEmpty()) {
        Text(
            "Not drawn (not in the library): ${v.notInLibrary.joinToString(", ")}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Tiles(v.totals)
    Text(
        (if (planned) "Planned sets. " else "") + (numbers?.let { "$it " } ?: "") + "Strength sets only, warm-ups left out; Exercises counts all.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun FigureColumn(f: BodyFigure, single: Boolean, modifier: Modifier) {
    val label = if (f.kind == Muscles.CARDIO) "Cardio" else "Strength"
    Column(modifier.widthIn(max = 300.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MuscleColors.primary(f.kind, isSystemInDarkTheme()))
        BodyFigureImage(
            f.primary, f.secondary, f.kind,
            "$label: ${f.primary.joinToString(", ")}",
            Modifier.fillMaxWidth().then(if (single) Modifier.widthIn(max = 280.dp) else Modifier).testTag("figure_${f.kind}"),
        )
        if (f.primary.isNotEmpty()) {
            Text(f.primary.joinToString(", "), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
        if (f.secondary.isNotEmpty()) {
            Text(
                "Also: ${f.secondary.joinToString(", ")}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun Tiles(t: Muscles.Totals) {
    val tiles = listOfNotNull(
        "Exercises" to "${t.exercises}",
        "Sets" to "${t.sets}",
        "Reps" to "${t.reps}",
        "Volume (kg)" to Values.total(t.volumeKg),
        t.heaviestKg?.let { "Heaviest (kg)" to Values.number(it) },
        t.averageKg?.let { "Average (kg)" to Values.number(Math.round(it * 10) / 10.0) },
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("muscle_tiles")) {
        tiles.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (label, value) -> Tile(label, value, Modifier.weight(1f)) }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Tile(label: String, value: String, modifier: Modifier) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(12.dp), modifier = modifier) {
        Column(Modifier.padding(vertical = 10.dp, horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

/** One exercise's figure, for its info page; mobility exercises have none. */
@Composable
fun ExerciseFigure(name: String, kind: String, primary: List<String>, secondary: List<String>, width: Dp = 280.dp, modifier: Modifier = Modifier) {
    BodyFigureImage(primary, secondary, kind, "Muscles $name works", modifier.widthIn(max = width).fillMaxWidth().testTag("exercise_figure"))
}
