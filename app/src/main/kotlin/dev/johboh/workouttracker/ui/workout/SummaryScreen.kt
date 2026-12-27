package dev.johboh.workouttracker.ui.workout

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import dev.johboh.workouttracker.data.sync.SyncEngine
import dev.johboh.workouttracker.ui.common.hasServer
import kotlinx.coroutines.launch
import dev.johboh.workouttracker.ui.muscles.MusclesWorked
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.domain.stats.PrIndex
import dev.johboh.workouttracker.domain.stats.Stats
import dev.johboh.workouttracker.domain.time.FinishTimes
import dev.johboh.workouttracker.ui.common.Burst
import dev.johboh.workouttracker.ui.common.Celebration
import dev.johboh.workouttracker.ui.common.Formats
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.first
import dev.johboh.workouttracker.ui.common.Values

/**
 * After saving: what was done, any records, and whether it is uploaded yet. [celebrate]: a workout
 * just finished live opens with a burst of 🎉, once (not again on rotation), if the setting is on.
 */
@Composable
fun SummaryScreen(workoutKey: String, celebrate: Boolean = false, onDone: () -> Unit) {
    val c = LocalContext.current.container
    val workout by remember(workoutKey) { c.database.workouts().observe(workoutKey) }.collectAsStateWithLifecycle(null)
    data class Figures(val summary: Stats.Summary, val records: Int)
    val figures by produceState<Figures?>(null, workoutKey) {
        val entries = c.history.entries(workoutKey)
        val lookup = c.exercises.lookup()
        val start = entries.firstOrNull()?.start ?: 0
        var records = 0
        val known = c.history.pulled()
        for ((name, sets) in entries.groupBy { it.exercise }) {
            val fields = lookup.ref(name).fields
            val index = PrIndex.of(c.history.exerciseHistory(name).filter { it.start < start }, fields, known)
            // One record per exercise is enough to mention.
            if (sets.any { e -> index.isPr(PrIndex.effort(fields) { e.number(it) }, e.warmup) }) records++
        }
        value = Figures(Stats.summary(entries, c.exercises.muscleInfo()), records)
    }
    val server = hasServer()
    BackHandler(onBack = onDone)

    var bursts by remember { mutableIntStateOf(0) }
    var celebrated by rememberSaveable(workoutKey) { mutableStateOf(false) }
    val loaded = workout != null && figures != null
    LaunchedEffect(loaded) {
        if (!loaded || !celebrate || celebrated) return@LaunchedEffect
        celebrated = true
        if (c.settings.celebrateFinish.first()) bursts++
    }

    // The upload updated the template it came from: say so, and offer to take that back.
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val carryOver by remember(workoutKey) { c.syncEngine.carryOver(workoutKey) }.collectAsStateWithLifecycle(null)
    LaunchedEffect(carryOver) {
        val t = carryOver?.takeIf { it.updated } ?: return@LaunchedEffect
        val id = t.id ?: return@LaunchedEffect
        val name = c.templates.get(id)?.template?.name ?: workout?.name ?: "The workout"
        // Stays while the summary is open: the undo should not slip away unread.
        val r = snackbar.showSnackbar("Saved · $name updated", actionLabel = "Undo update", withDismissAction = true, duration = SnackbarDuration.Indefinite)
        if (r == SnackbarResult.ActionPerformed) {
            scope.launch {
                val message = when (val u = c.syncEngine.undoTemplate(id)) {
                    SyncEngine.UndoResult.Undone -> "$name is back to how it was"
                    SyncEngine.UndoResult.Nothing -> "Nothing to undo: $name has changed since"
                    SyncEngine.UndoResult.Offline -> "Can't reach the server: undo it later from $name"
                    is SyncEngine.UndoResult.Failed -> u.message
                }
                snackbar.showSnackbar(message)
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar, modifier = Modifier.testTag("summary_snackbar")) },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Button(onClick = onDone, modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).testTag("summary_done")) { Text("Done") }
            }
        },
    ) { padding ->
        val w = workout
        val f = figures
        if (w == null || f == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Outlined.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(64.dp))
            Text("Workout saved", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.testTag("summary_title"))
            Text(w.name, style = MaterialTheme.typography.titleLarge)
            Text(
                "${Formats.day(w.start)} · ${Formats.timeRange(w.start, w.end)}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Figure("Duration", f.summary.durationMs?.let(FinishTimes::formatDuration) ?: "–")
                    Figure("Exercises", "${f.summary.exercises}")
                    if (f.summary.sets > 0) Figure("Sets", "${f.summary.sets}", "summary_sets")
                    if (f.summary.reps > 0) Figure("Reps", "${f.summary.reps}")
                    if (f.summary.volume > 0) Figure("Volume", "${Values.total(f.summary.volume)} kg")
                }
            }
            if (f.records > 0) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.EmojiEvents, null, tint = MaterialTheme.colorScheme.tertiary)
                    Text(
                        if (f.records == 1) "A personal record" else "Personal records in ${f.records} exercises",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.testTag("summary_records"),
                    )
                }
            }
            val (icon, text) = when (w.syncState) {
                SyncState.Uploaded -> Icons.Outlined.CloudDone to "Uploaded to the server."
                SyncState.Failed -> Icons.Outlined.ErrorOutline to "The server refused the upload. See Settings → Server and sync."
                else -> Icons.Outlined.CloudUpload to "Saved on the phone. It uploads on the next sync, when the server is reachable."
            }
            if (server) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("summary_sync"))
            }
            // Fetched again once the upload lands: then the server draws it.
            MusclesWorked(key = w.syncState, modifier = Modifier.padding(top = 8.dp)) {
                c.muscles.forWorkout(w.clientId ?: w.start.toString(), w.syncState == SyncState.Uploaded, c.history.entries(workoutKey))
            }
        }
    }
    // Over everything, and never in the way of a tap.
    Celebration(bursts, burst = Burst.Finish)
    }
}

@Composable
private fun Figure(label: String, value: String, tag: String? = null) {
    Row {
        Text(label, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, modifier = if (tag != null) Modifier.testTag(tag) else Modifier)
    }
}
