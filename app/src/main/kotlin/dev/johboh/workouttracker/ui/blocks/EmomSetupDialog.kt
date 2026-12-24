package dev.johboh.workouttracker.ui.blocks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.EmomPlan
import dev.johboh.workouttracker.ui.common.Values

/**
 * The EMOM sheet: how often, how long, and one line of values per exercise that goes into every
 * minute. [intervalLocked]: the EMOM has started, so its interval stays. [minRounds]: it cannot be
 * cut shorter than this (minutes done or running).
 */
@Composable
fun EmomSetupDialog(
    plan: EmomPlan,
    intervalLocked: Boolean,
    minRounds: Int,
    onDismiss: () -> Unit,
    onSave: (EmomPlan) -> Unit,
) {
    var intervalText by remember { mutableStateOf(Values.duration(plan.intervalSec)) }
    var rounds by remember { mutableStateOf(plan.rounds) }
    // Per line, per field: the text typed.
    val texts = remember {
        mutableStateListOf(*plan.lines.map { l -> l.fields.associateWith { f -> text(f, l.values[f]) } }.toTypedArray())
    }
    val interval = if (intervalLocked) plan.intervalSec else parseDuration(intervalText)
    val parsed = plan.lines.mapIndexed { i, l -> l.fields.associateWith { f -> parse(f, texts[i][f].orEmpty()) } }
    val valid = interval != null && parsed.all { m -> m.values.all { it != null } }
    val n = plan.lines.size.coerceAtLeast(1)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (plan.blockId == null) "New EMOM" else "Edit EMOM") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("emom_setup"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = intervalText,
                    onValueChange = { intervalText = it },
                    enabled = !intervalLocked,
                    singleLine = true,
                    label = { Text("Every") },
                    isError = interval == null,
                    supportingText = { Text(if (intervalLocked) "Started: the interval stays" else "Seconds, or minutes:seconds such as 1:30") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().testTag("emom_setup_interval"),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Length", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = { rounds-- }, enabled = rounds > minRounds.coerceAtLeast(1), modifier = Modifier.testTag("emom_setup_less")) {
                        Icon(Icons.Filled.Remove, "Shorter")
                    }
                    Text(
                        length((interval ?: plan.intervalSec) * rounds * n) + " · " + if (rounds == 1) "1 round" else "$rounds rounds",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.testTag("emom_setup_length"),
                    )
                    IconButton(onClick = { rounds++ }, modifier = Modifier.testTag("emom_setup_more")) { Icon(Icons.Filled.Add, "Longer") }
                }
                Text(
                    plan.lines.joinToString(" → ") { it.ref.name } + if (n > 1) ", in turn" else ", every interval",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider()
                plan.lines.forEachIndexed { i, line ->
                    Text(line.ref.name, style = MaterialTheme.typography.titleSmall)
                    if (line.fields.isEmpty()) {
                        Text("Nothing to plan", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        line.fields.forEach { f ->
                            val t = texts[i][f].orEmpty()
                            OutlinedTextField(
                                value = t,
                                onValueChange = { v -> texts[i] = texts[i] + (f to v) },
                                singleLine = true,
                                label = { Text(Values.label(f)) },
                                placeholder = if (f in line.varies) ({ Text("varies") }) else null,
                                isError = parsed[i][f] == null,
                                keyboardOptions = KeyboardOptions(keyboardType = if (f == Field.Reps || f == Field.Time) KeyboardType.Number else KeyboardType.Decimal),
                                modifier = Modifier.weight(1f).testTag("emom_line_${i}_${f.column}"),
                            )
                        }
                    }
                    val time = parsed[i][Field.Time]?.getOrNull()
                    when {
                        time != null && interval != null && time >= interval ->
                            Text("Longer than the interval", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        line.varies.isNotEmpty() ->
                            Text("Fields left empty keep each minute's own value", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        line.note != null ->
                            Text(line.note.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val lines = plan.lines.mapIndexed { i, l ->
                        l.copy(values = l.fields.fold(SetValues()) { v, f -> v.with(f, parsed[i][f]?.getOrNull()) })
                    }
                    onSave(plan.copy(intervalSec = interval ?: plan.intervalSec, rounds = rounds, lines = lines))
                },
                enabled = valid,
                modifier = Modifier.testTag("emom_setup_save"),
            ) { Text(if (plan.blockId == null) "Add" else "Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** "10 min", or "7:30" when not whole minutes. */
private fun length(sec: Int) = if (sec % 60 == 0) "${sec / 60} min" else Values.duration(sec)

private fun text(f: Field, v: Double?): String = when {
    v == null -> ""
    f == Field.Time -> Values.duration(v.toInt())
    else -> Values.number(v)
}

/** Empty is a value too (none); null means the text does not parse. */
private fun parse(f: Field, t: String): Result<Double?>? {
    val s = t.trim()
    if (s.isEmpty()) return Result.success(null)
    return when (f) {
        Field.Time -> parseDuration(s)?.let { Result.success(it.toDouble()) }
        Field.Reps -> s.toIntOrNull()?.takeIf { it >= 0 }?.let { Result.success(it.toDouble()) }
        else -> s.replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0 }?.let { Result.success(it) }
    }
}
