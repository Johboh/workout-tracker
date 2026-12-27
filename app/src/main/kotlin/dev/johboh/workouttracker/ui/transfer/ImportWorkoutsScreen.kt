package dev.johboh.workouttracker.ui.transfer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.transfer.ExerciseChoice
import dev.johboh.workouttracker.data.transfer.ImportDoneDto
import dev.johboh.workouttracker.data.transfer.ImportFile
import dev.johboh.workouttracker.data.transfer.ImportPlanDto
import dev.johboh.workouttracker.data.transfer.TransferRepo
import dev.johboh.workouttracker.data.transfer.Transferred
import dev.johboh.workouttracker.ui.common.Formats
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [error]: the file could not be read; [importError]: the import did not go through. */
data class ImportWorkoutsState(
    val error: String? = null,
    val plan: ImportPlanDto? = null,
    /** For each exercise the library does not have. */
    val choices: Map<String, ExerciseChoice> = emptyMap(),
    /** Also the workouts at the same time as one that is here. */
    val overlapping: Boolean = false,
    val importing: Boolean = false,
    val importError: String? = null,
    val done: ImportDoneDto? = null,
) {
    /** The exercises that need a choice now. */
    val unknown: List<ImportPlanDto.UnknownExercise> get() = plan?.unknown.orEmpty().filter { overlapping || !it.onlyInOverlapping }

    val count: Int get() = plan?.counts?.let { it.new + if (overlapping) it.overlap else 0 } ?: 0
}

/** With words for the user. */
class UnreadableFile(message: String) : IOException(message)

/** Reads the file, shows what the server would do with it, and has it done. [read] throws when the file is gone. */
class ImportWorkoutsViewModel(
    private val repo: TransferRepo,
    private val read: suspend () -> ImportFile,
    private val onImported: () -> Unit,
) : ViewModel() {
    private val _state = MutableStateFlow(ImportWorkoutsState())
    val state: StateFlow<ImportWorkoutsState> = _state

    private var file: ImportFile? = null

    init { load() }

    fun load() {
        _state.value = ImportWorkoutsState()
        viewModelScope.launch {
            val f = file ?: try {
                read().also { file = it }
            } catch (e: IOException) {
                return@launch failed((e as? UnreadableFile)?.message)
            } catch (e: SecurityException) {
                return@launch failed(null)
            }
            when (val r = repo.preview(f)) {
                is Transferred.Failed -> failed(r.message)
                is Transferred.Ok -> _state.update { it.copy(plan = r.value, choices = r.value.unknown.associate { u -> u.name to u.default.choice() }) }
            }
        }
    }

    private fun failed(message: String?) = _state.update { it.copy(error = message ?: "The file cannot be read. Go back and choose it again.") }

    fun choose(exercise: String, choice: ExerciseChoice) = _state.update { it.copy(choices = it.choices + (exercise to choice), importError = null) }

    fun setOverlapping(on: Boolean) = _state.update { it.copy(overlapping = on, importError = null) }

    fun import() {
        val s = _state.value
        val f = file ?: return
        if (s.importing || s.done != null || s.count == 0) return
        _state.update { it.copy(importing = true, importError = null) }
        viewModelScope.launch {
            when (val r = repo.import(f, s.choices.filterKeys { name -> s.unknown.any { it.name == name } }, s.overlapping)) {
                is Transferred.Failed -> _state.update { it.copy(importing = false, importError = r.message) }
                is Transferred.Ok -> {
                    onImported()
                    _state.update { it.copy(importing = false, done = r.value) }
                }
            }
        }
    }
}

