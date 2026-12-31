package dev.johboh.workouttracker.ui.settings

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.johboh.workouttracker.alerts.Chime
import dev.johboh.workouttracker.alerts.ExactTimers
import dev.johboh.workouttracker.alerts.exactTimersAllowed
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.library.LocalLibrary
import dev.johboh.workouttracker.data.sync.SyncResult
import dev.johboh.workouttracker.ui.transfer.TransferText
import dev.johboh.workouttracker.data.update.GitHubReleases
import dev.johboh.workouttracker.ui.common.Formats
import dev.johboh.workouttracker.ui.common.Values
import dev.johboh.workouttracker.ui.common.hasServer
import dev.johboh.workouttracker.ui.transfer.TransferPage
import dev.johboh.workouttracker.ui.update.UpdatesGroup
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** One page of the settings. */
@Composable
fun SettingsPageScreen(page: SettingsPage, vm: SettingsViewModel, onBack: () -> Unit, onOpenSyncStatus: () -> Unit, onImport: (Uri) -> Unit) =
    SettingsScaffold(page.title, onBack, vm.messages, tag = "${page.tag}_page") {
        when (page) {
            SettingsPage.Workout -> WorkoutPage(vm)
            SettingsPage.Timers -> TimersPage(vm)
            SettingsPage.Celebrations -> CelebrationsPage(vm)
            SettingsPage.Health -> HealthConnectPage(vm.health.value)
            SettingsPage.Server -> ServerPage(vm, onOpenSyncStatus)
            SettingsPage.Transfer -> TransferPage(vm::say, onImport)
            SettingsPage.Diagnostics -> DiagnosticsPage(vm)
            SettingsPage.App -> AppPage()
        }
    }

@Composable
private fun WorkoutPage(vm: SettingsViewModel) {
    val reminder by vm.weightReminder.collectAsStateWithLifecycle()
    val autoAdvance by vm.autoAdvance.collectAsStateWithLifecycle()
    val liveBody by vm.liveBody.collectAsStateWithLifecycle()
    val showRecovering by vm.showRecovering.collectAsStateWithLifecycle()
    var picking by rememberSaveable { mutableStateOf(false) }
    SettingsGroup(null) {
        SettingsLink("Weight increase reminder", weightReminderText(reminder), "weight_reminder", onClick = { picking = true }, opensPage = false)
        SettingsSwitch(
            "Next round automatically",
            "A circuit moves to the next round when every exercise of the round is done.",
            autoAdvance, vm::setAutoAdvance, "auto_advance",
        )
        SettingsSwitch(
            "Body figure follows ticked sets",
            (if (liveBody) "The figure shows the muscles of the sets done so far." else "The figure shows what the whole workout works.") +
                " The numbers always count the sets done so far.",
            liveBody, vm::setLiveBody, "live_body",
        )
        SettingsSwitch(
            "Show recovering muscles",
            "In a workout, and when you add exercises to it: a line at an exercise when you trained one of its main muscles in the last 2 days.",
            showRecovering, vm::setShowRecovering, "show_recovering",
        )
    }
    if (picking) WeightReminderDialog(reminder, onPick = { vm.setWeightReminder(it); picking = false }, onDismiss = { picking = false })
}

