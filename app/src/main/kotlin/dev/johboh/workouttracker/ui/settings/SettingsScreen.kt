package dev.johboh.workouttracker.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Celebration
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.ImportExport
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.MonitorWeight
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.johboh.workouttracker.BuildConfig
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.sync.SyncResult

/** The settings with a page of their own. The names are kept in the navigation state. */
enum class SettingsPage(val title: String, val icon: ImageVector) {
    Workout("Workout", Icons.Outlined.FitnessCenter),
    Timers("Timers and sounds", Icons.Outlined.Timer),
    Celebrations("Celebrations", Icons.Outlined.Celebration),
    Health("Health Connect", Icons.Outlined.MonitorHeart),
    Server("Server and sync", Icons.Outlined.CloudSync),
    Transfer("Import and export", Icons.Outlined.ImportExport),
    Diagnostics("Diagnostics", Icons.Outlined.BugReport),
    App(if (BuildConfig.UPDATES_ITSELF) "About and updates" else "About", Icons.Outlined.Info),
    ;

    val tag: String get() = "settings_${name.lowercase()}"
}

/** The view model of the settings and their pages, kept with [owner]: the settings' place in the navigation. */
@Composable
fun settingsViewModel(owner: ViewModelStoreOwner): SettingsViewModel {
    val context = LocalContext.current
    return viewModel(owner) {
        val c = context.container
        SettingsViewModel(c.settings, c.exercises, c.history, c.syncEngine, c.syncScheduler, c.database.outbox(), c.templates, c.serverSwitch)
    }
}

/** The settings: what there is, each with what it is set to now. */
@Composable
fun SettingsScreen(vm: SettingsViewModel, onBack: () -> Unit, onOpen: (SettingsPage) -> Unit) {
    val updates = LocalContext.current.container.updates
    val state by vm.state.collectAsStateWithLifecycle()
    val data by vm.data.collectAsStateWithLifecycle()
    val reminder by vm.weightReminder.collectAsStateWithLifecycle()
    val autoAdvance by vm.autoAdvance.collectAsStateWithLifecycle()
    val rest by vm.restSeconds.collectAsStateWithLifecycle()
    val getReady by vm.emomGetReady.collectAsStateWithLifecycle()
    val sound by vm.timerSound.collectAsStateWithLifecycle()
    val records by vm.celebrateRecords.collectAsStateWithLifecycle()
    val finish by vm.celebrateFinish.collectAsStateWithLifecycle()
    val health by vm.health.collectAsStateWithLifecycle()
    val available by updates.available.collectAsStateWithLifecycle()
    val logging by LocalContext.current.container.diagnosticsLog.on.collectAsStateWithLifecycle()
    var weighing by rememberSaveable { mutableStateOf(false) }

    @Composable
    fun page(p: SettingsPage, text: String, error: Boolean = false) =
        SettingsLink(p.title, text, p.tag, onClick = { vm.discardEdits(); onOpen(p) }, icon = p.icon, error = error)

    SettingsScaffold("Settings", onBack, vm.messages, tag = "settings") {
        SettingsGroup("Training") {
            page(SettingsPage.Workout, SettingsSummary.workout(reminder, autoAdvance))
            page(SettingsPage.Timers, SettingsSummary.timers(rest, getReady, sound.label))
            page(SettingsPage.Celebrations, SettingsSummary.celebrations(records, finish))
        }
        SettingsGroup("Body and health") {
            SettingsLink(
                "Body weight",
                SettingsSummary.bodyweight(state.savedBodyweight, state.bodyweightDate),
                "settings_bodyweight",
                onClick = { vm.discardEdits(); weighing = true },
                icon = Icons.Outlined.MonitorWeight,
                opensPage = false,
            )
            page(SettingsPage.Health, SettingsSummary.health(health.writes, health.weight, health.activities))
        }
        SettingsGroup("Workout Tracker") {
            if (state.savedUrl.isEmpty()) page(SettingsPage.Server, "Not used: everything is on this phone")
            else page(SettingsPage.Server, SettingsSummary.sync(data.sync, data.waiting), error = data.sync.lastResult is SyncResult.Failed && !data.sync.running)
            page(SettingsPage.Transfer, "Your workouts as a CSV file")
            page(SettingsPage.Diagnostics, if (logging) "On" else "Off")
            page(SettingsPage.App, SettingsSummary.app(updates.current, available?.versionName))
        }
    }
    if (weighing) BodyweightDialog(state, vm::onBodyweightChange, onSave = { if (vm.saveBodyweight()) weighing = false }, onDismiss = { weighing = false })
}

@Composable
private fun BodyweightDialog(state: SettingsState, onChange: (String) -> Unit, onSave: () -> Unit, onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    // All of it selected, so typing replaces the old weight.
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(state.bodyweightInput, TextRange(0, state.bodyweightInput.length)))
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Body weight") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = field,
                    onValueChange = { field = it; if (it.text != state.bodyweightInput) onChange(it.text) },
                    label = { Text("kg") },
                    singleLine = true,
                    isError = state.bodyweightError != null,
                    supportingText = state.bodyweightError?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onSave() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("bodyweight"),
                )
                Text(
                    "Fills the body weight of bodyweight exercises. A later one from " + (if (state.savedUrl.isEmpty()) "" else "the server, or from ") +
                        "a scale through Health Connect, replaces it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onSave, modifier = Modifier.testTag("save_bodyweight")) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