/** What is in the file at [uri], before and after it is imported. [onPick]: the exercise picker, whose answer is [picked]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportWorkoutsScreen(uri: String, picked: List<String>?, consumePicked: () -> Unit, onPick: (title: String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val vm: ImportWorkoutsViewModel = viewModel {
        val c = context.container
        ImportWorkoutsViewModel(c.transfer, read = { withContext(Dispatchers.IO) { readFile(context, Uri.parse(uri)) } }, onImported = c.syncScheduler::syncNow)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    var pickingFor by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(picked) {
        val name = picked?.firstOrNull() ?: return@LaunchedEffect
        pickingFor?.let { vm.choose(it, ExerciseChoice.As(name)) }
        pickingFor = null
        consumePicked()
    }
    // Leaving would not stop the server, only hide what became of it.
    BackHandler(enabled = state.importing) {}

    val plan = state.plan
    val done = state.done
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (done == null) "Import workouts" else "Imported") },
                navigationIcon = { IconButton(onClick = onBack, enabled = !state.importing) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        bottomBar = {
            if (plan != null || done != null) {
                Surface(tonalElevation = 3.dp) {
                    Column(Modifier.navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.importError?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("import_error")) }
                        if (done != null) {
                            Button(onClick = onBack, modifier = Modifier.fillMaxWidth().testTag("import_close")) { Text("Done") }
                        } else {
                            Button(onClick = vm::import, enabled = state.count > 0 && !state.importing, modifier = Modifier.fillMaxWidth().testTag("import_do")) {
                                Text(if (state.importing) "Importing…" else if (state.count == 0) "Nothing to import" else "Import ${TransferText.n(state.count, "workout")}")
                            }
                        }
                    }
                }
            }
        },
    ) { padding ->
        val inside = Modifier.fillMaxSize().padding(padding).testTag("import_workouts")
        when {
            done != null -> Done(done, inside)
            state.error != null -> Column(Modifier.padding(padding).padding(24.dp)) {
                Text(state.error!!, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("import_unreadable"))
                TextButton(onClick = vm::load) { Text("Try again") }
            }
            plan == null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> Plan(state, plan, inside, onOverlapping = vm::setOverlapping, onChoose = { choosing = it })
        }
    }

    plan?.unknown?.firstOrNull { it.name == choosing }?.let { u ->
        ExerciseChoiceDialog(
            u,
            state.choices[u.name],
            onChoose = { vm.choose(u.name, it); choosing = null },
            onOther = { pickingFor = u.name; choosing = null; onPick("${u.name} is…") },
            onDismiss = { choosing = null },
        )
    }
}

@Composable
private fun Plan(state: ImportWorkoutsState, plan: ImportPlanDto, modifier: Modifier, onOverlapping: (Boolean) -> Unit, onChoose: (String) -> Unit) {
    val c = plan.counts
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val toggle = { key: String -> open = if (open == key) null else key }
    LazyColumn(modifier) {
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                plan.filename?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                Muted(TransferText.file(plan))
            }
        }
        if (plan.workouts > 0) {
            if (c.new > 0) {
                fold("new", TransferText.n(c.new, "new workout"), null, open, toggle, c.new, plan.new) { workout(it) }
            } else {
                item { ListItem(headlineContent = { Text("No new workouts") }) }
            }
        }
        if (state.unknown.isNotEmpty()) {
            item {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) {
                    Text(
                        "${TransferText.n(state.unknown.size, "exercise")} the library does not have",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.semantics { heading() },
                    )
                    Muted("Tap one to choose what it is here.")
                }
            }
            items(state.unknown, key = { "unknown ${it.name}" }) { u ->
                ListItem(
                    headlineContent = { Text(u.name) },
                    supportingContent = {
                        Column {
                            Text("${TransferText.n(u.sets, "set")} in ${TransferText.n(u.workouts, "workout")}")
                            Text(
                                when (val choice = state.choices[u.name]) {
                                    is ExerciseChoice.As -> "→ ${choice.name}"
                                    ExerciseChoice.Create -> "→ A new exercise of your own"
                                    else -> "Its sets are left out"
                                },
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                    modifier = Modifier.clickable(enabled = !state.importing) { onChoose(u.name) }.testTag("unknown_${u.name}"),
                )
            }
        }
        if (c.overlap > 0) {
            fold("overlap", "${TransferText.n(c.overlap, "workout")} at the same time as one you have", "Maybe the same, logged in two apps.", open, toggle, c.overlap, plan.overlap) { w ->
                workout(w) + (w.other?.let { "\nYou have: ${Formats.day(it.start)}, ${Formats.time(it.start)} · ${it.name}" } ?: "")
            }
            item {
                Row(
                    Modifier.fillMaxWidth().toggleable(state.overlapping, enabled = !state.importing, role = Role.Checkbox, onValueChange = onOverlapping)
                        .heightIn(min = 48.dp).padding(horizontal = 16.dp).testTag("import_overlapping"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Checkbox(checked = state.overlapping, onCheckedChange = null)
                    Text(if (c.overlap == 1) "Import it anyway" else "Import them anyway")
                }
            }
        }
        if (c.same > 0) item { ListItem(headlineContent = { Text("${TransferText.n(c.same, "workout")} already here") }, supportingContent = { Text("Nothing to do.") }) }
        if (c.different > 0) {
            fold("different", "${TransferText.n(c.different, "workout")} already here with other values", "Yours stay as they are.", open, toggle, c.different, plan.different) { workout(it) }
        }
        if (c.unreadable > 0 || c.unreadableLines > 0) {
            fold(
                "unreadable", "${TransferText.n(c.unreadable, "workout")} left out", "${TransferText.n(c.unreadableLines, "line")} in the file cannot be read.",
                open, toggle, c.unreadableLines, plan.unreadable, warn = true,
            ) { "Line ${it.line}: ${it.message}" }
        }
        if (plan.matched.isNotEmpty()) {
            fold("matched", "${TransferText.n(plan.matched.size, "exercise name")} spelled differently", "Matched to the library.", open, toggle, plan.matched.size, plan.matched) { "${it.name} → ${it.to}" }
        }
        items(plan.notes) { Muted(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
    }
}

private fun workout(w: ImportPlanDto.FileWorkout) = "${Formats.day(w.start)}, ${Formats.time(w.start)} · ${w.name} · ${TransferText.n(w.sets, "set")}"

/** A row that opens to its [list], of which the server sends the first 100 of [total]. */
private fun <T> LazyListScope.fold(
    key: String,
    title: String,
    text: String?,
    open: String?,
    toggle: (String) -> Unit,
    total: Int,
    list: List<T>,
    warn: Boolean = false,
    line: (T) -> String,
) {
    item {
        ListItem(
            headlineContent = { Text(title, color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) },
            supportingContent = text?.let { { Text(it) } },
            trailingContent = { Icon(if (open == key) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, if (open == key) "Hide" else "Show") },
            modifier = Modifier.clickable { toggle(key) }.testTag("import_$key"),
        )
    }
    if (open == key) {
        items(list) { Muted(line(it), Modifier.padding(start = 32.dp, end = 16.dp, top = 4.dp, bottom = 4.dp)) }
        if (total > list.size) item { Muted("and ${total - list.size} more", Modifier.padding(start = 32.dp, end = 16.dp, top = 4.dp, bottom = 4.dp)) }
    }
}

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)

