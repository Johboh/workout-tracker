package dev.johboh.workouttracker.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.padding
import dev.johboh.workouttracker.domain.model.Setup
import kotlinx.serialization.json.JsonObject

/**
 * The setup of an exercise in a workout or the workout editor, one chip per value worth showing
 * ([Setup.shown]: "Bench notch 3", "Damper 7"). Tapping one opens its picker; the exercise's menu
 * has the rest.
 */
@Composable
fun SetupChoice(exercise: String, kind: Setup.Kind, value: Int, onPick: (Int?) -> Unit, tag: String) {
    var open by remember { mutableStateOf(false) }
    CompactChip("${kind.title} $value", onClick = { open = true }, tag = tag)
    if (open) {
        SetupPicker(
            kind = kind,
            exercise = exercise,
            value = value,
            onPick = { onPick(it); open = false },
            onDismiss = { open = false },
        )
    }
}

/** The chip's test tag: "incline_<id>" for the bench notch, "damper_<id>". */
fun setupTag(kind: Setup.Kind, exerciseId: Long) = "${kind.key}_$exerciseId"

/**
 * [kind]'s values (the bench's notches, counted from the bottom; the damper 1 to 10); tapping one
 * picks it. Notch 0 on an exercise the library gives no incline means no notch (null), so a lat
 * pulldown never uploads "bench notch 0".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SetupPicker(kind: Setup.Kind, exercise: String, value: Int?, onPick: (Int?) -> Unit, onDismiss: () -> Unit) {
    val inLibrary = howLogged()[exercise]?.setup?.contains(kind.key) == true
    fun pick(n: Int) = onPick(Setup.picked(kind.key, n, inLibrary))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(kind.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    kind.help,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.testTag("${kind.key}_picker"),
                ) {
                    for (n in kind.min..kind.max) {
                        val selected = n == value
                        Surface(
                            onClick = { pick(n) },
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(40.dp).testTag(if (kind.key == Setup.INCLINE) "notch_$n" else "${kind.key}_$n"),
                        ) {
                            Box(contentAlignment = Alignment.Center) { Text("$n") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * A small outlined chip for the row under an exercise's name (the bar, the setup): smaller
 * than Material's, with less padding, so the row stays low.
 */
@Composable
fun CompactChip(text: String, onClick: () -> Unit, tag: String, leading: androidx.compose.ui.graphics.vector.ImageVector? = null) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        Surface(
            onClick = onClick,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
            color = androidx.compose.ui.graphics.Color.Transparent,
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.testTag(tag),
        ) {
            androidx.compose.foundation.layout.Row(
                Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (leading != null) {
                    Icon(leading, null, Modifier.padding(end = 4.dp).size(14.dp))
                }
                Text(text, style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp))
            }
        }
    }
}

/** "Bench notch 3", "Damper 7" under an exercise's name in a saved workout or one from the history. */
@Composable
fun SetupLine(setup: JsonObject?, tag: String) {
    val text = Setup.text(setup) ?: return
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(tag),
    )
}
