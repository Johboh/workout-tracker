package dev.johboh.workouttracker.ui.history

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.data.health.HealthActivity
import dev.johboh.workouttracker.domain.time.FinishTimes
import dev.johboh.workouttracker.ui.common.Formats
import dev.johboh.workouttracker.ui.common.hasServer
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The history by month, then by day; newest first. Other apps' activities from Health Connect go in
 * between, without counting as workouts.
 */
object HistoryGrouping {
    sealed interface Item {
        val start: Long
        val key: String
    }
    data class Workout(val w: WorkoutEntity) : Item {
        override val start get() = w.start
        override val key get() = w.key
    }
    data class Activity(val a: HealthActivity) : Item {
        override val start get() = a.start
        override val key get() = "hc_${a.id}"
    }

    data class Day(val date: LocalDate, val items: List<Item>) {
        val workouts: List<WorkoutEntity> get() = items.filterIsInstance<Workout>().map { it.w }
        val activities: List<HealthActivity> get() = items.filterIsInstance<Activity>().map { it.a }
    }
    data class Month(val month: YearMonth, val days: List<Day>) {
        val count: Int get() = days.sumOf { it.workouts.size }
        val activities: Int get() = days.sumOf { it.activities.size }
    }

    private val monthFormat = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

    fun group(workouts: List<WorkoutEntity>, activities: List<HealthActivity> = emptyList(), zone: ZoneId = ZoneId.systemDefault()): List<Month> =
        (workouts.map(::Workout) + activities.map(::Activity)).sortedByDescending { it.start }
            .groupBy { Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate() }
            .map { (date, items) -> Day(date, items) }
            .groupBy { YearMonth.from(it.date) }
            .map { (month, days) -> Month(month, days) }

    fun label(m: Month): String = "${m.month.format(monthFormat)} · ${m.count} ${if (m.count == 1) "workout" else "workouts"}" +
        if (m.activities > 0) " · ${m.activities} ${if (m.activities == 1) "activity" else "activities"}" else ""
}

/** The history's search: every word somewhere in the name, the exercises or the comment. */
object HistorySearch {
    fun words(query: String): List<String> = query.lowercase().split(' ', ',').filter { it.isNotBlank() }

    fun matches(w: WorkoutEntity, words: List<String>): Boolean = all(words, w.exercises + w.name + w.comment.orEmpty())

    fun matches(a: HealthActivity, words: List<String>): Boolean = all(words, listOf(a.label, a.app))

    private fun all(words: List<String>, texts: List<String>): Boolean =
        words.all { word -> texts.any { word in it.lowercase() } }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HistoryList(
    workouts: List<WorkoutEntity>,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
    activities: List<HealthActivity> = emptyList(),
    /** In how many exercises each workout set a record, by its key. */
    records: Map<String, Int> = emptyMap(),
) {
    var query by rememberSaveable { mutableStateOf("") }
    val months = remember(workouts, activities, query) {
        val words = HistorySearch.words(query)
        HistoryGrouping.group(workouts.filter { HistorySearch.matches(it, words) }, activities.filter { HistorySearch.matches(it, words) })
    }
    LazyColumn(
        modifier = modifier.testTag("history_list"),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item(key = "search") { SearchBox(query) { query = it } }
        if (months.isEmpty()) {
            item(key = "none") {
                Text(
                    "No workout matches “${query.trim()}”.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp).testTag("history_no_match"),
                )
            }
        }
        months.forEach { m ->
            stickyHeader(key = "m_${m.month}") {
                Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        HistoryGrouping.label(m),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp).testTag("month_${m.month}"),
                    )
                }
            }
            m.days.forEach { day ->
                items(day.items, key = { it.key }) { item ->
                    val label = if (item == day.items.first()) day.date else null
                    when (item) {
                        is HistoryGrouping.Workout -> WorkoutCard(item.w, records[item.w.key] ?: 0, dayLabel = label, onClick = { onOpen(item.w.key) })
                        is HistoryGrouping.Activity -> ActivityRow(item.a, dayLabel = label)
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchBox(query: String, onQuery: (String) -> Unit) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        placeholder = { Text("Workout or exercise") },
        leadingIcon = { Icon(Icons.Outlined.Search, null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQuery(""); focus.clearFocus() }, modifier = Modifier.testTag("history_search_clear")) {
                    Icon(Icons.Outlined.Close, "Clear the search")
                }
            }
        },
        singleLine = true,
        shape = CircleShape,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("history_search"),
    )
}

/** The day, once per day, in a narrow column on the left. */
@Composable
private fun DayColumn(dayLabel: LocalDate?) {
    Column(Modifier.width(44.dp).padding(top = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (dayLabel != null) {
            Text(dayLabel.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("${dayLabel.dayOfMonth}", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        }
    }
}

/** Another app's activity: a quiet row, "Run · 06:10–06:52 · 42 min · Fitbit". */
@Composable
private fun ActivityRow(a: HealthActivity, dayLabel: LocalDate?) {
    Row(Modifier.padding(start = 8.dp, end = 12.dp, top = 2.dp, bottom = 2.dp)) {
        DayColumn(dayLabel)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp).testTag("activity_${a.id}")) {
            Text(a.label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${Formats.timeRange(a.start, a.end)} · ${FinishTimes.formatDuration(a.end - a.start)} · ${a.app}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun WorkoutCard(w: WorkoutEntity, records: Int, dayLabel: LocalDate?, onClick: () -> Unit) {
    val server = hasServer()
    Row(Modifier.padding(start = 8.dp, end = 12.dp, top = 4.dp, bottom = 4.dp)) {
        DayColumn(dayLabel)
        Card(
            onClick = onClick,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            modifier = Modifier.weight(1f).testTag("workout_${w.key}"),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(w.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (records > 0) {
                        Text(
                            if (records == 1) "🏆" else "🏆 $records",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.testTag("records_${w.key}").semantics {
                                contentDescription = if (records == 1) "A personal record" else "Personal records in $records exercises"
                            },
                        )
                    }
                }
                val duration = w.end?.let { " · " + FinishTimes.formatDuration(it - w.start) } ?: ""
                Text(
                    "${Formats.timeRange(w.start, w.end)}$duration · ${w.setCount} ${if (w.setCount == 1) "set" else "sets"}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    w.exercises.joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                sourceLabel(w, server)?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                }
            }
        }
    }
}

/** Where a workout came from, or that it is not on the [server] yet. */
fun sourceLabel(w: WorkoutEntity, server: Boolean = true): String? = when {
    w.source.imported -> "External app"
    !server -> null
    w.syncState == SyncState.Uploaded -> null
    w.syncState == SyncState.Failed -> "Upload failed"
    else -> "Not uploaded yet"
}