@Composable
private fun Done(d: ImportDoneDto, modifier: Modifier) = Column(modifier.verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val c = LocalContext.current.container
    val server by c.settings.hasServer.collectAsStateWithLifecycle(true)
    Text("${TransferText.n(d.workouts, "workout")} with ${TransferText.n(d.sets, "set")}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.testTag("import_done"))
    if (d.skippedSets > 0) Text("${TransferText.n(d.skippedSets, "set")} left out, as you chose.")
    if (d.createdExercises.isNotEmpty()) {
        Text("New exercises of your own: ${d.createdExercises.joinToString()}. " +
            if (server) "Give them muscles and equipment in the library on the web page." else "Open one in a workout and tap Edit to give it muscles and equipment.")
    }
    Muted("They show in the history as from an external app. You can undo the import under Settings → Import and export.")
}

@Composable
private fun ExerciseChoiceDialog(
    u: ImportPlanDto.UnknownExercise,
    now: ExerciseChoice?,
    onChoose: (ExerciseChoice) -> Unit,
    onOther: () -> Unit,
    onDismiss: () -> Unit,
) {
    // One picked from the whole library is shown with the suggestions.
    val names = (listOfNotNull((now as? ExerciseChoice.As)?.name) + u.suggestions).distinct()

    @Composable
    fun row(text: String, tag: String, selected: Boolean, onClick: () -> Unit) = Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick).heightIn(min = 48.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(text)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(u.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                names.forEach { row(it, "choice_$it", now == ExerciseChoice.As(it)) { onChoose(ExerciseChoice.As(it)) } }
                row("Another exercise…", "choice_other", false, onOther)
                if (u.canCreate) row("A new exercise of your own", "choice_create", now == ExerciseChoice.Create) { onChoose(ExerciseChoice.Create) }
                row("Leave its sets out", "choice_skip", now == ExerciseChoice.LeaveOut) { onChoose(ExerciseChoice.LeaveOut) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** The server's limit, so a wrong pick is not read into memory whole. */
private const val MAX_BYTES = 30_000_000

private fun readFile(context: Context, uri: Uri): ImportFile {
    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val part = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(part)
            if (n < 0) break
            out.write(part, 0, n)
            if (out.size() > MAX_BYTES) throw UnreadableFile("The file is too large (more than 30 MB).")
        }
        out.toByteArray()
    } ?: throw IOException("no file")
    return ImportFile(name, bytes)
}
