package dev.johboh.workouttracker.ui.transfer

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.repo.HistoryRepo
import dev.johboh.workouttracker.data.sync.SyncScheduler
import dev.johboh.workouttracker.data.transfer.PastImportDto
import dev.johboh.workouttracker.data.transfer.TransferRepo
import dev.johboh.workouttracker.data.transfer.Transferred
import dev.johboh.workouttracker.ui.common.DayPickerDialog
import dev.johboh.workouttracker.ui.common.Formats
import dev.johboh.workouttracker.ui.settings.SettingsGroup
import dev.johboh.workouttracker.ui.settings.SettingsLink
import dev.johboh.workouttracker.ui.settings.SettingsNote
import dev.johboh.workouttracker.ui.settings.SettingsSwitch
import dev.johboh.workouttracker.ui.settings.SettingsValue
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [from] and [to] count only with [someDays]. [imports]: null until they are read. */
data class TransferState(
    val someDays: Boolean = false,
    val from: LocalDate,
    val to: LocalDate,
    val plain: Boolean = false,
    val exporting: Boolean = false,
    val exportError: String? = null,
    val imports: List<PastImportDto>? = null,
    val importsError: String? = null,
    val undoing: Boolean = false,
) {
    fun has(day: LocalDate): Boolean = !someDays || (day >= from && day <= to)
}

sealed interface TransferEvent {
    /** The exported file is in the cache as [name]: ask where to save it. */
    data class Save(val name: String) : TransferEvent
    data class Share(val name: String) : TransferEvent
    data class Say(val text: String) : TransferEvent
}

