package dev.johboh.workouttracker.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.repo.SessionStarter
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.stats.PrIndex
import dev.johboh.workouttracker.domain.stats.Stats
import dev.johboh.workouttracker.domain.template.TemplateFactory
import dev.johboh.workouttracker.domain.template.TemplateValidator
import dev.johboh.workouttracker.domain.time.FinishTimes
import dev.johboh.workouttracker.ui.common.Formats
import dev.johboh.workouttracker.ui.common.Values
import dev.johboh.workouttracker.ui.common.hasServer
import dev.johboh.workouttracker.ui.muscles.MusclesWorked
import dev.johboh.workouttracker.ui.templates.TemplateBlocks
import kotlinx.coroutines.launch

/**
 * One logged workout: its blocks by round, totals, and what can be done with it. Edit and Delete
 * work on any workout with a client_id, imported ones included; Save as new workout copies any.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryDetailScreen(
    workoutKey: String,
    onBack: () -> Unit,
    onStarted: () -> Unit,
    onOpenTemplate: (String) -> Unit,
    onExercise: (String) -> Unit,
) {
    val c = LocalContext.current.container
    val server = hasServer()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val workout by remember(workoutKey) { c.history.observeWorkout(workoutKey) }.collectAsStateWithLifecycle(null)
    data class Loaded(val entries: List<Entry>, val session: Session, val summary: Stats.Summary, val records: Set<Long>)
    val loaded by produceState<Loaded?>(null, workout?.setCount, workout?.start) {
        val entries = c.history.entries(workoutKey)
        if (entries.isEmpty()) return@produceState
        val lookup = c.exercises.lookup()
        val s = SessionFactory.fromEntries(entries, "view", keepTicks = true, now = 0, fallbackBodyweight = 0.0, lookup = lookup)
        // Records against each exercise's history before this workout, as the workout screen had them.
        val start = entries.first().start
        val known = c.history.pulled()
        val indexes = s.blocks.flatMap { it.exercises }.distinctBy { it.name }.associate { ex ->
            ex.name to PrIndex.of(c.history.exerciseHistory(ex.name).filter { it.start < start }, ex.fields, known)
        }
        value = Loaded(entries, s, Stats.summary(entries, c.exercises.muscleInfo()), PrIndex.recordSets(s, indexes, ticked = false))
    }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    // Any workout with a client_id: the app's own and imported ones (the server gives them one).
    val editable = workout?.clientId != null

    fun started(r: SessionStarter.Result) = when (r) {
        SessionStarter.Result.Started -> onStarted()
        SessionStarter.Result.AlreadyRunning -> scope.launch { snackbar.showSnackbar("Finish or discard the workout in progress first") }.let { }
        SessionStarter.Result.NotFound -> scope.launch { snackbar.showSnackbar("This workout is gone") }.let { }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(workout?.name.orEmpty(), maxLines = 1) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (editable) {
                        TextButton(onClick = { scope.launch { started(c.starter.edit(workoutKey)) } }, modifier = Modifier.testTag("edit_workout")) { Text("Edit") }
                    }
                    Box {
                        IconButton(onClick = { menu = true }, modifier = Modifier.testTag("history_menu")) { Icon(Icons.Outlined.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Save as template") }, modifier = Modifier.testTag("save_as_template"), onClick = {
                                menu = false
                                val l = loaded ?: return@DropdownMenuItem
                                scope.launch {
                                    val plan = SessionFactory.fromEntries(l.entries, "plan", keepTicks = false, now = 0, fallbackBodyweight = 0.0, lookup = c.exercises.lookup())
                                    val t = TemplateFactory.fromSession(plan, workout?.name ?: plan.name)
                                    val problems = TemplateValidator.validate(t)
                                    if (problems.isNotEmpty()) {
                                        snackbar.showSnackbar(problems.first())
                                    } else {
                                        val id = c.templates.save(null, t)
                                        c.syncScheduler.request()
                                        onOpenTemplate(id)
                                    }
                                }
                            })
                            DropdownMenuItem(text = { Text("Save as new workout") }, modifier = Modifier.testTag("save_as_new"), onClick = {
                                menu = false
                                scope.launch { started(c.starter.asNew(workoutKey)) }
                            })
                            if (editable) {
                                DropdownMenuItem(text = { Text("Delete") }, modifier = Modifier.testTag("delete_workout"), onClick = {
                                    menu = false
                                    confirmDelete = true
                                })
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (loaded != null) {
                Surface(tonalElevation = 3.dp) {
                    Button(
                        onClick = { scope.launch { started(c.starter.trainAgain(workoutKey)) } },
                        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).testTag("train_again"),
                    ) { Icon(Icons.Filled.Replay, null); Text(" Train again") }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val w = workout
        val l = loaded
        if (w == null || l == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("${Formats.day(w.start)} · ${Formats.timeRange(w.start, w.end)}", style = MaterialTheme.typography.bodyLarge)
            sourceLabel(w, server)?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary) }
            w.comment?.let { Text("“$it”", style = MaterialTheme.typography.bodyMedium) }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp).testTag("history_totals"), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Total("Time", l.summary.durationMs?.let(FinishTimes::formatDuration) ?: "–")
                    if (l.summary.sets > 0) Total("Sets", "${l.summary.sets}")
                    if (l.summary.reps > 0) Total("Reps", "${l.summary.reps}")
                    if (l.summary.volume > 0) Total("Volume", "${Values.total(l.summary.volume)} kg")
                }
            }
            val prs = l.session.blocks.flatMap { it.exercises }.filter { ex -> ex.sets.any { it.id in l.records } }.map { it.name }.distinct()
            if (prs.isNotEmpty()) {
                Text(
                    (if (prs.size == 1) "Personal record: " else "Personal records: ") + prs.joinToString(", "),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.testTag("history_records"),
                )
            }
            TemplateBlocks(dev.johboh.workouttracker.domain.session.Swaps.restore(l.session, w.swaps), onExercise, l.records)
            MusclesWorked(key = w.syncState to l, modifier = Modifier.padding(top = 16.dp)) {
                c.muscles.forWorkout(
                    key = w.clientId ?: w.start.toString(),
                    // An imported workout edited here is not on the server either until it uploads.
                    onServer = w.syncState == SyncState.Uploaded,
                    entries = l.entries,
                )
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this workout?") },
            text = { Text((if (server) "It is removed here and from the server." else "It is removed from this phone.") + " This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        c.history.deleteWorkout(workoutKey, c.clock.now())
                        c.syncScheduler.request()
                        onBack()
                    }
                }, modifier = Modifier.testTag("confirm_delete_workout")) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Total(label: String, value: String) {
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
