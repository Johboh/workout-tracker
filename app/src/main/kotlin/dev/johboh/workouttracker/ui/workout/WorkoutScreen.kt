package dev.johboh.workouttracker.ui.workout

import androidx.compose.runtime.produceState
import dev.johboh.workouttracker.domain.session.Swaps
import dev.johboh.workouttracker.domain.rower.Erg
import dev.johboh.workouttracker.ui.blocks.LastTimeDialog
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.johboh.workouttracker.alerts.AskForExactTimers
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.RestTimer
import dev.johboh.workouttracker.domain.model.SBlock
import dev.johboh.workouttracker.domain.model.HoldTimer
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.time.HoldMath
import dev.johboh.workouttracker.domain.stats.PrIndex
import dev.johboh.workouttracker.domain.model.SSet
import androidx.compose.material3.LocalContentColor
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.session.Unchecked
import dev.johboh.workouttracker.domain.session.Progression
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.time.EmomMath
import dev.johboh.workouttracker.domain.time.FinishTimes
import dev.johboh.workouttracker.domain.time.RestTimers
import dev.johboh.workouttracker.ui.blocks.BlockActions
import dev.johboh.workouttracker.ui.blocks.BlockExtras
import dev.johboh.workouttracker.ui.blocks.EditDialogs
import dev.johboh.workouttracker.ui.blocks.MenuSheet
import dev.johboh.workouttracker.ui.blocks.PickFor
import dev.johboh.workouttracker.ui.blocks.Sheet
import dev.johboh.workouttracker.ui.blocks.blockItems
import dev.johboh.workouttracker.ui.muscles.MusclesWorked
import dev.johboh.workouttracker.ui.muscles.RecoveringLine
import dev.johboh.workouttracker.domain.stats.Muscles
import dev.johboh.workouttracker.ui.common.Celebration
import dev.johboh.workouttracker.ui.common.DateTimePickerDialog
import dev.johboh.workouttracker.ui.common.Formats
import dev.johboh.workouttracker.ui.common.NumberPad
import dev.johboh.workouttracker.ui.common.howLogged
import dev.johboh.workouttracker.ui.common.plateHint
import dev.johboh.workouttracker.ui.common.Values
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The workout in progress. Leaving it is only by Finish or Discard; Back explains that. Values,
 * ticks and timers are stored as they change, so the screen comes back exactly after anything.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkoutScreen(
    pickedNames: List<String>?,
    consumePicked: () -> Unit,
    onPick: (dev.johboh.workouttracker.ui.blocks.PickerArgs) -> Unit,
    onInfo: (String) -> Unit,
    onFinish: () -> Unit,
    onHistory: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val vm: WorkoutViewModel = viewModel {
        val c = context.container
        WorkoutViewModel(c.sessions, c.exercises, c.history, c.templates, c.lastTime, c.settings, c.ticker, c.clock, createSavedStateHandle(), c.swaps::suggest, c.recovering) { c.hasServer.value == true }
    }
    val session by vm.session.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val restSound by vm.restSound.collectAsStateWithLifecycle()
    val holdSound by vm.holdSound.collectAsStateWithLifecycle()
    val emomSound by vm.emomSound.collectAsStateWithLifecycle()
    val recovering by vm.recovering.collectAsStateWithLifecycle()
    val weightReminder by vm.weightReminder.collectAsStateWithLifecycle()
    val now by vm.now.collectAsStateWithLifecycle()
    val liveBody by context.container.settings.liveBody.collectAsStateWithLifecycle(initialValue = true)
    val celebrate by context.container.settings.celebrateRecords.collectAsStateWithLifecycle(initialValue = true)
    val largeRest by context.container.settings.largeRestTimer.collectAsStateWithLifecycle(initialValue = false)
    var burst by remember { mutableIntStateOf(0) }
    val swapState by vm.swap.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var resolve by rememberSaveable { mutableStateOf(false) }
    val finish by rememberUpdatedState(onFinish)

    LaunchedEffect(pickedNames) {
        if (pickedNames != null) {
            vm.onPicked(pickedNames)
            consumePicked()
        }
    }
    LaunchedEffect(ui.pick) { ui.pick?.let { vm.pickOpened(); onPick(dev.johboh.workouttracker.ui.blocks.PickerArgs.of(it, vm.session.value, skipRecent = vm.session.value?.mode == dev.johboh.workouttracker.domain.model.SessionMode.Live)) } }
    LaunchedEffect(ui.info) { ui.info?.let { vm.infoOpened(); onInfo(it) } }
    LaunchedEffect(ui.history) { ui.history?.let { vm.historyOpened(); onHistory(it) } }
    LaunchedEffect(ui.undo) {
        ui.undo ?: return@LaunchedEffect
        val r = snackbar.showSnackbar("Set deleted", actionLabel = "Undo", duration = SnackbarDuration.Short)
        if (r == SnackbarResult.ActionPerformed) vm.undoDelete() else vm.undoShown()
    }
    NotificationPermission()

    BackHandler {
        when {
            ui.target != null -> vm.closePad()
            else -> scope.launch { snackbar.showSnackbar("Finish or discard the workout to leave") }
        }
    }

    val s = session
    // An EMOM that is running keeps the screen on.
    val emomRunning = s?.blocks?.any { b -> EmomMath.position(b, now)?.let { !it.finished && !it.paused } == true } == true
    // So does a held set (a plank on the floor, the phone beside it), from ▶ until it is logged.
    val keepOn = emomRunning || s?.hold != null
    // Those keep the screen on, so only the rest timer has to sound with the phone put away.
    AskForExactTimers(runs = s?.rest != null && !keepOn)
    val view = LocalView.current
    DisposableEffect(keepOn) {
        view.keepScreenOn = keepOn
        onDispose { view.keepScreenOn = false }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column(Modifier.clickable(enabled = s != null) { vm.openSettings() }.testTag("workout_title")) {
                        // A long name shrinks to fit before it is cut, in the middle: the end is "Day A".
                        Text(
                            s?.name.orEmpty().ifEmpty { "Workout" },
                            maxLines = 1,
                            overflow = TextOverflow.MiddleEllipsis,
                            autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = MaterialTheme.typography.titleLarge.fontSize),
                        )
                        if (s != null) {
                            val sub = when (val m = s.mode) {
                                SessionMode.Live -> liveSubtitle(s, now)
                                is SessionMode.Edit -> "${if (m.asNew) "New workout" else "Editing"} · ${Formats.day(m.originalStart)} ${Formats.timeRange(m.originalStart, m.originalEnd)}"
                            }
                            Text(
                                sub,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("workout_elapsed"),
                            )
                        }
                    }
                },
                actions = {
                    // While an EMOM is going it is the clock: no rest timer.
                    if (s?.mode == SessionMode.Live && !SessionOps.emomOn(s, now)) {
                        IconButton(onClick = vm::startRest, modifier = Modifier.testTag("start_rest")) { Icon(Icons.Outlined.Timer, "Start rest timer") }
                    }
                    Button(onClick = {
                        vm.closePad()
                        if (s != null && SessionOps.pendingCount(s) > 0) resolve = true else onFinish()
                    }, enabled = s != null, modifier = Modifier.testTag("finish_workout")) {
                        Text(if (s?.mode is SessionMode.Edit) "Save" else "Finish")
                    }
                    Box {
                        IconButton(onClick = { menu = true }, modifier = Modifier.testTag("workout_menu")) { Icon(Icons.Outlined.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Workout details") }, modifier = Modifier.testTag("workout_settings"), onClick = {
                                menu = false; vm.openSettings()
                            })
                            DropdownMenuItem(
                                text = { Text(if ((s?.mode as? SessionMode.Edit)?.asNew == false) "Discard changes" else "Discard workout") },
                                modifier = Modifier.testTag("discard_workout"),
                                onClick = { menu = false; vm.askDiscard() },
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (s == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        val live = s.mode == SessionMode.Live
        val actions = remember(vm) {
            object : BlockActions {
                override fun onCell(setId: Long, field: Field) = vm.onCell(setId, field)
                override fun onSetMenu(setId: Long) = vm.openSheet(Sheet.SetMenu(setId))
                override fun onExerciseMenu(exerciseId: Long) = vm.openSheet(Sheet.ExerciseMenu(exerciseId))
                override fun onBlockMenu(blockId: Long) = vm.openSheet(Sheet.BlockMenu(blockId))
                override fun onAddSet(exerciseId: Long) = vm.edit { SessionOps.addSet(it, exerciseId) }
                override fun onAddWarmup(exerciseId: Long) = vm.edit { SessionOps.addWarmup(it, exerciseId) }
                override fun onShowAllFields(exerciseId: Long) = vm.edit { SessionOps.showAllFields(it, exerciseId) }
                override fun onSelectRound(blockId: Long, round: Int) = vm.edit { SessionOps.selectRound(it, blockId, round) }
                override fun onSelectInterval(blockId: Long, interval: Int) = vm.edit { SessionOps.selectInterval(it, blockId, interval) }
                override fun onAddRound(blockId: Long) = vm.edit { SessionOps.addRound(it, blockId) }
                override fun onCopyToRounds(setId: Long, after: Boolean) = vm.edit { SessionOps.copyToRounds(it, setId, after) }
                override fun onInfo(exerciseName: String) = vm.info(exerciseName)
                override fun onSetup(exerciseId: Long, key: String, value: Int?) = vm.edit { SessionOps.setSetup(it, exerciseId, key, value) }
                override fun onTick(setId: Long) = vm.onTick(setId)
                override fun onFinishTap(setId: Long) = vm.tickAndFinish(setId) { finish() }
                override fun onStartHold(setId: Long) = vm.startHold(setId)
            }
        }
        val recordIds = remember(s, ui.records) { PrIndex.recordSets(s, ui.records, ticked = true) }
        val how = howLogged()
        // A set just ticked became a record: 🎉. Records found as the history loads, or ticked a
        // while ago (reopening the workout), are not celebrated again.
        var knownRecords by remember { mutableStateOf<Set<Long>?>(null) }
        LaunchedEffect(recordIds) {
            val known = knownRecords
            knownRecords = recordIds
            if (known == null || !celebrate || !live) return@LaunchedEffect
            val t = vm.now()
            val fresh = (recordIds - known).any { id -> s.sets.firstOrNull { it.id == id }?.checkedAt?.let { t - it in 0..5_000 } == true }
            if (fresh) burst++
        }
        val extras = BlockExtras(
            blockHeader = { b ->
                if (b.type == BlockType.Emom && live) EmomPanel(b, now, vm::startEmom, vm::pauseEmom, vm::resumeEmom, vm::stopEmom, emomSound) { vm.toggleEmomSound() }
            },
            exerciseFooter = { ex -> ui.lastTime[ex.name]?.takeIf { it.isNotEmpty() }?.let { LastTime(it, ex.fields) } },
            isRecord = { set -> set.id in recordIds },
            lastPending = s.sets.filter { !it.done }.take(2).toList().singleOrNull()?.id,
            holdable = if (!live) emptySet() else s.blocks.flatMap { b ->
                b.exercises.filter { HoldMath.canHold(b.type, it.fields) }.flatMap { e -> e.sets.filter { !it.done }.map { it.id } }
            }.toSet() - setOfNotNull(s.hold?.setId),
            exerciseHeader = { ex ->
                Swaps.from(ex)?.let { from ->
                    SwapLine(from, ex.id)
                }
                // Until its first set: then it is decided.
                if (live && ex.sets.none { it.done }) {
                    RecoveringLine(recovering.of(ex.name), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp).testTag("recovering_${ex.id}"))
                }
                // Done on a Concept2: the monitor fills the set.
                if (live) Erg.of(ex.name, ex.fields)?.let { RowerPanel(ex.id, it) }
                // The same weight for a while: the next step, one tap away.
                if (live && ex.id !in ui.noProgression) {
                    ui.past[ex.name]?.let { p -> Progression.suggest(ex, p.sessions, weightReminder, p.weights) }?.let { g ->
                        ProgressionChip(g, onApply = { vm.applyProgression(g) }, onDismiss = { vm.dismissProgression(ex.id) })
                    }
                }
            },
        )
        val listState = rememberLazyListState()
        LaunchedEffect(ui.target?.setId) {
            val setId = ui.target?.setId ?: return@LaunchedEffect
            val block = s.blocks.indexOfFirst { b -> b.exercises.any { e -> e.sets.any { it.id == setId } } }
            val item = block + if (ui.templateNote != null) 1 else 0
            if (block >= 0 && listState.layoutInfo.visibleItemsInfo.none { it.index == item }) listState.animateScrollToItem(item)
        }
        Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            LazyColumn(state = listState, modifier = Modifier.weight(1f).testTag("workout_list")) {
                ui.templateNote?.let { note ->
                    item(key = "note") {
                        Text(
                            note,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("workout_note"),
                        )
                    }
                }
                blockItems(s, live = true, target = ui.target, actions = actions, extras = extras)
                item(key = "add") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (s.blocks.isEmpty()) {
                            Text("Add exercises one by one, or as a circuit or an EMOM.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AddButton("Exercise", "add_exercise") { vm.pick(PickFor.Exercises) }
                            AddButton("Circuit", "add_circuit") { vm.pick(PickFor.Circuit) }
                            AddButton("EMOM", "add_emom") { vm.pick(PickFor.Emom) }
                        }
                    }
                }
                // Worked out here (the server has not seen these sets yet). The numbers count the
                // ticked sets; the figure does too, or shows the whole workout (a setting).
                val done = Muscles.facts(s)
                val figure = if (liveBody) done else Muscles.facts(s, all = true)
                if (figure.isNotEmpty()) {
                    item(key = "muscles") {
                        MusclesWorked(
                            key = figure to done,
                            modifier = Modifier.padding(16.dp),
                            title = if (liveBody) "Muscles worked so far" else "Muscles this workout works",
                            numbers = if (liveBody) null else "Numbers: the sets done so far.",
                        ) {
                            context.container.muscles.local(figure, totalsFrom = done)
                        }
                    }
                }
            }
            val rest = s.rest
            val hold = s.hold
            if (live && hold != null && ui.target == null) {
                HoldBar(s, hold, now, vm::stopHold, vm::cancelHold, vm::adjustHold, holdSound) { vm.toggleHoldSound() }
            } else if (live && rest != null && ui.target == null && !SessionOps.emomOn(s, now)) {
                RestBar(rest, now, vm::pauseRest, vm::resumeRest, vm::resetRest, vm::dismissRest, vm::adjustRest, restSound, large = largeRest) { vm.toggleRestSound() }
            }
            val t = ui.target
            val b = ui.buffer
            if (t != null && b != null) {
                val loc = SessionOps.locate(s, t.setId)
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
        // Over everything, and never in the way of a tap.
        Celebration(burst)
        }
    }

    val current = s ?: return
    ui.sheet?.let { MenuSheet(current, it, vm, onDismiss = vm::dismissSheet) }
    swapState?.let { st ->
        SwapSheet(
            state = st,
            onPick = vm::swapTo,
            onShowOthers = vm.swap::showOthers,
            onRetry = vm.swap::retry,
            onInfo = vm::info,
            onDismiss = vm.swap::close,
            recovering = recovering,
        )
    }
    ui.dialog?.let { EditDialogs(current, it, vm, onDismiss = vm::dismissDialog) }
    if (s?.mode == SessionMode.Live && s.blocks.any { b -> b.exercises.any { Erg.of(it.name, it.fields) != null } }) RowerChoice()
    ui.offer?.let { LastTimeDialog(it, onUse = { vm.answerOffer(true) }, onEmpty = { vm.answerOffer(false) }, onDismiss = vm::dismissOffer) }
    if (ui.settingsOpen) WorkoutSettingsSheet(current, vm::closeSettings, vm::saveSettings)
    if (resolve) {
        // Sets not done: tick them all with the values shown, leave them out (a planned set is
        // skipped and the template keeps it; one added today is dropped), or go back.
        val keeps = current.mode == SessionMode.Live && current.templateId != null && Unchecked.anyPlanned(current)
        AlertDialog(
            onDismissRequest = { resolve = false },
            modifier = Modifier.testTag("unchecked_dialog"),
            title = { Text("Forgot to check these off?") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Unchecked.lines(current).forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
                    Text(
                        "Skipped sets aren't saved to your history." + if (keeps) " ${current.name} keeps them for next time." else "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    Button(onClick = { resolve = false; vm.markAllDone(onFinish) }, modifier = Modifier.testTag("mark_all_done")) { Text("Check off all") }
                    OutlinedButton(onClick = { resolve = false; onFinish() }, modifier = Modifier.testTag("finish_anyway")) { Text("Save without them") }
                    TextButton(onClick = { resolve = false }, modifier = Modifier.testTag("resolve_cancel")) { Text("Back to workout") }
                }
            },
        )
    }
    ui.confirm?.let { c ->
        val (title, body, action) = when (c) {
            Confirm.Discard -> if ((current.mode as? SessionMode.Edit)?.asNew == true) {
                Triple("Discard this workout?", "Nothing from it is saved. The workout it was copied from stays as it was.", "Discard")
            } else if (current.mode is SessionMode.Edit) {
                Triple("Discard changes?", "The logged workout stays as it was.", "Discard changes")
            } else {
                Triple("Discard this workout?", "Nothing from it is saved. This cannot be undone.", "Discard")
            }
            is Confirm.DeleteBlock -> Triple("Remove this block?", "${c.doneSets} done ${if (c.doneSets == 1) "set" else "sets"} will be removed from this workout.", "Remove")
            is Confirm.RemoveExercise -> Triple("Remove this exercise?", "${c.doneSets} done ${if (c.doneSets == 1) "set" else "sets"} will be removed from this workout.", "Remove")
        }
        AlertDialog(
            onDismissRequest = vm::dismissConfirm,
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = { TextButton(onClick = vm::confirm, modifier = Modifier.testTag("confirm_action")) { Text(action) } },
            dismissButton = { TextButton(onClick = vm::dismissConfirm, modifier = Modifier.testTag("cancel_action")) { Text("Cancel") } },
        )
    }
}

