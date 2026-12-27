package dev.johboh.workouttracker.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.ListAlt
import dev.johboh.workouttracker.data.chat.SyncedChatWorkouts
import dev.johboh.workouttracker.ui.chat.ChatPane
import dev.johboh.workouttracker.ui.chat.ChatTopBar
import dev.johboh.workouttracker.ui.chat.ChatViewModel
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.johboh.workouttracker.R
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.repo.Training
import dev.johboh.workouttracker.domain.stats.Estimate
import dev.johboh.workouttracker.ui.common.Formats
import dev.johboh.workouttracker.ui.common.hasServer
import dev.johboh.workouttracker.ui.history.HistoryList
import dev.johboh.workouttracker.ui.muscles.ReadinessCard
import dev.johboh.workouttracker.ui.templates.NoTemplates
import dev.johboh.workouttracker.ui.templates.TemplateList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.filled.PlayArrow

private enum class HomeTab(val label: String, val icon: ImageVector) {
    Workouts("Workouts", Icons.AutoMirrored.Outlined.ListAlt),
    History("History", Icons.Outlined.History),
    Chat("Chat", Icons.AutoMirrored.Outlined.Chat),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenSettings: () -> Unit,
    onOpenTemplate: (String) -> Unit,
    onNewTemplate: () -> Unit,
    onImport: () -> Unit,
    onStartEmpty: () -> Unit,
    onStartTemplate: (String) -> Unit,
    onOpenWorkout: (String) -> Unit,
    onOpenSyncStatus: () -> Unit,
    onLucky: () -> Unit,
) {
    val context = LocalContext.current
    val vm: HomeViewModel = viewModel {
        val c = context.container
        HomeViewModel(c.database.outbox(), c.history, c.templates, c.exercises, c.muscles, c.settings, c.syncEngine, c.syncScheduler)
    }
    val sync by vm.sync.collectAsStateWithLifecycle()
    val workouts by vm.workouts.collectAsStateWithLifecycle()
    val activities by LocalContext.current.container.healthActivities.items.collectAsStateWithLifecycle()
    val templates by vm.templates.collectAsStateWithLifecycle()
    val completed by vm.completed.collectAsStateWithLifecycle()
    val sort by vm.sort.collectAsStateWithLifecycle()
    val nextUp by vm.nextUp.collectAsStateWithLifecycle()
    val estimates by vm.estimates.collectAsStateWithLifecycle()
    val readiness by vm.readiness.collectAsStateWithLifecycle()
    val refused by vm.refused.collectAsStateWithLifecycle()
    val server = hasServer()
    var tab by rememberSaveable { mutableStateOf(HomeTab.Workouts) }
    // The chat needs the server: gone with it.
    if (!server && tab == HomeTab.Chat) tab = HomeTab.Workouts
    // Kept with Home, so an answer goes on arriving while another tab is shown.
    val chatVm: ChatViewModel = viewModel {
        val c = context.container
        ChatViewModel(c.chat, SyncedChatWorkouts(c.templates, c.syncEngine), c.settings)
    }
    Scaffold(
        topBar = {
            if (tab == HomeTab.Chat) ChatTopBar(chatVm, onOpenSettings) else TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    if (server) SyncBadge(sync, onClick = vm::syncNow)
                    IconButton(onClick = onOpenSettings, modifier = Modifier.testTag("open_settings")) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
        floatingActionButton = {
            if (tab == HomeTab.Workouts && templates != null) {
                StartMenu(onStartEmpty, onLucky.takeIf { server }, onNewTemplate)
            }
        },
        bottomBar = {
            NavigationBar {
                HomeTab.entries.filter { server || it != HomeTab.Chat }.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Icon(t.icon, contentDescription = null) },
                        label = { Text(t.label) },
                        modifier = Modifier.testTag("tab_${t.name.lowercase()}"),
                    )
                }
            }
        },
    ) { padding ->
        val modifier = Modifier.padding(padding).let { m ->
            if (refused > 0) m.padding(top = 56.dp) else m
        }
        if (refused > 0) {
            androidx.compose.material3.Surface(
                onClick = onOpenSyncStatus,
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.padding(padding).fillMaxWidth().height(56.dp).testTag("refused_banner"),
            ) {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Outlined.ErrorOutline, null, tint = MaterialTheme.colorScheme.onErrorContainer)
                    Text(
                        if (refused == 1) "The server refused a change. Tap to see why." else "The server refused $refused changes. Tap to see why.",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }
        when (tab) {
            HomeTab.Workouts -> when {
                templates == null -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                templates!!.isEmpty() -> NoTemplates(
                    // Without a server: once there are workouts, from a file.
                    canImport = if (server) sync.lastSyncAt != null else !workouts.isNullOrEmpty(),
                    waitForSync = server,
                    onImport = onImport,
                    onCreate = onNewTemplate,
                    modifier = modifier,
                )
                else -> TemplateList(templates!!, sort, vm::setSort, onOpenTemplate, modifier.fillMaxSize(), completed, estimates) {
                    nextUp?.let { NextUpCard(it, it.next?.let { n -> estimates[n.templateId] }, onOpenTemplate, onStartTemplate) }
                    readiness?.let { ReadinessCard(it) }
                }
            }
            HomeTab.History -> when {
                workouts == null -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                workouts!!.isEmpty() -> EmptyState(
                    icon = Icons.Outlined.History,
                    title = "No history yet",
                    body = "Finished workouts will be listed here. " +
                        if (server) "They arrive with the first sync." else "You can also import earlier ones from a file, in Settings → Import and export.",
                    modifier = modifier,
                )
                else -> {
                    val records by vm.records.collectAsStateWithLifecycle()
                    HistoryList(workouts!!, onOpenWorkout, modifier.fillMaxSize(), activities, records)
                }
            }
            HomeTab.Chat -> ChatPane(
                chatVm,
                if (refused > 0) androidx.compose.foundation.layout.PaddingValues(
                    top = padding.calculateTopPadding() + 56.dp,
                    bottom = padding.calculateBottomPadding(),
                ) else padding,
                onOpenTemplate,
            )
        }
    }
}

