package dev.johboh.workouttracker.ui.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.johboh.workouttracker.BuildConfig
import dev.johboh.workouttracker.data.update.ReleaseNote
import dev.johboh.workouttracker.data.update.UpdateController
import dev.johboh.workouttracker.data.update.UpdateSource
import dev.johboh.workouttracker.ui.common.hasServer
import dev.johboh.workouttracker.ui.settings.SettingsGroup
import dev.johboh.workouttracker.ui.settings.SettingsNote
import dev.johboh.workouttracker.ui.settings.SettingsSwitch

/** "Workout Tracker x is available": Update or Later. Shown over any screen. */
@Composable
fun UpdateDialog(u: UpdateController) {
    val prompt by u.prompt.collectAsStateWithLifecycle()
    val status by u.status.collectAsStateWithLifecycle()
    val progress by u.progress.collectAsStateWithLifecycle()
    val r = prompt ?: return
    val downloading = progress != null
    AlertDialog(
        onDismissRequest = { u.dismiss() },
        modifier = Modifier.testTag("update_dialog"),
        title = { Text("Update available") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Workout Tracker ${r.versionName} is available. You have ${u.current}.")
                if (r.isBeta) Text("This is a beta, with changes that are not released yet. You can't go back to an older version.")
                if (r.changes.isNotEmpty()) WhatsNew(r.changes)
                Text(
                    "The app closes to update; a workout in progress is kept.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
                status?.takeIf { downloading || !it.startsWith("Version ") }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = { u.install() }, enabled = !downloading, modifier = Modifier.testTag("update_install")) { Text("Update") }
        },
        dismissButton = {
            if (!downloading) TextButton(onClick = { u.dismiss() }, modifier = Modifier.testTag("update_later")) { Text("Later") }
        },
    )
}

/** What changed since the installed version: one line each, newest first, the first few. */
@Composable
private fun WhatsNew(changes: List<ReleaseNote>) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.testTag("update_changes")) {
        Text("What's new", style = MaterialTheme.typography.titleSmall)
        changes.take(WHATS_NEW_SHOWN).forEach { c ->
            Row {
                Text("•  ", style = MaterialTheme.typography.bodyMedium)
                Text(c.note, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (changes.size > WHATS_NEW_SHOWN) {
            Text(
                "and ${changes.size - WHATS_NEW_SHOWN} more",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private const val WHATS_NEW_SHOWN = 8

/** Settings → About and updates: the version, where updates come from, Check for updates, and Update when there is one. */
@Composable
fun UpdatesGroup(
    u: UpdateController,
    source: UpdateSource?,
    onSource: (UpdateSource) -> Unit,
    checkOnOpen: Boolean,
    onCheckOnOpen: (Boolean) -> Unit,
) = SettingsGroup(if (BuildConfig.UPDATES_ITSELF) "Updates" else "Version") {
    val available by u.available.collectAsStateWithLifecycle()
    val status by u.status.collectAsStateWithLifecycle()
    val progress by u.progress.collectAsStateWithLifecycle()
    val checking by u.checking.collectAsStateWithLifecycle()
    Text(
        "Workout Tracker ${u.current}".trim(),
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).testTag("app_version"),
    )
    if (!u.supported) {
        SettingsNote(if (BuildConfig.UPDATES_ITSELF) "Only the release app updates itself." else "Google Play updates the app.")
        return@SettingsGroup
    }
    SettingsNote("Get updates from")
    val server = hasServer()
    UpdateSource.entries.filter { it != UpdateSource.Server || server || source == it }.forEach { s ->
        Row(
            Modifier.fillMaxWidth()
                .selectable(selected = s == source, enabled = progress == null, role = Role.RadioButton) { if (s != source) onSource(s) }
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("update_source_${s.id}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = s == source, onClick = null, enabled = progress == null)
            Column(Modifier.padding(start = 12.dp)) {
                Text(s.label)
                Text(s.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    status?.let { SettingsNote(it, Modifier.testTag("update_status")) }
    progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) }
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { u.checkNow() }, enabled = !checking && progress == null, modifier = Modifier.testTag("update_check")) {
            Text("Check for updates")
        }
        if (available != null) {
            Button(onClick = { u.showPrompt() }, enabled = progress == null) { Text("Update") }
        }
    }
    SettingsSwitch(
        "Check when the app opens",
        "At most once an hour, and not during a workout. Off: only with the button above.",
        checkOnOpen, onCheckOnOpen, "update_check_on_open",
    )
    SettingsNote("Updating keeps your data.")
}
