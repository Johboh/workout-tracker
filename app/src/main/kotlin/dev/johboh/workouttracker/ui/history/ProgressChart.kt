package dev.johboh.workouttracker.ui.history

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.johboh.workouttracker.domain.stats.Progress
import dev.johboh.workouttracker.ui.common.Formats
import dev.johboh.workouttracker.ui.common.Values
import kotlin.math.abs

/** A value of [metric] as shown: "76 kg", "1:58 /500m", "12 reps", "1:30", "5 km". */
fun formatProgress(metric: Progress.Metric, v: Double): String = when (metric) {
    Progress.Metric.E1rm, Progress.Metric.Heaviest -> "${Values.number(Math.round(v * 10) / 10.0)} kg"
    Progress.Metric.Pace -> "${Values.duration(Math.round(v).toInt())} /500m"
    Progress.Metric.Reps -> "${Math.round(v)} reps"
    Progress.Metric.Time -> Values.duration(Math.round(v).toInt())
    Progress.Metric.Distance -> if (v >= 1000) "${Values.number(Math.round(v / 10) / 100.0)} km" else "${Math.round(v)} m"
}

/**
 * One line, a point per workout, over time. The best and the latest are labelled; a tap or a drag
 * shows any point's value and day above the chart. The workouts listed below are its table.
 */
@Composable
fun ProgressChart(series: Progress.Series, modifier: Modifier = Modifier) {
    val pts = series.points
    if (pts.size < 2) return
    val scheme = MaterialTheme.colorScheme
    val line = scheme.primary
    val ring = scheme.surfaceContainerLow
    val grid = scheme.outlineVariant
    val ink = scheme.onSurfaceVariant
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = ink)
    val valueStyle = MaterialTheme.typography.labelMedium.copy(color = scheme.onSurface)
    val measurer = rememberTextMeasurer()
    var selected by remember(series) { mutableStateOf<Int?>(null) }
    val best = series.best
    val format = { v: Double -> formatProgress(series.metric, v) }

    val lo0 = pts.minOf { it.value }
    val hi0 = pts.maxOf { it.value }
    val pad = if (hi0 > lo0) (hi0 - lo0) * 0.15 else maxOf(abs(hi0) * 0.1, 1.0)
    val lo = lo0 - pad
    val hi = hi0 + pad
    val t0 = pts.first().at
    val t1 = pts.last().at
    // Lower is better (the pace): better is up, as everywhere else.
    fun yFrac(v: Double) = ((v - lo) / (hi - lo)).let { if (series.lowerIsBetter) it else 1 - it }.toFloat()
    fun xFrac(i: Int) = if (t1 > t0) ((pts[i].at - t0).toDouble() / (t1 - t0)).toFloat() else i.toFloat() / (pts.size - 1)

    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(series.metric.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            val shown = selected?.let { pts[it] } ?: pts.last()
            Text(
                "${Formats.shortDay(shown.at)} · ${format(shown.value)}",
                style = MaterialTheme.typography.bodySmall,
                color = ink,
                modifier = Modifier.testTag("progress_readout"),
            )
        }
        val gutter = 44.dp
        val description = "${series.metric.label}: from ${format(pts.first().value)} on ${Formats.shortDay(t0)} to " +
            "${format(pts.last().value)} on ${Formats.shortDay(t1)}; best ${best?.let { format(it.value) }}"
        Canvas(
            Modifier.fillMaxWidth().height(150.dp).testTag("progress_chart")
                .semantics { contentDescription = description }
                .pointerInput(series) {
                    fun pick(x: Float) {
                        val left = gutter.toPx()
                        val w = size.width - left - 12.dp.toPx()
                        selected = pts.indices.minBy { abs(left + xFrac(it) * w - x) }
                    }
                    detectTapGestures { pick(it.x) }
                }
                .pointerInput(series) {
                    detectDragGestures(onDragEnd = {}) { change, _ ->
                        val left = gutter.toPx()
                        val w = size.width - left - 12.dp.toPx()
                        selected = pts.indices.minBy { abs(left + xFrac(it) * w - change.position.x) }
                    }
                },
        ) {
            val left = gutter.toPx()
            val top = 18.dp.toPx() // room for the labels above the points
            val w = size.width - left - 12.dp.toPx()
            val h = size.height - top - 4.dp.toPx()
            fun at(i: Int) = Offset(left + xFrac(i) * w, top + yFrac(pts[i].value) * h)

            // Three hairline gridlines with their values: recessive, solid.
            for (k in 0..2) {
                val v = lo0 + (hi0 - lo0) * k / 2.0
                val y = top + yFrac(v) * h
                drawLine(grid, Offset(left, y), Offset(left + w, y), strokeWidth = 1.dp.toPx())
                if (hi0 > lo0 || k == 1) {
                    val text = measurer.measure(format(v).substringBefore(" "), labelStyle)
                    drawText(text, topLeft = Offset(left - text.size.width - 6.dp.toPx(), y - text.size.height / 2f))
                }
            }
            selected?.let { i -> drawLine(ink.copy(alpha = 0.5f), Offset(at(i).x, top), Offset(at(i).x, top + h), strokeWidth = 1.dp.toPx()) }

            val path = Path().apply {
                moveTo(at(0).x, at(0).y)
                for (i in 1 until pts.size) lineTo(at(i).x, at(i).y)
            }
            drawPath(path, line, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

            // Markers when there is room for them; else only the ones that matter.
            val bestIndex = best?.let { pts.indexOf(it) } ?: -1
            val marked = if (pts.size <= 30) pts.indices.toSet() else setOfNotNull(bestIndex.takeIf { it >= 0 }, pts.lastIndex, selected)
            for (i in marked) marker(at(i), line, ring, big = i == selected)

            // Direct labels: the best and the latest, once if they are the same.
            fun label(i: Int) {
                val text = measurer.measure(format(pts[i].value), valueStyle)
                val x = (at(i).x - text.size.width / 2f).coerceIn(left, size.width - text.size.width.toFloat())
                drawText(text, topLeft = Offset(x, at(i).y - text.size.height - 6.dp.toPx()))
            }
            if (bestIndex >= 0) label(bestIndex)
            if (pts.lastIndex != bestIndex && abs(at(pts.lastIndex).x - at(bestIndex.coerceAtLeast(0)).x) > 60.dp.toPx()) label(pts.lastIndex)
        }
        Row(Modifier.fillMaxWidth().padding(start = gutter)) {
            Text(Formats.shortDay(t0), style = labelStyle, modifier = Modifier.weight(1f))
            Text(Formats.shortDay(t1), style = labelStyle)
            androidx.compose.foundation.layout.Spacer(Modifier.width(4.dp))
        }
    }
}

