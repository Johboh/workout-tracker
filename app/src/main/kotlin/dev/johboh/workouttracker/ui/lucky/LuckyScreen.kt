package dev.johboh.workouttracker.ui.lucky

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.lucky.Lucky
import dev.johboh.workouttracker.data.lucky.LuckyRepo
import dev.johboh.workouttracker.data.lucky.LuckyWorkout
import dev.johboh.workouttracker.data.repo.SessionStarter
import dev.johboh.workouttracker.domain.model.SBlock
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.stats.Muscles
import dev.johboh.workouttracker.domain.template.TemplateValidator
import dev.johboh.workouttracker.ui.common.Formats
import dev.johboh.workouttracker.ui.muscles.BodyFigureImage
import dev.johboh.workouttracker.ui.muscles.MuscleLegend
import dev.johboh.workouttracker.ui.templates.ExerciseSetRows
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class LuckyViewModel(repo: LuckyRepo) : ViewModel() {
    val lucky = LuckyController(repo::generate, viewModelScope).also { it.open() }
}

/**
 * "I feel lucky": a workout the server generates from the history each time it opens. Nothing
 * is stored unless the user saves it as one of their workouts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LuckyScreen(onBack: () -> Unit, onInfo: (String) -> Unit, onSaved: (String) -> Unit) {
    val c = LocalContext.current.container
    val vm: LuckyViewModel = viewModel { LuckyViewModel(c.lucky) }
    val lucky = vm.lucky
    val state by lucky.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val w = state.workout
    val busy = state.working != null

    LaunchedEffect(state.message) {
        state.message?.let { snackbar.showSnackbar(it); lucky.messageShown() }
    }
    // The blocks with each exercise's fields, for showing the sets as everywhere else.
    val blocks by produceState<List<SBlock>?>(null, w) {
        value = w?.let { SessionFactory.fromTemplate(it.template(), null, "preview", 0, 0.0, c.exercises.lookup()).blocks }
    }
    val base by produceState<String?>(null) { value = c.settings.serverUrl.first() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(Lucky.NAME) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = lucky::shuffle, enabled = w != null && !busy, modifier = Modifier.testTag("lucky_shuffle")) {
                        Icon(Icons.Filled.Shuffle, "Shuffle")
                    }
                },
            )
        },
        bottomBar = {
            if (w != null) {
                Surface(tonalElevation = 3.dp) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val t = w.template(name = "${Lucky.NAME} ${Formats.shortDay(c.clock.now())}", fixed = false)
                                    val problems = TemplateValidator.validate(t)
                                    if (problems.isNotEmpty()) {
                                        snackbar.showSnackbar(problems.first())
                                    } else {
                                        val id = c.templates.save(null, t)
                                        c.syncScheduler.request()
                                        onSaved(id)
                                    }
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.weight(1f).testTag("lucky_save"),
                        ) { Text("Save as my workout") }
                        Button(
                            onClick = {
                                scope.launch {
                                    // The session gate opens the workout once it exists.
                                    when (c.starter.fromGenerated(w.template())) {
                                        SessionStarter.Result.AlreadyRunning -> snackbar.showSnackbar("Finish or discard the workout in progress first")
                                        else -> Unit
                                    }
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.weight(1f).testTag("lucky_start"),
                        ) { Icon(Icons.Filled.PlayArrow, null); Text(" Start") }
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Controls(state.familiarity, state.count, lucky)
            if (state.working == LuckyWork.All) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("lucky_loading"))
            state.error?.let { e ->
                Text(e, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("lucky_error"))
                if (!busy) OutlinedButton(onClick = lucky::retry, modifier = Modifier.testTag("lucky_retry")) { Text("Try again") }
            }
            if (w != null) Workout(w, blocks, state.working, onInfo, lucky)
            val body = w?.body
            if (body != null && base != null) {
                Text("Muscles this works", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
                BodyFigureImage(base + body, "Muscles this works", Modifier.fillMaxWidth().widthIn(max = 420.dp).testTag("lucky_body"))
                MuscleLegend(Muscles.STRENGTH)
            }
        }
    }
}

@Composable
private fun Controls(familiarity: Int, count: Int, lucky: LuckyController) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("New", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = familiarity.toFloat(),
                    onValueChange = { lucky.setFamiliarity(it.toInt()) },
                    onValueChangeFinished = lucky::familiarityDone,
                    valueRange = 0f..100f,
                    steps = 19,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp).testTag("lucky_familiarity")
                        .semantics { contentDescription = "Familiar or new" },
                )
                Text("Familiar", style = MaterialTheme.typography.labelLarge)
            }
            Text(
                Lucky.familiarityText(count, familiarity),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("lucky_familiarity_text"),
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                Text("Exercises", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(end = 16.dp))
                SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                    val counts = Lucky.COUNTS.toList()
                    counts.forEachIndexed { i, n ->
                        SegmentedButton(
                            selected = n == count,
                            onClick = { lucky.setCount(n) },
                            shape = SegmentedButtonDefaults.itemShape(i, counts.size),
                            modifier = Modifier.testTag("lucky_count_$n"),
                        ) { Text("$n") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Workout(w: LuckyWorkout, blocks: List<SBlock>?, working: LuckyWork?, onInfo: (String) -> Unit, lucky: LuckyController) {
    w.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    w.short?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.testTag("lucky_short")) }
    val offset = if (w.row != null) 1 else 0
    w.row?.let { r ->
        Part(
            name = r.block.exercises.firstOrNull()?.exercise.orEmpty(),
            block = blocks?.getOrNull(0),
            reason = r.reason,
            plan = null,
            familiar = null,
            again = "Another distance",
            tag = "lucky_row",
            working = working == LuckyWork.Row,
            enabled = working == null,
            onAgain = lucky::anotherRow,
            onInfo = onInfo,
        )
    }
    w.picks.forEachIndexed { i, p ->
        Part(
            name = p.exercise,
            block = blocks?.getOrNull(i + offset),
            reason = p.reason,
            plan = p.plan,
            familiar = p.familiar,
            again = "Replace ${p.exercise}",
            tag = "lucky_pick_$i",
            working = working == LuckyWork.Pick(i),
            enabled = working == null,
            onAgain = { lucky.replace(i) },
            onInfo = onInfo,
        )
    }
}

/** The row or one pick: name (opens the info page), chip, why, how its sets were set, the sets, and ↻. */
@Composable
private fun Part(
    name: String,
    block: SBlock?,
    reason: String,
    plan: String?,
    familiar: String?,
    again: String,
    tag: String,
    working: Boolean,
    enabled: Boolean,
    onAgain: () -> Unit,
    onInfo: (String) -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.fillMaxWidth().testTag(tag)) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { onInfo(name) }, contentPadding = PaddingValues(0.dp), modifier = Modifier.weight(1f, fill = false)) {
                        Text(name, style = MaterialTheme.typography.titleMedium)
                    }
                    when (familiar) {
                        Lucky.NEW -> Tag("New", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
                        Lucky.DONE_BEFORE -> Tag("Not done lately", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                }
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    if (working) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    } else {
                        IconButton(onClick = onAgain, enabled = enabled, modifier = Modifier.testTag("${tag}_again")) { Icon(Icons.Filled.Refresh, again) }
                    }
                }
            }
            Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (reason.isNotBlank()) {
                    Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("${tag}_reason"))
                }
                if (!plan.isNullOrBlank()) {
                    Text(plan, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("${tag}_plan"))
                }
                block?.exercises?.forEach { ex -> ExerciseSetRows(block, ex) }
            }
        }
    }
}

@Composable
private fun Tag(text: String, container: Color, content: Color) {
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(8.dp)) {
        Text(text, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
    }
}