/** [dir]: where exported files wait to be saved or shared; the share sheet's apps may read it (res/xml/files.xml). */
class TransferViewModel(
    private val repo: TransferRepo,
    history: HistoryRepo,
    private val scheduler: SyncScheduler,
    private val dir: File,
    today: LocalDate = LocalDate.now(),
) : ViewModel() {
    private val _state = MutableStateFlow(TransferState(from = today.minusMonths(1), to = today))
    val state: StateFlow<TransferState> = _state

    /** How many workouts the export will have; null until known. */
    val count: StateFlow<Int?> = combine(history.observeWorkouts(), _state) { ws, s ->
        val zone = ZoneId.systemDefault()
        ws.count { s.has(Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate()) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _events = Channel<TransferEvent>(Channel.BUFFERED)
    val events: Flow<TransferEvent> = _events.receiveAsFlow()

    fun setSomeDays(on: Boolean) = _state.update { it.copy(someDays = on, exportError = null) }

    /** The other day follows when the range would be backwards. */
    fun setFrom(day: LocalDate) = _state.update { it.copy(from = day, to = maxOf(day, it.to), exportError = null) }

    fun setTo(day: LocalDate) = _state.update { it.copy(to = day, from = minOf(day, it.from), exportError = null) }

    fun setPlain(on: Boolean) = _state.update { it.copy(plain = on, exportError = null) }

    fun export(share: Boolean) {
        val s = _state.value
        if (s.exporting) return
        _state.update { it.copy(exporting = true, exportError = null) }
        viewModelScope.launch {
            val r = repo.export(s.from.takeIf { s.someDays }, s.to.takeIf { s.someDays }, s.plain)
            val error = when (r) {
                is Transferred.Failed -> r.message
                is Transferred.Ok -> try {
                    val name = "workouts-${LocalDateTime.now().format(STAMP)}.csv"
                    withContext(Dispatchers.IO) { keep(name, r.value.bytes) }
                    _events.send(if (share) TransferEvent.Share(name) else TransferEvent.Save(name))
                    if (r.value.missing > 0) _events.send(TransferEvent.Say("Not in the file: changes to ${TransferText.n(r.value.missing, "workout")}, which the server does not have yet"))
                    null
                } catch (e: IOException) {
                    "The file could not be written: ${e.message}"
                }
            }
            _state.update { it.copy(exporting = false, exportError = error) }
        }
    }

    private fun keep(name: String, bytes: ByteArray) {
        dir.mkdirs()
        // An app that got one may still be reading it, so only old ones go.
        val old = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        dir.listFiles()?.filter { it.lastModified() < old }?.forEach { it.delete() }
        File(dir, name).writeBytes(bytes)
    }

    fun file(name: String) = File(dir, name)

    fun say(text: String) { _events.trySend(TransferEvent.Say(text)) }

    fun loadImports() {
        viewModelScope.launch {
            when (val r = repo.imports()) {
                is Transferred.Ok -> _state.update { it.copy(imports = r.value, importsError = null) }
                is Transferred.Failed -> _state.update { it.copy(importsError = r.message) }
            }
        }
    }

    fun undo(i: PastImportDto) {
        if (_state.value.undoing) return
        _state.update { it.copy(undoing = true, importsError = null) }
        viewModelScope.launch {
            when (val r = repo.undo(i.id)) {
                is Transferred.Ok -> {
                    // Its workouts leave this phone with the next history, and the exercises it made.
                    scheduler.syncNow()
                    say("Undone: ${TransferText.n(r.value.workouts, "workout")} deleted")
                    _state.update { it.copy(undoing = false) }
                    loadImports()
                }
                is Transferred.Failed -> _state.update { it.copy(undoing = false, importsError = r.message) }
            }
        }
    }

    private companion object {
        val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    }
}

/** Settings → Import and export. [say]: a message at the bottom of the page. */
@Composable
fun TransferPage(say: (String) -> Unit, onImport: (Uri) -> Unit) {
    val context = LocalContext.current
    val vm: TransferViewModel = viewModel {
        val c = context.container
        TransferViewModel(c.transfer, c.history, c.syncScheduler, File(context.applicationContext.cacheDir, EXPORTS))
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val count by vm.count.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    // The file waiting for a place; kept if Android restarts the app behind the file picker.
    var saving by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    var undoing by remember { mutableStateOf<PastImportDto?>(null) }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val name = saving
        saving = null
        if (uri != null && name != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) { copyTo(context, vm.file(name), uri) }
                vm.say(if (ok) "Workouts saved" else "The file could not be saved. Try again.")
            }
        }
    }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) onImport(uri) }

    LaunchedEffect(vm) { vm.loadImports() }
    LaunchedEffect(vm) {
        vm.events.collect { e ->
            when (e) {
                is TransferEvent.Save -> { saving = e.name; save.launch(e.name) }
                is TransferEvent.Share -> share(context, vm.file(e.name))
                is TransferEvent.Say -> say(e.text)
            }
        }
    }

    SettingsGroup("Export") {
        SettingsNote("Saves your workouts as a CSV file with one line per set, to keep or to move to another app. Your saved workouts, and what you changed on exercises, are not in it.")
        SettingsSwitch("Only some days", if (state.someDays) "From the first day to the last." else "All workouts are exported.", state.someDays, vm::setSomeDays, "transfer_some_days")
        if (state.someDays) {
            SettingsLink("First day", day(state.from), "transfer_from", onClick = { picking = "from" }, opensPage = false)
            SettingsLink("Last day", day(state.to), "transfer_to", onClick = { picking = "to" }, opensPage = false)
        }
        SettingsSwitch("For another app", "Leaves out heart rate, bench notch and damper, which are our own columns.", state.plain, vm::setPlain, "transfer_plain")
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val enabled = !state.exporting && count != 0
            Button(onClick = { vm.export(share = false) }, enabled = enabled, modifier = Modifier.testTag("transfer_save")) { Text("Save file") }
            OutlinedButton(onClick = { vm.export(share = true) }, enabled = enabled, modifier = Modifier.testTag("transfer_share")) { Text("Share") }
            if (state.exporting) CircularProgressIndicator(Modifier.size(24.dp))
        }
        val error = state.exportError
        if (error != null) {
            SettingsNote(error, Modifier.testTag("transfer_export_error"), error = true)
        } else {
            count?.let { SettingsNote("${TransferText.n(it, "workout")}.", Modifier.testTag("transfer_count")) }
        }
    }

    SettingsGroup("Import") {
        SettingsNote("Choose a CSV file exported from StrengthLog or from here. You see what is in it before anything is saved, and workouts you already have are never changed.")
        Button(onClick = { choose.launch(CSV_TYPES) }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("transfer_choose")) { Text("Choose a file") }
    }

    if (!state.imports.isNullOrEmpty() || state.importsError != null) {
        SettingsGroup("Earlier imports") {
            // Not reaching the server is no error by itself; an undo that failed is.
            state.importsError?.let { SettingsNote(it, Modifier.testTag("transfer_imports_error"), error = state.imports != null) }
            state.imports.orEmpty().forEach { i ->
                val at = Formats.isoMs(i.createdAt)?.let { "${Formats.day(it)}, ${Formats.time(it)}" } ?: i.createdAt
                SettingsValue(at, listOfNotNull(TransferText.n(i.workouts, "workout"), i.filename).joinToString(" · "), "transfer_import_${i.id}") {
                    if (i.undoneAt != null) {
                        Text("Undone")
                    } else if (i.left > 0) {
                        TextButton(onClick = { undoing = i }, enabled = !state.undoing, modifier = Modifier.testTag("transfer_undo_${i.id}")) { Text("Undo") }
                    }
                }
            }
        }
    }

    picking?.let { which ->
        DayPickerDialog(
            title = if (which == "from") "First day" else "Last day",
            initial = if (which == "from") state.from else state.to,
            latest = LocalDate.now(),
            onDismiss = { picking = null },
            onPicked = { if (which == "from") vm.setFrom(it) else vm.setTo(it); picking = null },
        )
    }
    undoing?.let { i ->
        AlertDialog(
            onDismissRequest = { undoing = null },
            title = { Text("Undo this import?") },
            text = { Text(TransferText.undoQuestion(i)) },
            confirmButton = { TextButton(onClick = { undoing = null; vm.undo(i) }, modifier = Modifier.testTag("transfer_undo_yes")) { Text("Delete them") } },
            dismissButton = { TextButton(onClick = { undoing = null }) { Text("Cancel") } },
        )
    }
}

private fun day(d: LocalDate) = Formats.day(d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())

private fun copyTo(context: Context, file: File, to: Uri): Boolean = try {
    // "wt": a longer file that is replaced leaves nothing behind.
    context.contentResolver.openOutputStream(to, "wt")?.use { out -> file.inputStream().use { it.copyTo(out) } } != null
} catch (e: IOException) {
    false
} catch (e: SecurityException) {
    false
}

private fun share(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/csv")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The share sheet itself shows the file's name, so it needs to read it too.
    send.clipData = ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, null))
}

private const val EXPORTS = "exports"

/** What phones and apps call a CSV file; others are greyed out in the picker. */
private val CSV_TYPES = arrayOf("text/*", "application/csv", "application/vnd.ms-excel", "application/octet-stream")