/** A filled dot of at least 8 dp with a 2 dp ring in the surface colour. */
private fun DrawScope.marker(c: Offset, color: androidx.compose.ui.graphics.Color, ring: androidx.compose.ui.graphics.Color, big: Boolean) {
    val r = (if (big) 6 else 4).dp.toPx()
    drawCircle(ring, radius = r + 2.dp.toPx(), center = c)
    drawCircle(color, radius = r, center = c)
}

/** The heaviest set for each number of reps: "5 reps · 72.5 kg · 14 Dec". */
@Composable
fun RecordsTable(records: List<Progress.Record>, modifier: Modifier = Modifier) {
    if (records.isEmpty()) return
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier.testTag("records_table"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Records", style = MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth()) {
            Text("Reps", style = MaterialTheme.typography.labelSmall, color = ink, modifier = Modifier.width(56.dp))
            Text("Heaviest", style = MaterialTheme.typography.labelSmall, color = ink, modifier = Modifier.weight(1f))
            Text("First done", style = MaterialTheme.typography.labelSmall, color = ink)
        }
        records.forEach { r ->
            Row(Modifier.fillMaxWidth().testTag("record_${r.reps}")) {
                Text("${r.reps}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(56.dp))
                Text("${Values.number(r.load)} kg", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(Formats.day(r.at), style = MaterialTheme.typography.bodySmall, color = ink)
            }
        }
    }
}
