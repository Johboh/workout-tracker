package dev.johboh.workouttracker.ui.templates

import dev.johboh.workouttracker.ui.blocks.LastTimeDialog
import androidx.compose.material3.Switch
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import dev.johboh.workouttracker.ui.blocks.TextInputDialog
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import kotlinx.coroutines.flow.first
import dev.johboh.workouttracker.ui.workout.SwapSheet
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.ui.blocks.BlockActions
import dev.johboh.workouttracker.ui.blocks.EditDialogs
import dev.johboh.workouttracker.ui.blocks.MenuSheet
import dev.johboh.workouttracker.ui.blocks.PickFor
import dev.johboh.workouttracker.ui.blocks.Sheet
import dev.johboh.workouttracker.ui.blocks.blockItems
import dev.johboh.workouttracker.ui.common.NumberPad
import dev.johboh.workouttracker.ui.common.howLogged
import dev.johboh.workouttracker.ui.common.plateHint
import dev.johboh.workouttracker.ui.common.Values

/**
 * Creates or edits a saved workout. Back with changes asks "Keep editing / Discard changes".
 * [pickedNames] delivers the picker's result; [consumePicked] clears it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplateEditorScreen(
    templateId: String?,
    pickedNames: List<String>?,
    consumePicked: () -> Unit,
    onPick: (dev.johboh.workouttracker.ui.blocks.PickerArgs) -> Unit,
    onInfo: (String) -> Unit,
    onSaved: (String) -> Unit,
    onSavedCopy: (String) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val vm: TemplateEditorViewModel = viewModel {
        val c = context.container
        TemplateEditorViewModel(templateId, c.templates, c.exercises, c.lastTime, c.syncScheduler, createSavedStateHandle(), c.swaps::suggest) { c.hasServer.value == true }
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val swapState by vm.swap.state.collectAsStateWithLifecycle()
    val baseUrl by produceState<String?>(null) { value = context.container.settings.serverUrl.first() }
    val snackbar = remember { SnackbarHostState() }
    var confirmDiscard by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var askCopyName by remember { mutableStateOf(false) }

    LaunchedEffect(pickedNames) {
        if (pickedNames != null) {
            vm.onPicked(pickedNames)
            consumePicked()
        }
    }
    LaunchedEffect(state.pick) { state.pick?.let { vm.pickOpened(); onPick(dev.johboh.workouttracker.ui.blocks.PickerArgs.of(it, state.session, skipRecent = false)) } }
    LaunchedEffect(state.info) { state.info?.let { vm.infoOpened(); onInfo(it) } }
    LaunchedEffect(state.savedId) { state.savedId?.let(onSaved) }
    LaunchedEffect(state.copiedId) { state.copiedId?.let(onSavedCopy) }
    LaunchedEffect(state.undo) {
        val d = state.undo ?: return@LaunchedEffect
        val r = snackbar.showSnackbar("Set deleted", actionLabel = "Undo", duration = SnackbarDuration.Short)
        if (r == SnackbarResult.ActionPerformed) vm.undoDelete() else vm.undoShown()
        d.hashCode()
    }

    val tryClose = {
        when {
            state.target != null -> vm.closePad()
            state.changed -> confirmDiscard = true
            else -> onClose()
        }
    }
    BackHandler(onBack = tryClose)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (state.isNew) "New workout" else "Edit workout") },
                navigationIcon = { IconButton(onClick = tryClose, modifier = Modifier.testTag("editor_close")) { Icon(Icons.Filled.Close, "Close") } },
                actions = {
                    TextButton(onClick = vm::save, enabled = !state.loading, modifier = Modifier.testTag("save_template")) { Text("Save") }
                    if (!state.isNew && !state.notFound) {
                        Box {
                            IconButton(onClick = { menu = true }, enabled = !state.loading, modifier = Modifier.testTag("editor_menu")) {
                                Icon(Icons.Outlined.MoreVert, "More")
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Save as copy") },
                                    modifier = Modifier.testTag("save_copy"),
                                    onClick = { menu = false; vm.closePad(); askCopyName = true },
                                )
                            }
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (state.loading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        if (state.notFound) {
            Text("This workout no longer exists.", modifier = Modifier.padding(padding).padding(24.dp))
            return@Scaffold
        }
        val actions = remember(vm) {
            object : BlockActions {
                override fun onCell(setId: Long, field: Field) = vm.onCell(setId, field)
                override fun onSetMenu(setId: Long) = vm.openSheet(Sheet.SetMenu(setId))
                override fun onExerciseMenu(exerciseId: Long) = vm.openSheet(Sheet.ExerciseMenu(exerciseId))
                override fun onBlockMenu(blockId: Long) = vm.openSheet(Sheet.BlockMenu(blockId))
                override fun onAddSet(exerciseId: Long) = vm.edit { SessionOps.addSet(it, exerciseId) }
                override fun onAddWarmup(exerciseId: Long) = vm.edit { SessionOps.addWarmup(it, exerciseId) }
                override fun onSelectRound(blockId: Long, round: Int) = vm.edit { SessionOps.selectRound(it, blockId, round) }
                override fun onSelectInterval(blockId: Long, interval: Int) = vm.edit { SessionOps.selectInterval(it, blockId, interval) }
                override fun onAddRound(blockId: Long) = vm.edit { SessionOps.addRound(it, blockId) }
                override fun onCopyToRounds(setId: Long, after: Boolean) = vm.edit { SessionOps.copyToRounds(it, setId, after) }
                override fun onInfo(exerciseName: String) = vm.info(exerciseName)
                override fun onSetup(exerciseId: Long, key: String, value: Int?) = vm.edit { SessionOps.setSetup(it, exerciseId, key, value) }
            }
        }
        val listState = rememberLazyListState()
        LaunchedEffect(state.target?.setId) {
            val setId = state.target?.setId ?: return@LaunchedEffect
            val block = state.session.blocks.indexOfFirst { b -> b.exercises.any { e -> e.sets.any { it.id == setId } } }
            if (block >= 0) {
                val item = block + 1
                if (listState.layoutInfo.visibleItemsInfo.none { it.index == item }) listState.animateScrollToItem(item)
            }
        }
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            LazyColumn(state = listState, modifier = Modifier.weight(1f).testTag("editor_list")) {
                item(key = "header") {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = state.session.name,
                            onValueChange = vm::rename,
                            label = { Text("Name") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                            modifier = Modifier.fillMaxWidth().testTag("template_name"),
                        )
                        OutlinedTextField(
                            value = state.note,
                            onValueChange = vm::setNote,
                            label = { Text("Note (optional)") },
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                            modifier = Modifier.fillMaxWidth().testTag("template_note"),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Fixed", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    if (state.fixed) "Doing this workout never changes it."
                                    else "Doing this workout carries what you did over into it, for next time.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = state.fixed, onCheckedChange = vm::setFixed, modifier = Modifier.testTag("template_fixed"))
                        }
                        if (state.errors.isNotEmpty()) {
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                                Column(Modifier.padding(12.dp).testTag("editor_errors")) {
                                    state.errors.forEach { Text(it, color = MaterialTheme.colorScheme.onErrorContainer) }
                                }
                            }
                        }
                    }
                }
                blockItems(state.session, live = false, target = state.target, actions = actions)
                item(key = "add") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.session.blocks.isEmpty()) {
                            Text(
                                "Add exercises one by one, or as a circuit or an EMOM.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AddButton("Exercise", "add_exercise") { vm.pick(PickFor.Exercises) }
                            AddButton("Circuit", "add_circuit") { vm.pick(PickFor.Circuit) }
                            AddButton("EMOM", "add_emom") { vm.pick(PickFor.Emom) }
                        }
                    }
                }
            }
            val t = state.target
            val b = state.buffer
            val how = howLogged()
            if (t != null && b != null) {
                val loc = SessionOps.locate(state.session, t.setId)
                NumberPad(
                    buffer = b,
                    title = loc?.let { "${Values.place(it)} · ${Values.label(t.field)}" } ?: "",
                    onKey = vm::onKey,
                    onNext = vm::onNext,
                    onDone = vm::closePad,
                    hint = plateHint(loc, b),
                    per = loc?.let { how[it.exercise.name]?.per(t.field) },
                )
            }
        }
    }

    state.sheet?.let { MenuSheet(state.session, it, vm, onDismiss = vm::dismissSheet) }
    swapState?.let { st ->
        SwapSheet(
            state = st,
            baseUrl = baseUrl,
            onPick = vm::swapTo,
            onShowOthers = vm.swap::showOthers,
            onRetry = vm.swap::retry,
            onInfo = vm::info,
            onDismiss = vm.swap::close,
        )
    }
    state.dialog?.let { EditDialogs(state.session, it, vm, onDismiss = vm::dismissDialog) }
    state.offer?.let { LastTimeDialog(it, onUse = { vm.answerOffer(true) }, onEmpty = { vm.answerOffer(false) }, onDismiss = vm::dismissOffer) }
    if (askCopyName) {
        TextInputDialog(
            title = "Save as copy",
            initial = TemplateEditorViewModel.copyName(state.session.name),
            message = "A new workout with these changes. ${state.session.name.ifBlank { "This one" }} stays as it was.",
            singleLine = true,
            onDismiss = { askCopyName = false },
            onSave = { name -> askCopyName = false; vm.saveAsCopy(name) },
        )
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard changes?") },
            text = { Text("Your changes to this workout will be lost.") },
            confirmButton = {
                TextButton(onClick = { confirmDiscard = false; onClose() }, modifier = Modifier.testTag("discard_changes")) { Text("Discard changes") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }, modifier = Modifier.testTag("keep_editing")) { Text("Keep editing") }
            },
        )
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.AddButton(label: String, tag: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        modifier = Modifier.weight(1f).testTag(tag),
    ) {
        Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
        Text(" $label", maxLines = 1)
    }
}