/** Asks once for notifications on Android 13+, for the ongoing workout notification. */
@Composable
private fun NotificationPermission() {
    if (Build.VERSION.SDK_INT < 33) return
    val context = LocalContext.current
    var asked by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Allowed after the workout started: post the notification now, not at the next change.
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scope.launch {
            val c = context.container
            c.notifications.show(c.sessions.session.first())
        }
    }
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!granted && !asked) {
            asked = true
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
private fun EmomPanel(
    b: SBlock,
    now: Long,
    onStart: (Long) -> Unit,
    onPause: (Long) -> Unit,
    onResume: (Long) -> Unit,
    onStop: (Long) -> Unit,
    sound: Boolean,
    onToggleSound: () -> Unit,
) {
    val pos = EmomMath.position(b, now)
    val word = Values.intervalWord(b).replaceFirstChar { it.uppercase() }
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag("emom_panel_${b.id}"),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                when {
                    pos == null -> {
                        Text("${b.exercises.joinToString(" → ") { it.name }}, in turn", style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${EmomMath.intervalCount(b)} × ${Values.duration(b.intervalSec)} · ${Values.emomLength(b, EmomMath.intervalCount(b))}",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    pos.index >= pos.count -> Text("EMOM done", style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("emom_done_${b.id}"))
                    pos.finished -> Text("Stopped at ${Values.intervalWord(b)} ${pos.index + 1}", style = MaterialTheme.typography.titleMedium)
                    pos.getReadyMs > 0 -> {
                        // The get-ready before the first interval (Settings → EMOM get-ready).
                        Text(
                            Values.clock(pos.getReadyMs),
                            style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Bold, fontSize = 44.sp, fontFeatureSettings = "tnum"),
                            color = if (pos.paused) MaterialTheme.colorScheme.onSurfaceVariant else LocalContentColor.current,
                            modifier = Modifier.testTag("emom_clock_${b.id}"),
                        )
                        Text(
                            "${if (pos.paused) "Paused · " else ""}Get ready · first: ${b.exercises[0].name}",
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("emom_now_${b.id}"),
                        )
                    }
                    else -> {
                        Text(
                            Values.clock(pos.remainingMs),
                            style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Bold, fontSize = 44.sp, fontFeatureSettings = "tnum"),
                            color = if (pos.paused) MaterialTheme.colorScheme.onSurfaceVariant else LocalContentColor.current,
                            modifier = Modifier.testTag("emom_clock_${b.id}"),
                        )
                        Text(
                            "${if (pos.paused) "Paused · " else ""}$word ${pos.index + 1}/${pos.count} · ${b.exercises[pos.exerciseIndex].name}",
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("emom_now_${b.id}"),
                        )
                        if (pos.index + 1 < pos.count) {
                            Text(
                                "Next: ${b.exercises[(pos.index + 1) % b.exercises.size].name}",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            when {
                pos == null -> FilledTonalButton(onClick = { onStart(b.id) }, modifier = Modifier.testTag("emom_start_${b.id}")) {
                    Icon(Icons.Filled.PlayArrow, null); Text(" Start")
                }
                !pos.finished && pos.index < pos.count -> Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (pos.paused) {
                        FilledTonalButton(onClick = { onResume(b.id) }, modifier = Modifier.testTag("emom_resume_${b.id}")) {
                            Icon(Icons.Filled.PlayArrow, null); Text(" Resume")
                        }
                    } else {
                        FilledTonalButton(onClick = { onPause(b.id) }, modifier = Modifier.testTag("emom_pause_${b.id}")) {
                            Icon(Icons.Filled.Pause, null); Text(" Pause")
                        }
                    }
                    OutlinedButton(onClick = { onStop(b.id) }, modifier = Modifier.testTag("emom_stop_${b.id}")) {
                        Icon(Icons.Filled.Stop, null); Text(" Stop")
                    }
                }
            }
            if (pos == null || (!pos.finished && pos.index < pos.count)) SoundButton(sound, "EMOM sound", "emom_sound_${b.id}", onToggleSound)
        }
    }
}

@Composable
internal fun RestBar(
    rest: RestTimer,
    now: Long,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    onAdjust: (Long) -> Unit,
    sound: Boolean,
    large: Boolean = false,
    onToggleSound: () -> Unit,
) {
    val remaining = RestTimers.remainingMs(rest, now)
    val over = RestTimers.isFinished(rest, now)
    Surface(tonalElevation = 3.dp, color = if (over) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().testTag("rest_bar")) {
            LinearProgressIndicator(
                progress = { if (rest.durationMs <= 0) 0f else (remaining.toFloat() / rest.durationMs).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            // Large: the time on its own line in big digits, the buttons below.
            if (large) {
                Text(
                    if (over) "Rest over" else "Rest",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp),
                )
                Text(
                    if (over) "+${Values.clock(RestTimers.overMs(rest, now))}" else Values.clock(remaining),
                    style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    modifier = Modifier.align(Alignment.CenterHorizontally).testTag("rest_time"),
                )
            }
            Row(
                Modifier.padding(horizontal = 4.dp, vertical = 4.dp).let { if (large) it.align(Alignment.CenterHorizontally) else it.fillMaxWidth() },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SoundButton(sound, "Rest timer sound", "rest_sound", onToggleSound)
                if (!large) Text(
                    // Over: how much longer than planned, counting up.
                    if (over) "Rest over +${Values.clock(RestTimers.overMs(rest, now))}" else "Rest ${Values.clock(remaining)}",
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    // On a narrow phone the time goes below the word.
                    maxLines = 2,
                    modifier = Modifier.weight(1f).testTag("rest_time"),
                )
                val tight = PaddingValues(horizontal = 6.dp)
                TextButton(onClick = { onAdjust(-15_000) }, contentPadding = tight, modifier = Modifier.testTag("rest_minus")) { Text("−15") }
                TextButton(onClick = { onAdjust(15_000) }, contentPadding = tight, modifier = Modifier.testTag("rest_plus")) { Text("+15") }
                when (rest) {
                    is RestTimer.Running -> if (!over) IconButton(onClick = onPause, modifier = Modifier.testTag("rest_pause")) { Icon(Icons.Filled.Pause, "Pause") }
                    is RestTimer.Paused -> IconButton(onClick = onResume, modifier = Modifier.testTag("rest_resume")) { Icon(Icons.Filled.PlayArrow, "Resume") }
                }
                IconButton(onClick = onReset, modifier = Modifier.testTag("rest_reset")) { Icon(Icons.Outlined.Replay, "Restart") }
                IconButton(onClick = onDismiss, modifier = Modifier.testTag("rest_dismiss")) { Icon(Icons.Outlined.Close, "Close") }
            }
        }
    }
}

/**
 * A held set ([HoldTimer]): what it is, the phase (get ready, hold or side 1/2, switch sides) and
 * the time in large digits, readable from the floor: left of a countdown, so far of a stopwatch.
 * Stop logs what was held (or, on a stopwatch's first of two sides, switches sides); Cancel logs
 * nothing; ±15 s change a countdown's time. A countdown ends by itself, logged at its time.
 */
@Composable
private fun HoldBar(
    s: Session,
    hold: HoldTimer,
    now: Long,
    onStop: () -> Unit,
    onCancel: () -> Unit,
    onAdjust: (Long) -> Unit,
    sound: Boolean,
    onToggleSound: () -> Unit,
) {
    val p = HoldMath.position(hold, now)
    val countdown = hold.targetMs != null
    val phase = when {
        p == null -> "Done"
        p.phase == HoldMath.Phase.GetReady -> "Get ready"
        p.phase == HoldMath.Phase.Switch -> "Switch sides"
        hold.sides == 2 -> "Side ${p.side}"
        else -> "Hold"
    }
    val left = p?.remainingMs
    val time = when {
        p == null -> Values.clock(0)
        p.phase != HoldMath.Phase.Hold -> "${((left ?: 0) + 999) / 1000}"
        left != null -> Values.clock(left)
        else -> Values.elapsed(p.elapsedMs)
    }
    val holding = p?.phase == HoldMath.Phase.Hold
    val switchNext = !countdown && hold.sides == 2 && hold.side1EndedAt == null && holding
    val scheme = MaterialTheme.colorScheme
    Surface(tonalElevation = 3.dp, color = if (holding) scheme.primaryContainer else scheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().testTag("hold_bar")) {
            val target = hold.targetMs
            if (holding && target != null && left != null) {
                LinearProgressIndicator(progress = { (left.toFloat() / target).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            }
            Row(Modifier.padding(start = 4.dp, end = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                SoundButton(sound, "Timer sound", "hold_sound", onToggleSound)
                Column(Modifier.weight(1f)) {
                    Text(
                        SessionOps.locate(s, hold.setId)?.let { Values.place(it) }.orEmpty(),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(phase, style = MaterialTheme.typography.titleLarge, modifier = Modifier.testTag("hold_phase"))
                }
                Text(
                    time,
                    style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    modifier = Modifier.testTag("hold_time"),
                )
            }
            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (countdown) {
                    val tight = PaddingValues(horizontal = 6.dp)
                    TextButton(onClick = { onAdjust(-HoldMath.ADJUST_MS) }, contentPadding = tight, modifier = Modifier.testTag("hold_minus")) { Text("−15") }
                    TextButton(onClick = { onAdjust(HoldMath.ADJUST_MS) }, contentPadding = tight, modifier = Modifier.testTag("hold_plus")) { Text("+15") }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onCancel, modifier = Modifier.testTag("hold_cancel")) { Text("Cancel") }
                Button(onClick = onStop, modifier = Modifier.testTag("hold_stop")) { Text(if (switchNext) "Switch sides" else "Stop") }
            }
        }
    }
}

/** The speaker on a timer: mutes or unmutes its chime (kept in the settings; it still vibrates). */
@Composable
private fun SoundButton(on: Boolean, what: String, tag: String, onToggle: () -> Unit) {
    IconButton(onClick = onToggle, modifier = Modifier.testTag(tag)) {
        Icon(
            if (on) Icons.AutoMirrored.Outlined.VolumeUp else Icons.AutoMirrored.Outlined.VolumeOff,
            if (on) "$what on, tap to mute" else "$what muted, tap to unmute",
            tint = if (on) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * "Same weight 4 times: try 57.5 kg" ([Progression]). A tap puts the step on the planned
 * working sets; × leaves them as they are for this workout.
 */
@Composable
private fun ProgressionChip(g: Progression.Suggestion, onApply: () -> Unit, onDismiss: () -> Unit) {
    AssistChip(
        onClick = onApply,
        label = { Text(progressionText(g), maxLines = 2) },
        leadingIcon = { Icon(Icons.AutoMirrored.Outlined.TrendingUp, null, Modifier.size(16.dp)) },
        trailingIcon = {
            Icon(
                Icons.Outlined.Close,
                "Not this time",
                Modifier.size(18.dp).clickable(onClick = onDismiss).testTag("progression_dismiss_${g.exerciseId}"),
            )
        },
        modifier = Modifier.padding(horizontal = 16.dp).testTag("progression_${g.exerciseId}"),
    )
}

/** "Same weight 4 times: try 57.5 kg", or for sets of different weights "… add 2.5 kg to each set". */
internal fun progressionText(g: Progression.Suggestion): String {
    fun value(v: Double) = when (g.field) {
        Field.Time -> Values.format(Field.Time, v)
        Field.Reps -> if (v == 1.0) "1 rep" else "${Values.number(v)} reps"
        else -> "${Values.number(v)} kg"
    }
    val what = when (g.field) {
        Field.Time -> "time"
        Field.Reps -> "reps"
        else -> "weight"
    }
    val to = g.to
    val step = g.step
    val next = when {
        to != null -> "try ${value(to)}"
        step != null -> "add ${value(step)} to each set"
        else -> "try ${g.values.values.joinToString(" · ") { Values.number(it) }} kg"
    }
    return "Same $what ${g.times} times: $next"
}

/** "Last time: 60 × 8 · 60 × 8 · 62.5 × 6". */
@Composable
private fun LastTime(entries: List<Entry>, fields: List<Field>) {
    val sets = entries.filter { !it.warmup }.ifEmpty { entries }
    val text = sets.joinToString(" · ") { e ->
        Values.describe(dev.johboh.workouttracker.data.repo.SessionStarter.valuesOf(e), fields)
    }
    Text(
        "Last time (${Formats.whenShort(entries.first().start)}): $text",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp).testTag("last_time"),
    )
}

/** Name, start, comment and bodyweight. Edited here and saved together. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkoutSettingsSheet(s: Session, onDismiss: () -> Unit, onSave: (String, String, Long, Double?) -> Unit) {
    var name by rememberSaveable { mutableStateOf(s.name) }
    var comment by rememberSaveable { mutableStateOf(s.comment.orEmpty()) }
    var start by rememberSaveable { mutableStateOf(s.startedAt) }
    var weight by rememberSaveable { mutableStateOf(Values.format(Field.Weight, s.bodyweight)) }
    var picking by remember { mutableStateOf(false) }
    val live = s.mode == SessionMode.Live
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Workout details", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().testTag("workout_name"),
            )
            if (live) {
                OutlinedButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth().testTag("workout_start")) {
                    Text("Started ${Formats.day(start)} ${Formats.time(start)}")
                }
            }
            OutlinedTextField(
                value = comment, onValueChange = { comment = it }, label = { Text("Comment") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().testTag("workout_comment"),
            )
            OutlinedTextField(
                value = weight, onValueChange = { weight = it }, label = { Text("Bodyweight (kg)") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth().testTag("workout_bodyweight"),
            )
            Button(
                onClick = { onSave(name, comment, start, weight.replace(',', '.').toDoubleOrNull()) },
                modifier = Modifier.fillMaxWidth().testTag("workout_settings_save"),
            ) { Text("Save") }
        }
    }
    if (picking) {
        DateTimePickerDialog(
            title = "Start",
            initial = start,
            latest = System.currentTimeMillis(),
            onDismiss = { picking = false },
            onPicked = { start = minOf(it, System.currentTimeMillis()); picking = false },
        )
    }
}

@Composable
private fun RowScope.AddButton(label: String, tag: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        modifier = Modifier.weight(1f).testTag(tag),
    ) {
        Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
        Text(" $label", maxLines = 1)
    }
}

/** "0:42:10 · 7 / 16 sets · ≈ 18:12": elapsed, sets done, and when it should be over at this pace. */
internal fun liveSubtitle(s: Session, now: Long): String {
    val sets = s.sets.toList()
    return buildList {
        add(Values.elapsed(now - s.startedAt))
        if (sets.isNotEmpty()) add("${sets.count { it.done }} / ${sets.size} sets")
        FinishTimes.estimatedEnd(s, now)?.let { add("≈ ${Formats.time(it)}") }
    }.joinToString(" · ")
}