@Composable
private fun TimersPage(vm: SettingsViewModel) {
    val tones = LocalContext.current.container.tones
    val rest by vm.restSeconds.collectAsStateWithLifecycle()
    val largeRestTimer by vm.largeRestTimer.collectAsStateWithLifecycle()
    val restSound by vm.restSound.collectAsStateWithLifecycle()
    val holdSound by vm.holdSound.collectAsStateWithLifecycle()
    val getReady by vm.emomGetReady.collectAsStateWithLifecycle()
    val emomSound by vm.emomSound.collectAsStateWithLifecycle()
    val timerSound by vm.timerSound.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val playing = remember { arrayOfNulls<Job>(1) }
    var picking by rememberSaveable { mutableStateOf(false) }
    if (!exactTimersAllowed()) {
        val context = LocalContext.current
        SettingsGroup(null) {
            SettingsLink(
                "Let the timers sound on time",
                "When the screen is off, Android can hold back the sound. Allow alarms and reminders, and you hear it on the second.",
                "exact_timers", onClick = { ExactTimers.open(context) }, opensPage = false,
            )
        }
    }
    fun preview(style: Chime.Style) {
        playing[0]?.cancel()
        playing[0] = scope.launch { tones.preview(style) }
    }
    SettingsGroup("Rest") {
        SettingsValue(
            "Rest timer",
            (if (rest == 0) "Off." else "${Values.duration(rest)} after each set.") + " An exercise can have its own, from its menu in a workout.",
            "rest_seconds",
        ) {
            TextButton(onClick = { vm.stepRest(-15) }, enabled = rest > 0, modifier = Modifier.testTag("rest_down")) { Text("−15 s") }
            TextButton(onClick = { vm.stepRest(15) }, enabled = rest < 600, modifier = Modifier.testTag("rest_up")) { Text("+15 s") }
        }
        SettingsSwitch("Large rest timer", "The countdown in big digits, readable from across the room.", largeRestTimer, vm::setLargeRestTimer, "large_rest_timer")
        SettingsSwitch(
            "Sound when rest is over",
            "Also the speaker on the rest timer. Off, it only vibrates.",
            restSound, vm::setRestSound, "rest_sound_setting",
        )
    }
    SettingsGroup("Timed exercises") {
        SettingsSwitch(
            "Sounds while you hold",
            "For a plank, a hang or a stretch: when to start, half way and when the time is up. Also the speaker on that timer. Off, it only vibrates.",
            holdSound, vm::setHoldSound, "hold_sound_setting",
        )
    }
    SettingsGroup("EMOM") {
        SettingsValue(
            "Get-ready",
            if (getReady == 0) "Off: the first minute starts on Start." else "$getReady s before the first minute.",
            "emom_get_ready",
        ) {
            TextButton(onClick = { vm.stepEmomGetReady(-5) }, enabled = getReady > 0, modifier = Modifier.testTag("emom_get_ready_down")) { Text("−5 s") }
            TextButton(onClick = { vm.stepEmomGetReady(5) }, enabled = getReady < 60, modifier = Modifier.testTag("emom_get_ready_up")) { Text("+5 s") }
        }
        SettingsSwitch(
            "EMOM sounds",
            "Also the speaker on the EMOM timer. Off, it only vibrates.",
            emomSound, vm::setEmomSound, "emom_sound_setting",
        )
    }
    SettingsGroup("Sound") {
        SettingsLink(
            "Timer sound", "${timerSound.label}: for the rest timer, timed exercises and EMOMs.", "timer_sound",
            onClick = { picking = true }, opensPage = false,
        )
    }
    if (picking) {
        TimerSoundDialog(
            selected = timerSound,
            onPick = { vm.setTimerSound(it); preview(it) },
            onPlay = { preview(it) },
            onDismiss = { playing[0]?.cancel(); picking = false },
        )
    }
}

@Composable
private fun CelebrationsPage(vm: SettingsViewModel) {
    val records by vm.celebrateRecords.collectAsStateWithLifecycle()
    val finish by vm.celebrateFinish.collectAsStateWithLifecycle()
    SettingsGroup(null) {
        SettingsSwitch(
            "Personal records",
            "A burst of 🎉 when a set you tick is a personal record, a first time included.",
            records, vm::setCelebrateRecords, "celebrate_records",
        )
        SettingsSwitch(
            "Finishing a workout",
            "A bigger burst when you finish a workout. Not when editing a logged one.",
            finish, vm::setCelebrateFinish, "celebrate_finish",
        )
    }
}

