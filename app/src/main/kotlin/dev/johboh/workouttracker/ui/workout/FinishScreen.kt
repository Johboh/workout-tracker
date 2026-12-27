package dev.johboh.workouttracker.ui.workout

import androidx.compose.material3.Switch
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.repo.WorkoutSaver
import dev.johboh.workouttracker.domain.time.FinishTimes
import dev.johboh.workouttracker.ui.common.DateTimePickerDialog
import dev.johboh.workouttracker.ui.common.Formats
import kotlinx.coroutines.flow.first

/** Start, end, name and comment, then Save. Back returns to the workout. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinishScreen(onBack: () -> Unit, onSaved: (key: String, live: Boolean) -> Unit) {
    val context = LocalContext.current
    val vm: FinishViewModel = viewModel {
        val c = context.container
        FinishViewModel(c.sessions, WorkoutSaver(c.database, c.sessions, c.clock, { c.settings.hasServer.first() }, c.syncEngine::templateUpdated), c.templates, c.syncScheduler, c.clock)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.savedKey) { state.savedKey?.let { onSaved(it, state.live) } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (state.editing) "Save changes" else "Finish workout") },
                navigationIcon = { IconButton(onClick = onBack, modifier = Modifier.testTag("finish_back")) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to the workout") } },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Button(
                    onClick = vm::save,
                    enabled = state.canSave,
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(16.dp).testTag("save_workout"),
                ) { Text(if (state.saving) "Saving…" else if (state.editing) "Save changes" else "Save workout") }
            }
        },
    ) { padding ->
        if (state.loading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = state.name, onValueChange = vm::setName, label = { Text("Name") }, singleLine = true,
                isError = state.nameMissing,
                supportingText = if (state.nameMissing) ({ Text("The workout needs a name") }) else null,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().testTag("finish_name"),
            )
            TimeRow("Start", state.start, "finish_start") { picking = "start" }
            TimeRow("End", state.end, "finish_end") { picking = "end" }
            Text(
                "Duration ${FinishTimes.formatDuration(state.end - state.start)}",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.testTag("finish_duration"),
            )
            state.lastTick?.let {
                Text(
                    "The last set was ticked at ${Formats.time(it)}, more than 3 hours ago, so the end is set 5 minutes after it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.testTag("finish_stale_note"),
                )
            }
            state.timeProblems.forEach { Text(it.message, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("finish_time_problem")) }
            OutlinedTextField(
                value = state.comment, onValueChange = vm::setComment, label = { Text("Comment") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().testTag("finish_comment"),
            )
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    if (state.setsDone == 0) {
                        Text(
                            "No sets are done. Tick at least one set, or discard the workout.",
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("finish_nothing_done"),
                        )
                    } else {
                        Text(
                            "${state.setsDone} ${if (state.setsDone == 1) "set" else "sets"} of ${state.exercisesDone} ${if (state.exercisesDone == 1) "exercise" else "exercises"} will be saved.",
                            modifier = Modifier.testTag("finish_counts"),
                        )
                    }
                }
            }
            state.question?.let { q -> UpdateCard(q, state.updateTemplate, vm::setUpdateTemplate) }
            if (state.invalid.isNotEmpty()) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(12.dp).testTag("finish_invalid")) {
                        Text("This workout can't be saved as it is:", color = MaterialTheme.colorScheme.onErrorContainer)
                        state.invalid.forEach { Text(it, color = MaterialTheme.colorScheme.onErrorContainer) }
                    }
                }
            }
        }
    }

    picking?.let { which ->
        DateTimePickerDialog(
            title = if (which == "start") "Start" else "End",
            initial = if (which == "start") state.start else state.end,
            latest = System.currentTimeMillis(),
            onDismiss = { picking = null },
            onPicked = {
                if (which == "start") vm.setStart(it) else vm.setEnd(it)
                picking = null
            },
        )
    }

}

/**
 * Shape changes (sets or exercises added or deleted, a new order, a Smart shuffle) never reach the
 * template unless the switch is on; weights and reps carry over either way.
 */
@Composable
private fun UpdateCard(q: UpdateQuestion, on: Boolean, onChange: (Boolean) -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.testTag("update_card")) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("You changed ${q.templateName} today:", style = MaterialTheme.typography.titleSmall)
            q.changes.forEach { Text("• $it", modifier = Modifier.padding(start = 8.dp)) }
            Row(
                Modifier.fillMaxWidth().toggleable(value = on, role = Role.Switch, onValueChange = onChange).padding(top = 8.dp).testTag("update_template"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Keep these changes for next time", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Switch(checked = on, onCheckedChange = null)
            }
            Text(
                if (on) "${q.templateName} is updated with these changes. Your weights and reps are saved for next time either way."
                else "Just this time: ${q.templateName} stays as it is. Your weights and reps are saved for next time either way.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TimeRow(label: String, at: Long, tag: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = onClick, modifier = Modifier.testTag(tag)) { Text("${Formats.day(at)}  ${Formats.time(at)}") }
    }
}
