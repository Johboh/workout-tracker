package dev.johboh.workouttracker.ui.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.johboh.workouttracker.AppContainer
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.db.OutboxEntity
import dev.johboh.workouttracker.data.db.OutboxKind
import dev.johboh.workouttracker.data.sync.SyncResult
import dev.johboh.workouttracker.data.sync.SyncStatus
import dev.johboh.workouttracker.ui.common.Formats
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** One waiting change, with what it is about in words. */
data class Pending(val item: OutboxEntity, val title: String)

/** The outbox, named: "Upload workout “Power & EMOM”". */
fun pendingChanges(c: AppContainer): Flow<List<Pending>> = c.database.outbox().observeAll().map { items ->
    items.map { item ->
        val name = when (item.kind) {
            OutboxKind.PutWorkout, OutboxKind.DeleteWorkout -> c.database.workouts().get(item.key)?.name
            OutboxKind.PutTemplate, OutboxKind.DeleteTemplate -> c.database.templates().get(item.key)?.name
        }
        val what = when (item.kind) {
            OutboxKind.PutWorkout -> "Upload workout"
            OutboxKind.DeleteWorkout -> "Delete workout"
            OutboxKind.PutTemplate -> "Upload saved workout"
            OutboxKind.DeleteTemplate -> "Delete saved workout"
        }
        Pending(item, if (name != null) "$what “$name”" else what)
    }
}

/** What is waiting for the server, what was refused and why, and Sync now. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncStatusScreen(onBack: () -> Unit) {
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val status by c.syncEngine.status.collectAsStateWithLifecycle(SyncStatus(false, null, null))
    val pending by remember { pendingChanges(c) }.collectAsStateWithLifecycle(emptyList())

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sync status") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).testTag("sync_status"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(lastSync(status), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("sync_last"))
                    (status.lastResult as? SyncResult.Failed)?.let {
                        Text(it.message, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("sync_error"))
                    }
                    if (status.lastResult == SyncResult.Offline) {
                        Text(
                            "The server could not be reached. Your changes wait here until it can be.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(onClick = { c.syncScheduler.syncNow() }, enabled = !status.running, modifier = Modifier.testTag("sync_status_now")) {
                        Text(if (status.running) "Syncing…" else "Sync now")
                    }
                }
            }
            if (pending.isEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.CloudDone, null, tint = MaterialTheme.colorScheme.primary)
                        Text("Everything is on the server.", modifier = Modifier.testTag("sync_all_done"))
                    }
                }
            } else {
                item { Text("Waiting for the server", style = MaterialTheme.typography.titleMedium) }
                items(pending, key = { it.item.id }) { p ->
                    val blocked = p.item.blocked
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (blocked) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                        modifier = Modifier.fillMaxWidth().testTag("pending_${p.item.id}"),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(if (blocked) Icons.Outlined.ErrorOutline else Icons.Outlined.CloudUpload, null)
                                Text(p.title, style = MaterialTheme.typography.titleSmall)
                            }
                            Text(
                                when {
                                    blocked -> "Refused by the server. It stays here until you try again."
                                    p.item.attempts == 0 -> "Queued ${Formats.whenShort(p.item.createdAt)}."
                                    else -> "Tried ${p.item.attempts} ${if (p.item.attempts == 1) "time" else "times"}; it is tried again on the next sync."
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                            p.item.lastError?.takeIf { blocked || it != "offline" }?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("pending_error_${p.item.id}"))
                            }
                            if (blocked) {
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        c.database.outbox().unblock(p.item.id)
                                        c.syncScheduler.syncNow()
                                    }
                                }, modifier = Modifier.testTag("retry_${p.item.id}")) { Text("Try again") }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun lastSync(s: SyncStatus): String = when {
    s.running -> "Syncing now…"
    s.lastSyncAt != null -> "Last complete sync: ${Formats.day(s.lastSyncAt)} ${Formats.time(s.lastSyncAt)}"
    else -> "Not synced yet."
}