@Composable
private fun ServerPage(vm: SettingsViewModel, onOpenSyncStatus: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val data by vm.data.collectAsStateWithLifecycle()
    val withLocalNetwork = rememberWithLocalNetwork()
    var leaving by rememberSaveable { mutableStateOf(false) }
    val connected = state.savedUrl.isNotEmpty()
    if (connected) SettingsGroup("Sync") {
        (data.sync.lastResult as? SyncResult.Failed)?.let { SettingsNote("The last sync failed: ${it.message}", error = true) }
        if (data.sync.lastResult == SyncResult.Offline) {
            SettingsNote("The server was not reached on the last try. Your changes wait here until it can be.")
        }
        SettingsLink(
            "Sync status",
            SettingsSummary.sync(data.sync.copy(lastResult = null), 0) + " · " + (SettingsSummary.waiting(data.waiting) ?: "nothing waiting"),
            "open_sync_status",
            onOpenSyncStatus,
        )
        OutlinedButton(
            onClick = { withLocalNetwork(state.savedUrl, vm::syncNow) },
            enabled = !data.sync.running,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp).testTag("sync_now"),
        ) { Text(if (data.sync.running) "Syncing…" else "Sync now") }
    }
    SettingsGroup("On this phone") {
        SettingsNote("${TransferText.n(data.exercises, "exercise")} in the library", Modifier.testTag("exercise_count"))
        SettingsNote("${TransferText.n(data.workouts, "workout")} in the history", Modifier.testTag("workout_count"))
        if (!connected) {
            SettingsNote(
                "If backup is turned on in Android's settings, it keeps a copy of your workouts, and they move along to a new phone. " +
                    "You can also save them as a file, under Import and export.",
            )
        }
    }
    SettingsGroup("Server") {
        if (!connected) {
            SettingsNote(
                "The app works without a server. Your own Workout Tracker server adds a copy of your workouts, a web page to see and edit them, " +
                    "exercise videos, suggestions of what to train, and a chat about your training.",
                Modifier.testTag("server_why"),
            )
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            OutlinedTextField(
                value = state.urlInput,
                onValueChange = vm::onUrlChange,
                label = { Text("Server address") },
                singleLine = true,
                isError = state.error != null,
                supportingText = { Text(state.error ?: "Your own Workout Tracker server, such as https://workouts.example.com") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth().testTag("server_url"),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { withLocalNetwork(state.urlInput, vm::save) },
                    enabled = state.urlInput.trim() != state.savedUrl && !state.checking,
                    modifier = Modifier.testTag("save_server_url"),
                ) { Text(if (state.checking) "Checking…" else "Save") }
                if (connected) TextButton(onClick = { leaving = true }, modifier = Modifier.testTag("leave_server")) { Text("Stop using the server") }
            }
        }
        if (!connected) WebLink("How to set up a server", GitHubReleases.SERVER_PROJECT, "server_setup")
    }
    state.others?.let { o ->
        AlertDialog(
            onDismissRequest = { vm.combine(false) },
            title = { Text("Combine the workouts?") },
            text = {
                Text(
                    "This server already has ${TransferText.n(o.there, "workout")}, and this phone has ${TransferText.n(o.here, "workout")} that the server does not have. " +
                        "If you connect, both will have all of them. This cannot be undone in one go: you would have to delete workouts one by one.",
                )
            },
            confirmButton = { TextButton(onClick = { vm.combine(true) }, modifier = Modifier.testTag("confirm_combine")) { Text("Connect") } },
            dismissButton = { TextButton(onClick = { vm.combine(false) }) { Text("Cancel") } },
        )
    }
    if (leaving) {
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text("Stop using the server?") },
            text = {
                Text(
                    "Your workouts, history and exercises stay on this phone, and nothing is deleted on the server. " +
                        when (data.waiting) {
                            0 -> ""
                            1 -> "One change has not been sent to it yet. "
                            else -> "${data.waiting} changes have not been sent to it yet. "
                        } + "You can connect to it again later.",
                )
            },
            confirmButton = { TextButton(onClick = { leaving = false; vm.leaveServer() }, modifier = Modifier.testTag("confirm_leave_server")) { Text("Stop using it") } },
            dismissButton = { TextButton(onClick = { leaving = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AppPage() {
    val container = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val source by container.settings.updateSource.collectAsStateWithLifecycle(null)
    val checkOnOpen by container.settings.updateCheck.collectAsStateWithLifecycle(true)
    UpdatesGroup(
        container.updates,
        source,
        onSource = { picked ->
            scope.launch {
                container.settings.setUpdateSource(picked)
                container.updates.sourceChanged()
            }
        },
        checkOnOpen,
        onCheckOnOpen = { on -> scope.launch { container.settings.setUpdateCheck(on) } },
    )
    if (!hasServer()) ExercisesGroup(container.library)
    SettingsGroup("On GitHub") {
        WebLink("Workout Tracker app", GitHubReleases.PROJECT, "github_app")
        WebLink("Workout Tracker server", GitHubReleases.SERVER_PROJECT, "github_server")
    }
    SettingsGroup("Privacy") {
        SettingsNote("The app has no account, no ads and no analytics.")
        WebLink("Privacy policy", GitHubReleases.PRIVACY, "privacy_policy")
    }
    SettingsGroup("Licences") {
        SettingsNote(
            "Workout Tracker is free software under the GNU Affero General Public License 3.0, without any warranty. " +
                "The source code, the licence and the list of parts made by others (most under the Apache License 2.0) are on GitHub.",
            Modifier.testTag("licence_app"),
        )
        SettingsNote(
            "Body figures: react-muscle-highlighter, MIT License, Copyright (c) 2024 My Muscle Contributors.",
            Modifier.testTag("licence_body_figures"),
        )
    }
}

/** Newer exercises, for the app without a server: with one they come from there. */
@Composable
private fun ExercisesGroup(library: LocalLibrary) {
    val container = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val count by remember { container.exercises.observeCount() }.collectAsStateWithLifecycle(0)
    val lookedAt by library.lookedAt.collectAsStateWithLifecycle(null)
    var looking by remember { mutableStateOf(false) }
    var result by rememberSaveable { mutableStateOf<String?>(null) }
    SettingsGroup("Exercises") {
        SettingsNote(
            result ?: ("$count exercises on this phone. The app looks for new ones on GitHub once a week" +
                (lookedAt?.let { ", last ${Formats.whenShort(it)}." } ?: ".")),
            Modifier.testTag("exercises_text"),
        )
        OutlinedButton(
            onClick = {
                looking = true
                scope.launch {
                    result = library.look().text()
                    looking = false
                }
            },
            enabled = !looking,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp).testTag("update_exercises"),
        ) { Text(if (looking) "Looking…" else "Update exercises") }
    }
}

private fun LocalLibrary.Look.text(): String = when (this) {
    is LocalLibrary.Look.Updated -> when (added) {
        0 -> "The exercises are updated."
        1 -> "The exercises are updated, and there is one new."
        else -> "The exercises are updated, and there are $added new ones."
    }
    LocalLibrary.Look.UpToDate -> "You have the newest exercises."
    LocalLibrary.Look.Offline -> "GitHub can't be reached. Check the connection and try again."
    is LocalLibrary.Look.Failed -> message
}

@Composable
private fun WebLink(title: String, url: String, tag: String) {
    val uriHandler = LocalUriHandler.current
    SettingsLink(title, url.removePrefix("https://"), tag, onClick = {
        try {
            uriHandler.openUri(url)
        } catch (_: IllegalArgumentException) {
            // No browser: the address is there to read.
        }
    })
}

/** The timer sound picker: every style, softest first, each with ▶; picking one plays it too. */
@Composable
private fun TimerSoundDialog(
    selected: Chime.Style,
    onPick: (Chime.Style) -> Unit,
    onPlay: (Chime.Style) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("timer_sound_dialog"),
        title = { Text("Timer sound") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "When rest is over, and an EMOM's cues. Softest first; it plays at the alarm volume.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                Chime.Style.entries.forEach { style ->
                    Row(
                        Modifier.fillMaxWidth()
                            .selectable(selected = style == selected, role = Role.RadioButton) { onPick(style) }
                            .testTag("timer_sound_${style.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = style == selected, onClick = null)
                        Column(Modifier.weight(1f).padding(start = 12.dp, top = 6.dp, bottom = 6.dp)) {
                            Text(style.label)
                            Text(style.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { onPlay(style) }, modifier = Modifier.testTag("timer_sound_play_${style.id}")) {
                            Icon(Icons.Filled.PlayArrow, "Play ${style.label}")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("timer_sound_done")) { Text("Done") } },
    )
}
