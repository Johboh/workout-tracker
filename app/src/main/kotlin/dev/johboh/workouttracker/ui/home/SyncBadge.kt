package dev.johboh.workouttracker.ui.home

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.johboh.workouttracker.data.sync.SyncResult
import dev.johboh.workouttracker.data.sync.SyncStatus
import dev.johboh.workouttracker.ui.common.Formats

/** The sync state in the Home top bar. Tap to sync now. */
@Composable
fun SyncBadge(status: SyncStatus, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label: String
    val icon: @Composable () -> Unit
    val iconSize = AssistChipDefaults.IconSize
    when {
        status.running -> {
            label = "Syncing"
            icon = { CircularProgressIndicator(modifier = Modifier.size(iconSize), strokeWidth = 2.dp) }
        }
        status.lastResult == SyncResult.Offline -> {
            label = "Offline"
            icon = { Icon(Icons.Outlined.CloudOff, null, Modifier.size(iconSize)) }
        }
        status.lastResult is SyncResult.Failed -> {
            label = "Sync problem"
            icon = { Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(iconSize), tint = MaterialTheme.colorScheme.error) }
        }
        status.lastSyncAt != null -> {
            label = Formats.whenShort(status.lastSyncAt)
            icon = { Icon(Icons.Outlined.CloudDone, null, Modifier.size(iconSize)) }
        }
        else -> {
            label = "Not synced"
            icon = { Icon(Icons.Outlined.CloudSync, null, Modifier.size(iconSize)) }
        }
    }
    AssistChip(
        onClick = onClick,
        enabled = !status.running,
        label = { Text(label) },
        leadingIcon = icon,
        modifier = modifier.testTag("sync_badge"),
    )
}
