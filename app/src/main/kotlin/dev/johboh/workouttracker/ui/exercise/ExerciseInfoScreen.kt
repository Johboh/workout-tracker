package dev.johboh.workouttracker.ui.exercise

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.db.ExerciseDetails
import dev.johboh.workouttracker.data.db.ExerciseEntity
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.data.repo.provided
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import dev.johboh.workouttracker.domain.stats.Muscles
import dev.johboh.workouttracker.ui.muscles.ExerciseFigure
import dev.johboh.workouttracker.ui.muscles.MuscleLegend
import kotlinx.coroutines.flow.first

private data class Info(val exercise: ExerciseEntity?, val details: ExerciseDetails, val baseUrl: String)

/** What an exercise is and how to do it: video, the steps, a comment, muscles. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExerciseInfoScreen(
    name: String,
    onBack: () -> Unit,
    onOpenExercise: (String) -> Unit,
    onOpenHistory: ((String) -> Unit)? = null,
    /** Change an exercise the user made on this phone. */
    onEdit: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    // Read again once the server's copy is in, which may carry edits made on the web page.
    var loaded by remember(name) { mutableStateOf(0) }
    val info by produceState<Info?>(null, name, loaded) {
        val c = context.container
        val e = c.exercises.get(name)
        value = Info(e, e?.let(c.exercises::details) ?: ExerciseDetails(), c.settings.serverUrl.first())
    }
    // For its videos and YouTube links as they are now.
    val fresh by produceState<ExerciseDto?>(null, name) {
        val segment = context.container.exercises.pathSegment(name)
        value = (context.container.api.call { exercise(segment) } as? ApiResult.Ok)?.value
        value?.let { context.container.exercises.refreshOne(it); loaded++ }
    }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var deleting by rememberSaveable { mutableStateOf(false) }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete $name?") },
            text = { Text("The exercise is removed from this phone. That is only possible if none of your workouts has it.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    scope.launch {
                        val gone = info?.exercise?.exerciseId?.let { context.container.exercises.deleteUnused(it) } == true
                        if (gone) onBack() else snackbar.showSnackbar("$name is in your workouts or saved workouts, so it stays.")
                    }
                }, modifier = Modifier.testTag("confirm_delete_exercise")) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(name, maxLines = 1) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (onEdit != null && info?.exercise?.onlyHere == true) {
                        IconButton(onClick = { onEdit(name) }, modifier = Modifier.testTag("edit_exercise")) { Icon(Icons.Outlined.Edit, "Edit") }
                        IconButton(onClick = { deleting = true }, modifier = Modifier.testTag("delete_exercise")) { Icon(Icons.Outlined.Delete, "Delete") }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val i = info
        if (i == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val e = i.exercise
            val d = i.details
            if (e == null) {
                Text("There is no more to tell about this exercise: it is not among the exercises on this phone.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            e.note?.let { MyNote(it) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                e.type?.let { SuggestionChip(onClick = {}, label = { Text(it.replaceFirstChar(Char::uppercase)) }) }
                e.equipment?.let { SuggestionChip(onClick = {}, label = { Text(it.replaceFirstChar(Char::uppercase)) }) }
                if (e.perHand) SuggestionChip(onClick = {}, label = { Text("Weight per hand") }, modifier = Modifier.testTag("info_per_hand"))
                if (e.perSide) SuggestionChip(onClick = {}, label = { Text("Reps per side") }, modifier = Modifier.testTag("info_per_side"))
                e.barKg?.let { SuggestionChip(onClick = {}, label = { Text("Usual bar ${dev.johboh.workouttracker.ui.common.Values.number(it)} kg") }) }
            }
            Videos(name, d, fresh, i.baseUrl, snackbar)
            YouTubeLinks(fresh?.youtube ?: d.youtube, i.baseUrl, onFailed = { scope.launch { snackbar.showSnackbar(it) } })

            if (d.steps.isNotEmpty()) Steps(d.steps)
            d.comment?.en?.takeIf { it.isNotBlank() }?.let { Comment(it) }
            val primary = d.primaryMuscles.ifEmpty { e.muscles }
            val drawn = e.type != Muscles.MOBILITY && (primary.isNotEmpty() || d.secondaryMuscles.isNotEmpty())
            if (primary.isNotEmpty() || d.secondaryMuscles.isNotEmpty()) {
                Text("Muscles", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            }
            if (drawn) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { ExerciseFigure(e.name, if (e.type == Muscles.CARDIO) Muscles.CARDIO else Muscles.STRENGTH, primary, d.secondaryMuscles) }
            }
            if (primary.isNotEmpty()) Labeled("Primary", primary.joinToString(", "))
            if (d.secondaryMuscles.isNotEmpty()) Labeled("Secondary", d.secondaryMuscles.joinToString(", "))
            if (drawn) MuscleLegend(if (e.type == Muscles.CARDIO) Muscles.CARDIO else Muscles.STRENGTH)
            if (d.unsupportedFields.isNotEmpty()) {
                Labeled(
                    "Not saved by this app",
                    d.unsupportedFields.joinToString(", ") + ". The logged format has no column for this yet.",
                )
            }
            if (onOpenHistory != null) {
                TextButton(onClick = { onOpenHistory(name) }) { Text("Your history with this exercise") }
            }
            if (d.similar.isNotEmpty()) {
                Text("Similar", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    d.similar.forEach { s -> AssistChip(onClick = { onOpenExercise(s) }, label = { Text(s) }) }
                }
            }
        }
    }
}

