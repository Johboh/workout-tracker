package dev.johboh.workouttracker.ui.templates

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.repo.TemplateItem
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.stats.Estimate
import dev.johboh.workouttracker.ui.common.Formats
import dev.johboh.workouttracker.ui.common.hasServer

/**
 * Templates sorted by name, by when last started here, or by when a workout of it was last
 * completed ([completed]); those without a time come last, by name.
 */
fun sortTemplates(list: List<TemplateItem>, sort: String, completed: Map<String, Long> = emptyMap()): List<TemplateItem> {
    fun byTime(time: (TemplateItem) -> Long?) = list.sortedWith(
        compareByDescending<TemplateItem> { time(it) ?: Long.MIN_VALUE }.thenBy { it.template.name.lowercase() },
    )
    return when (sort) {
        SettingsStore.SORT_RECENT -> byTime { it.lastUsedAt }
        SettingsStore.SORT_COMPLETED -> byTime { completed[it.id] }
        else -> list.sortedBy { it.template.name.lowercase() }
    }
}

/**
 * When a workout of each template was last completed (its end, else its start), by template id:
 * logged workouts linked to it, or with its name (imported ones are linked by name only), and the
 * server's last carry-over.
 */
fun lastCompleted(templates: List<TemplateItem>, workouts: List<WorkoutEntity>): Map<String, Long> {
    fun key(name: String) = name.trim().lowercase()
    val byId = HashMap<String, Long>()
    val byName = HashMap<String, Long>()
    for (w in workouts) {
        val at = w.end ?: w.start
        w.templateId?.let { id -> byId.merge(id, at, ::maxOf) }
        byName.merge(key(w.name), at, ::maxOf)
    }
    return templates.mapNotNull { t ->
        listOfNotNull(byId[t.id], byName[key(t.template.name)], Formats.isoMs(t.template.lastDone)).maxOrNull()?.let { t.id to it }
    }.toMap()
}

fun summary(t: Template): String {
    val exercises = t.blocks.sumOf { it.exercises.size }
    val sets = t.blocks.sumOf { b -> b.exercises.sumOf { it.sets.size } }
    return "$exercises ${if (exercises == 1) "exercise" else "exercises"} · $sets sets"
}

/** "≈ 1 h 10 min · last done Mon 14 Dec"; sorted by when last started here, that date instead. */
fun rowLine(item: TemplateItem, sort: String, completedAt: Long?, estimateMs: Long?): String = listOfNotNull(
    estimateMs?.let(Estimate::short),
    if (sort == SettingsStore.SORT_RECENT) item.lastUsedAt?.let { "last started ${Formats.day(it)}" }
    else completedAt?.let { "last done ${Formats.day(it)}" },
).joinToString(" · ").ifEmpty { summary(item.template) }

@Composable
fun TemplateList(
    items: List<TemplateItem>,
    sort: String,
    onSort: (String) -> Unit,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
    completed: Map<String, Long> = emptyMap(),
    /** About how long each takes, by its id. */
    estimates: Map<String, Long> = emptyMap(),
    /** Cards above the list. */
    header: @Composable ColumnScope.() -> Unit = {},
) {
    val server = hasServer()
    // Room below the last one for the Start button.
    LazyColumn(modifier.testTag("template_list"), contentPadding = PaddingValues(bottom = 96.dp)) {
        item(key = "header") {
            // Never without a height: the list skips an item of none, holds on to the next one, and the cards that
            // come a moment later end up above the top.
            Column(
                Modifier.padding(horizontal = 16.dp).heightIn(min = 1.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = header,
            )
        }
        item(key = "sort") {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = sort == SettingsStore.SORT_NAME, onClick = { onSort(SettingsStore.SORT_NAME) }, label = { Text("By name") })
                FilterChip(selected = sort == SettingsStore.SORT_RECENT, onClick = { onSort(SettingsStore.SORT_RECENT) }, label = { Text("Recently used") })
                FilterChip(
                    selected = sort == SettingsStore.SORT_COMPLETED,
                    onClick = { onSort(SettingsStore.SORT_COMPLETED) },
                    label = { Text("Recently completed") },
                    modifier = Modifier.testTag("sort_completed"),
                )
            }
        }
        items(sortTemplates(items, sort, completed), key = { it.id }) { item ->
            Column(
                Modifier.fillMaxWidth().clickable { onOpen(item.id) }.padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag("template_${item.template.name}"),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(item.template.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(rowLine(item, sort, completed[item.id], estimates[item.id]), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    item.template.blocks.flatMap { b -> b.exercises.map { it.exercise } }.distinct().joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.pending && server) {
                    Text("Not uploaded yet", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        }
    }
}

/** No templates: offer the import from history (when there is one) and an empty start. */
@Composable
fun NoTemplates(canImport: Boolean, waitForSync: Boolean, onImport: () -> Unit, onCreate: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("No workouts yet", style = MaterialTheme.typography.titleLarge)
        Text(
            if (canImport) "Import the workouts you have logged before, or build one from scratch."
            else if (!waitForSync) "Build a workout from scratch. If you have logged workouts in another app, you can import them from a file in Settings → Import and export."
            else "Build a workout from scratch. Once the app has synced with your server, you can also import the workouts you have logged before.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (canImport) Button(onClick = onImport, modifier = Modifier.testTag("import_templates")) { Text("Import your workouts") }
        OutlinedButton(onClick = onCreate, modifier = Modifier.testTag("create_template")) { Text("Create a workout") }
    }
}
