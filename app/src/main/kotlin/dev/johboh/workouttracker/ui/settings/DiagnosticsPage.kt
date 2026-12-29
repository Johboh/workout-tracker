package dev.johboh.workouttracker.ui.settings

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.diagnostics.LogExport
import dev.johboh.workouttracker.data.diagnostics.LogFile
import dev.johboh.workouttracker.ui.common.Formats
import dev.johboh.workouttracker.ui.transfer.EXPORTS
import dev.johboh.workouttracker.ui.transfer.copyTo
import dev.johboh.workouttracker.ui.transfer.share
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings → Diagnostics: turned on to find out why something goes wrong, and handed over from here. */
@Composable
internal fun DiagnosticsPage(vm: SettingsViewModel) {
    val context = LocalContext.current
    val container = context.container
    val log = container.diagnosticsLog
    val on by log.on.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val withLocalNetwork = rememberWithLocalNetwork()
    var working by remember { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    // The file waiting for a place; kept if Android restarts the app behind the file picker.
    var saving by rememberSaveable { mutableStateOf<String?>(null) }
    // It grows while this page is open.
    val info by produceState<LogFile.Info?>(null, on, working) {
        while (true) {
            value = log.info()
            delay(2_000)
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val name = saving
        saving = null
        if (uri != null && name != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { copyTo(context, File(File(context.cacheDir, EXPORTS), name), uri) }
            vm.say(if (ok) "Log saved" else "The file could not be saved. Try again.")
        }
    }

    fun work(block: suspend () -> Unit) {
        if (working) return
        working = true
        scope.launch { try { block() } finally { working = false } }
    }

    SettingsGroup(null) {
        SettingsSwitch(
            "Keep a diagnostics log",
            "Writes down what the app does, to find out why something went wrong. Turn it on before you try again.",
            on, { value -> scope.launch { log.setOn(value) } }, "diagnostics",
        )
        SettingsNote(
            "The log has what you do in the app, the names and numbers in your workouts, what Android does with the app, and every " +
                "message from a Concept2 monitor. It leaves out your comments and notes, your body weight, the chat, and the address of your server.",
        )
        SettingsNote("It stays on this phone until you save, share or send it.")
    }
    SettingsGroup("The log") {
        val now = info
        val has = (now?.bytes ?: 0) > 0
        SettingsNote(
            if (now == null) "" else if (!has) "Nothing is written down yet."
            else Formatter.formatShortFileSize(context, now.bytes) + (now.since?.let { ", from ${Formats.whenShort(it)}" } ?: "") +
                ". When it gets longer than 10 MB, the oldest part is deleted.",
            Modifier.testTag("diagnostics_info"),
        )
        FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = {
                    work {
                        val file = container.logExport.file()
                        if (file == null) vm.say(LogExport.NOTHING) else { saving = file.name; save.launch(file.name) }
                    }
                },
                enabled = has && !working, modifier = Modifier.testTag("diagnostics_save"),
            ) { Text("Save file") }
            OutlinedButton(
                onClick = { work { container.logExport.file()?.let { share(context, it, "application/zip") } ?: vm.say(LogExport.NOTHING) } },
                enabled = has && !working, modifier = Modifier.testTag("diagnostics_share"),
            ) { Text("Share") }
            if (state.savedUrl.isNotEmpty()) OutlinedButton(
                onClick = {
                    withLocalNetwork(state.savedUrl) {
                        work {
                            when (val r = container.logExport.send()) {
                                is LogExport.Sent.Ok -> vm.say("The log is on your server: ${r.name}")
                                is LogExport.Sent.Failed -> vm.say(r.message)
                            }
                        }
                    }
                },
                enabled = has && !working, modifier = Modifier.testTag("diagnostics_send"),
            ) { Text(if (working) "Working…" else "Send to your server") }
            TextButton(onClick = { deleting = true }, enabled = has && !working, modifier = Modifier.testTag("diagnostics_delete")) { Text("Delete") }
        }
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete the log?") },
            text = { Text("What is written down so far is deleted from this phone." + if (on) " The log goes on from here." else "") },
            confirmButton = {
                TextButton(onClick = { deleting = false; work { log.delete() } }, modifier = Modifier.testTag("diagnostics_delete_yes")) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}
