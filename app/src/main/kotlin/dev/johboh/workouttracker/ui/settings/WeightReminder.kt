package dev.johboh.workouttracker.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.johboh.workouttracker.domain.session.Progression

/** "Off" or "After 4 times". */
fun weightReminderChoice(times: Int): String = if (times == 0) "Off" else "After $times times"

/** The line under the setting. */
fun weightReminderText(times: Int): String =
    if (times == 0) "Off: no weights are suggested."
    else "After $times times at the same weight, a workout suggests the next one."

/** Off, or after how many sessions at the same weight ([Progression]). */
@Composable
fun WeightReminderDialog(selected: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("weight_reminder_dialog"),
        title = { Text("Weight increase reminder") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "When an exercise has had the same weight and reps this many times in a row in the same saved " +
                        "workout, the next weight is suggested. If you stay, it comes back after as many times again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                Progression.TIMES.forEach { n ->
                    Row(
                        Modifier.fillMaxWidth()
                            .selectable(selected = n == selected, role = Role.RadioButton) { onPick(n) }
                            .padding(vertical = 10.dp)
                            .testTag("weight_reminder_$n"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = n == selected, onClick = null)
                        Text(weightReminderChoice(n), Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
