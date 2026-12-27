package dev.johboh.workouttracker.ui.templates

import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.ui.common.Formats
import dev.johboh.workouttracker.data.sync.SyncEngine
import android.widget.Toast
import dev.johboh.workouttracker.domain.time.EmomMath
import dev.johboh.workouttracker.domain.model.SBlock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import dev.johboh.workouttracker.ui.common.hasServer
import dev.johboh.workouttracker.ui.muscles.MusclesWorked
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.ui.common.Values
import kotlinx.coroutines.launch

/** A saved workout: what it holds, Start, and Edit / Duplicate / Delete. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplateDetailScreen(
    templateId: String,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onOpened: (String) -> Unit,
    onStart: (() -> Unit)?,
    onInfo: (String) -> Unit,
) {
    val context = LocalContext.current
    val c = context.container
    val server = hasServer()
    val scope = rememberCoroutineScope()
    val item by remember(templateId) { c.templates.observe(templateId) }.collectAsStateWithLifecycle(null)
    val session by produceState<Session?>(null, item) {
        value = item?.let { SessionFactory.fromTemplate(it.template, templateId, "preview", 0, 0.0, c.exercises.lookup()) }
    }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(item?.template?.name ?: "", maxLines = 1) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    TextButton(onClick = onEdit, modifier = Modifier.testTag("edit_template")) { Text("Edit") }
                    Box {
                        IconButton(onClick = { menu = true }, modifier = Modifier.testTag("template_menu")) { Icon(Icons.Outlined.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            // Takes back what the last workout carried over; not while a local edit waits.
                            if (item?.template?.canUndo == true && item?.pending != true) {
                                DropdownMenuItem(text = { Text("Undo last update") }, modifier = Modifier.testTag("undo_template"), onClick = {
                                    menu = false
                                    scope.launch {
                                        val message = when (val r = c.syncEngine.undoTemplate(templateId)) {
                                            SyncEngine.UndoResult.Undone -> "Back to how it was before that workout"
                                            SyncEngine.UndoResult.Nothing -> "Nothing to undo: it has changed since"
                                            SyncEngine.UndoResult.Offline -> "Can't reach the server. Check the connection and try again."
                                            is SyncEngine.UndoResult.Failed -> r.message
                                        }
                                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                                    }
                                })
                            }
                            DropdownMenuItem(text = { Text("Duplicate") }, modifier = Modifier.testTag("duplicate_template"), onClick = {
                                menu = false
                                scope.launch {
                                    c.templates.duplicate(templateId)?.let { onOpened(it) }
                                    c.syncScheduler.request()
                                }
                            })
                            DropdownMenuItem(text = { Text("Delete") }, modifier = Modifier.testTag("delete_template"), onClick = {
                                menu = false
                                confirmDelete = true
                            })
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (onStart != null && item != null) {
                Surface(tonalElevation = 3.dp) {
                    Button(
                        onClick = onStart,
                        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).testTag("start_workout"),
                    ) { Icon(Icons.Filled.PlayArrow, null); Text(" Start workout") }
                }
            }
        },
    ) { padding ->
        val t = item?.template
        val s = session
        if (t == null || s == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(summary(t), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val estimate by produceState<dev.johboh.workouttracker.domain.stats.Estimate.Result?>(null, t) {
                value = dev.johboh.workouttracker.domain.stats.Estimate.of(t, c.history.recentDurations(t.name))
            }
            estimate?.let { e ->
                val basis = if (e.fromHistory > 0) " · from your last ${if (e.fromHistory == 1) "time" else "${e.fromHistory} times"}" else ""
                Text(
                    dev.johboh.workouttracker.domain.stats.Estimate.label(e.ms) + basis,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("template_estimate"),
                )
            }
            CarryOverLine(t)
            t.note?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
            if (item?.pending == true && server) {
                Text("Not uploaded yet: it goes to the server on the next sync.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
            }
            TemplateBlocks(s, onInfo)
            val pending = item?.pending == true
            MusclesWorked(key = pending to t, modifier = Modifier.padding(top = 16.dp), title = "Muscles this works", planned = true) {
                c.muscles.forTemplate(templateId, onServer = !pending, template = t)
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${item?.template?.name}?") },
            text = { Text((if (server) "The workout is removed here and from the server." else "The saved workout is removed.") + " Your logged history is not affected.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        c.templates.delete(templateId)
                        c.syncScheduler.request()
                        onBack()
                    }
                }, modifier = Modifier.testTag("confirm_delete")) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

/** The blocks of a workout, read-only. Also used for history details. */
@Composable
fun TemplateBlocks(s: Session, onInfo: (String) -> Unit, records: Set<Long> = emptySet()) {
    s.blocks.forEach { b ->
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (b.type == BlockType.Emom) {
                    EmomIntervals(b, onInfo, records)
                    return@Column
                }
                if (b.type != BlockType.Exercise) {
                    Text("${Values.blockLabel(b.type)} · ${b.rounds} rounds", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                b.exercises.forEach { ex ->
                    // Tap the name for the exercise's info. Not a TextButton: its shape clipped the
                    // first letter, as it had no padding.
                    Column(Modifier.clickable { onInfo(ex.name) }.padding(vertical = 4.dp)) {
                        Text(ex.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                        dev.johboh.workouttracker.ui.common.HowLoggedLine(ex.name, "how_logged_${ex.id}")
                        dev.johboh.workouttracker.ui.common.SetupLine(ex.setup, "setup_${ex.id}")
                    }
                    dev.johboh.workouttracker.domain.session.Swaps.from(ex)?.let {
                        Text("instead of $it", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.testTag("swapped_from_${ex.id}"))
                    }
                    ex.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    ExerciseSetRows(b, ex, records)
                }
            }
        }
    }
}

/**
 * An exercise's sets, read-only: number (W for warm-up, R for rounds), values, flags, comment,
 * and "PR" on the sets in [records].
 */
@Composable
fun ExerciseSetRows(b: SBlock, ex: dev.johboh.workouttracker.domain.model.SExercise, records: Set<Long> = emptySet()) {
    var n = 0
    ex.sets.forEachIndexed { i, set ->
        val label = when {
            b.type != BlockType.Exercise -> "R${i + 1}"
            set.warmup -> "W"
            else -> "${++n}"
        }
        Row {
            Text(label, modifier = Modifier.width(32.dp), textAlign = TextAlign.Start, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(Values.describe(set.values, ex.fields), modifier = Modifier.weight(1f))
            if (set.id in records) PrMark(set.id)
            // Exercise blocks mark warm-ups with "W"; rounds say it in words.
            val flags = Values.flags(if (b.type == BlockType.Exercise) set.copy(warmup = false) else set)
            if (flags.isNotEmpty()) Text(flags, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
        }
        set.comment?.let { Text("“$it”", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 32.dp)) }
    }
}

/** An EMOM read-only, in the order it is done: one row per interval, 1 2 1 2 … */
@Composable
private fun EmomIntervals(b: SBlock, onInfo: (String) -> Unit, records: Set<Long>) {
    val count = EmomMath.intervalCount(b)
    Text(
        "EMOM · every ${Values.duration((EmomMath.intervalMs(b) / 1000).toInt())} · ${Values.emomLength(b, count)}",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
    // Said once per exercise up here, not on each interval's row.
    val how = dev.johboh.workouttracker.ui.common.howLogged()
    b.exercises.forEach { ex ->
        how[ex.name]?.subtitle?.let {
            Text(
                "${ex.name}: ${it.replaceFirstChar(Char::lowercase)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("how_logged_${ex.id}"),
            )
        }
        dev.johboh.workouttracker.domain.model.Setup.text(ex.setup)?.let {
            Text("${ex.name}: ${it.replaceFirstChar(Char::lowercase)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("setup_${ex.id}"))
        }
        ex.note?.let { Text("${ex.name}: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    for (k in 0 until count) {
        val (e, r) = EmomMath.slot(b, k)
        val ex = b.exercises[e]
        val set = ex.sets.getOrNull(r) ?: continue
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${k + 1}", modifier = Modifier.width(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(ex.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.clickable { onInfo(ex.name) })
                Text(Values.describe(set.values, ex.fields), style = MaterialTheme.typography.bodyMedium)
            }
            if (set.id in records) PrMark(set.id)
            val flags = Values.flags(set)
            if (flags.isNotEmpty()) Text(flags, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
        }
        set.comment?.let { Text("“$it”", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 32.dp)) }
    }
}

/** A personal record, as the workout screen marks one. */
@Composable
private fun PrMark(setId: Long) {
    Text(
        "PR",
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
        color = MaterialTheme.colorScheme.tertiary,
        modifier = Modifier.padding(horizontal = 6.dp).testTag("pr_$setId"),
    )
}

/** Whether doing the workout updates it, and when a workout last did (carry-over). */
@Composable
private fun CarryOverLine(t: Template) {
    val last = Formats.isoMs(t.lastDone)
    val text = when {
        t.fixed -> "Fixed: doing it never changes it"
        last != null -> "Updated by your workout on ${Formats.day(last)}, ${Formats.time(last)}"
        else -> "Next time starts from what you do this time"
    }
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("template_carry_over"))
}