@Composable
private fun EmptyState(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** One button for what is not in the list: an empty workout, a generated one, or a new saved one. */
@Composable
private fun StartMenu(onStartEmpty: () -> Unit, onLucky: (() -> Unit)?, onNewTemplate: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ExtendedFloatingActionButton(
            onClick = { open = true },
            // The button hides its text from screen readers: the icon says it.
            icon = { Icon(Icons.Filled.PlayArrow, "Start") },
            text = { Text("Start") },
            modifier = Modifier.testTag("start_menu"),
        )
        DropdownMenu(open, onDismissRequest = { open = false }) {
            @Composable
            fun item(text: String, icon: ImageVector, tag: String, onClick: () -> Unit) = DropdownMenuItem(
                text = { Text(text) },
                leadingIcon = { Icon(icon, null) },
                onClick = { open = false; onClick() },
                modifier = Modifier.testTag(tag),
            )
            item("Empty workout", Icons.Filled.PlayArrow, "start_empty", onStartEmpty)
            // Not a saved workout: generated each time it opens, so it is here, not a list entry.
            if (onLucky != null) item("I feel lucky", Icons.Outlined.Casino, "lucky_fab", onLucky)
            HorizontalDivider()
            item("Create a saved workout", Icons.Filled.Add, "new_template", onNewTemplate)
        }
    }
}

/** "Up next" (the rotation's next workout, or the regular done longest ago) with Start, and this week. */
@Composable
private fun NextUpCard(n: NextUp, estimateMs: Long?, onOpen: (String) -> Unit, onStart: (String) -> Unit) {
    val next = n.next
    Card(
        onClick = { next?.let { onOpen(it.templateId) } },
        enabled = next != null,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            disabledContainerColor = MaterialTheme.colorScheme.primaryContainer,
            disabledContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        modifier = Modifier.fillMaxWidth().testTag("up_next"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (next != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Up next", style = MaterialTheme.typography.labelMedium)
                        Text(next.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val about = listOfNotNull(estimateMs?.let(Estimate::short), next.lastDoneAt?.let { "last done ${Formats.day(it)}" })
                        if (about.isNotEmpty()) Text(about.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    }
                    Button(onClick = { onStart(next.templateId) }, modifier = Modifier.testTag("up_next_start")) { Text("Start") }
                }
            }
            Text(Training.weekText(n.week), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("this_week"))
        }
    }
}
