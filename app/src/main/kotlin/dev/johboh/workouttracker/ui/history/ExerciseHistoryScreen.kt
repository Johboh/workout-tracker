package dev.johboh.workouttracker.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.repo.SessionStarter
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.stats.Progress
import dev.johboh.workouttracker.domain.stats.Stats
import dev.johboh.workouttracker.ui.common.Formats
import dev.johboh.workouttracker.ui.common.Values

/**
 * Every time an exercise was done, newest first, with the best figures, the progress over time and
 * the records (the heaviest set per number of reps) on top.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExerciseHistoryScreen(name: String, onBack: () -> Unit, onOpenWorkout: ((String) -> Unit)?) {
    val c = LocalContext.current.container
    val sessions by produceState<List<Pair<String, List<Entry>>>?>(null, name) { value = c.history.exerciseHistoryByWorkout(name) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        val list = sessions
        if (list == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        if (list.isEmpty()) {
            Text("You have not logged this exercise yet.", modifier = Modifier.padding(padding).padding(24.dp).testTag("exercise_history_empty"))
            return@Scaffold
        }
        val all = list.flatMap { it.second }
        val fields = Field.entries.filter { f -> all.any { has(it, f) } }
        val working = all.filter { !it.warmup }
        val heaviest = working.mapNotNull(Stats::load).maxOrNull()
        val mostReps = working.mapNotNull { it.reps }.maxOrNull()
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).testTag("exercise_history"),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                        Best("Workouts", "${list.size}")
                        heaviest?.takeIf { it > 0 }?.let { Best("Heaviest", "${Values.number(it)} kg") }
                        mostReps?.takeIf { it > 0 }?.let { Best("Most reps", "$it") }
                    }
                }
            }
            // The progress over time, and the heaviest set for each number of reps.
            val series = Progress.series(list)
            if (series != null && series.points.size >= 2) item(key = "progress") {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.fillMaxWidth()) {
                    ProgressChart(series, Modifier.padding(12.dp))
                }
            }
            val records = if (series?.metric == Progress.Metric.E1rm || series?.metric == Progress.Metric.Heaviest) Progress.records(list) else emptyList()
            if (records.isNotEmpty()) item(key = "records") {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.fillMaxWidth()) {
                    RecordsTable(records, Modifier.padding(12.dp))
                }
            }
            items(list, key = { it.first }) { (key, entries) ->
                Card(
                    onClick = { onOpenWorkout?.invoke(key) },
                    enabled = onOpenWorkout != null,
                    // From a workout they cannot be opened, but are still read.
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        disabledContentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val first = entries.first()
                        Text("${Formats.day(first.start)} · ${first.workout}", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        var n = 0
                        entries.forEach { e ->
                            Row {
                                Text(if (e.warmup) "W" else "${++n}", modifier = Modifier.width(28.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(Values.describe(SessionStarter.valuesOf(e), fields), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun has(e: Entry, f: Field): Boolean = when (f) {
    Field.Weight -> e.weight != null
    Field.Bodyweight -> false
    Field.ExtraWeight -> e.extraWeight != null
    Field.DistanceKM -> e.distanceKM != null
    Field.DistanceM -> e.distanceM != null
    Field.Reps -> e.reps != null
    Field.Rpm -> e.rpm != null
    Field.TimePer500 -> e.timePer500 != null
    Field.Calories -> e.calories != null
    Field.HeartRate -> e.heartRate != null
    Field.Time -> e.time != null
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Best(label: String, value: String) {
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