/** The user's own note about the exercise, written on the web page: first, as the web page shows it. */
@Composable
private fun MyNote(text: String) {
    androidx.compose.material3.Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().testTag("exercise_note"),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text("My note", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
            Text(text.trim(), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}

@Composable
private fun Labeled(label: String, text: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

/** How to do it: a numbered list, each step's lines aligned beside its number. */
@Composable
private fun Steps(steps: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("exercise_steps")) {
        Text("Instructions", style = MaterialTheme.typography.titleMedium)
        steps.forEachIndexed { n, step ->
            Row(Modifier.semantics(mergeDescendants = true) {}) {
                Text(
                    "${n + 1}.",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.widthIn(min = 28.dp),
                )
                Text(step, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** What it is for and what to watch out for. */
@Composable
private fun Comment(text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.testTag("exercise_comment")) {
        Text("Comment", style = MaterialTheme.typography.titleMedium)
        Text(text.trim(), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * The exercise's videos, one at a time. "Report wrong video" asks for a note and tells whoever runs
 * the server.
 */
@Composable
private fun Videos(name: String, stored: ExerciseDetails, fresh: ExerciseDto?, baseUrl: String, snackbar: SnackbarHostState) {
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val media = (fresh?.media ?: stored.media).provided()
    var chosen by rememberSaveable(name) { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf(false) }
    if (media.isEmpty()) return
    val shown = chosen.coerceIn(media.indices)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ExerciseMedia(media, shown, { chosen = it }, baseUrl)
        TextButton(
            onClick = { reporting = true },
            enabled = !busy,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp),
            modifier = Modifier.testTag("report_video"),
        ) { Text("Report wrong video", style = MaterialTheme.typography.labelMedium) }
    }

    if (reporting) {
        var note by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { reporting = false },
            title = { Text("Report wrong video") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("The video for $name.", style = MaterialTheme.typography.bodyMedium)
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("What is wrong, or what it should show (optional)") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth().testTag("report_video_note"),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    reporting = false
                    busy = true
                    scope.launch {
                        val r = c.videos.report(name, media[shown].url, note)
                        busy = false
                        snackbar.showSnackbar(
                            when (r) {
                                is ApiResult.Ok -> "Thanks: reported"
                                is ApiResult.Offline -> "Can't reach the server, so nothing was reported. Try again when it can be reached."
                                is ApiResult.HttpError -> "Could not report the video: ${r.message}"
                            },
                        )
                    }
                }, modifier = Modifier.testTag("report_video_send")) { Text("Report") }
            },
            dismissButton = { TextButton(onClick = { reporting = false }) { Text("Cancel") } },
        )
    }
}
