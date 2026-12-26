package dev.johboh.workouttracker.ui.workout

import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.BluetoothConnected
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material.icons.outlined.SignalCellularAlt1Bar
import androidx.compose.material.icons.outlined.SignalCellularAlt2Bar
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.rower.RowerClient.Status
import dev.johboh.workouttracker.domain.rower.Erg
import dev.johboh.workouttracker.domain.rower.FoundMonitor
import dev.johboh.workouttracker.domain.rower.FoundMonitors.isSame
import dev.johboh.workouttracker.domain.rower.RowerPiece
import dev.johboh.workouttracker.ui.common.Values

/**
 * A Concept2 monitor for an exercise done on one ([Erg]): connect, see the piece as
 * it goes, and its end fills the next set by itself ([dev.johboh.workouttracker.data.rower.RowerLink]).
 * Only on phones with Bluetooth Low Energy.
 */
@Composable
fun RowerPanel(exerciseId: Long, erg: Erg) {
    val context = LocalContext.current
    val hasBle = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) }
    if (!hasBle) return
    val link = context.container.rowerLink
    val status by link.rower.status.collectAsStateWithLifecycle()
    val linked by link.linked.collectAsStateWithLifecycle()
    val linkedErg by link.erg.collectAsStateWithLifecycle()
    val piece by link.rower.piece.collectAsStateWithLifecycle()
    val found by link.rower.found.collectAsStateWithLifecycle()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.all { it }) link.link(exerciseId, erg) else link.rower.fail("Bluetooth permission is needed to find the monitor")
    }
    fun connect() = if (link.rower.hasPermission()) link.link(exerciseId, erg) else ask.launch(link.rower.permissions)

    val here = linked == exerciseId
    val modifier = Modifier.padding(horizontal = 16.dp)
    when {
        // Used for another exercise: one tap moves it here. Not from a rower to a Ski Erg: that is another monitor.
        !here && status is Status.Connected && linkedErg == erg -> AssistChip(
            onClick = { link.link(exerciseId, erg) },
            label = { Text("Use the ${erg.short} here") },
            leadingIcon = { Icon(Icons.Outlined.BluetoothConnected, null, Modifier.size(16.dp)) },
            modifier = modifier.testTag("rower_here_$exerciseId"),
        )
        !here || status is Status.Off -> AssistChip(
            onClick = ::connect,
            label = { Text("Connect Concept2") },
            leadingIcon = { Icon(Icons.Outlined.Bluetooth, null, Modifier.size(16.dp)) },
            modifier = modifier.testTag("rower_connect_$exerciseId"),
        )
        status is Status.Failed -> Line(modifier.testTag("rower_failed_$exerciseId")) {
            Text(
                (status as Status.Failed).message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = ::connect, modifier = Modifier.testTag("rower_retry_$exerciseId")) { Text("Try again") }
            TextButton(onClick = link::unlink) { Text("Close") }
        }
        status is Status.Connected -> Column(modifier.fillMaxWidth().testTag("rower_live_$exerciseId")) {
            Line {
                Icon(Icons.Outlined.BluetoothConnected, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Text(
                    describe((status as Status.Connected).monitor.name, piece, erg),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).testTag("rower_line_$exerciseId"),
                )
            }
            Line {
                Text(
                    if (found) "This was on the monitor already. Did you ${erg.verb} it now?" else "The next set fills in when the piece ends",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                val fill = Modifier.testTag("rower_fill_$exerciseId")
                if (found) {
                    Button(onClick = { link.fillNow() }, modifier = fill) { Text("Fill set") }
                } else {
                    TextButton(onClick = { link.fillNow() }, enabled = piece.started, modifier = fill) { Text("Fill set") }
                }
                TextButton(onClick = link::unlink, modifier = Modifier.testTag("rower_disconnect_$exerciseId")) { Text("Disconnect") }
            }
        }
        status is Status.Reconnecting -> Line(modifier.testTag("rower_reconnecting_$exerciseId")) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(
                if (piece.started && !piece.finished) {
                    "Connection lost, reconnecting… Keep going, and leave the result on the monitor: the set fills in from there."
                } else {
                    "The monitor is asleep or out of reach. It reconnects when it wakes."
                },
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = link::unlink) { Text("Cancel") }
        }
        // Scanning, connecting, or asking which one (RowerChoice).
        else -> Line(modifier.testTag("rower_searching_$exerciseId")) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(
                when (val s = status) {
                    is Status.Connecting -> "Connecting to ${s.name}…"
                    is Status.Choosing -> which(erg)
                    is Status.Scanning -> s.found?.let { "Found $it, checking for more…" } ?: LOOKING
                    else -> LOOKING
                },
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = link::unlink) { Text("Cancel") }
        }
    }
}

/** "Which rowing machine?", "Which Bike Erg?" */
private fun which(erg: Erg) = "Which ${if (erg == Erg.Row) "rowing machine" else erg.title}?"

private const val LOOKING = "Looking for a PM5… wake the monitor"

/**
 * Asks which monitor to connect to when several are awake nearby. For the workout screen itself:
 * the exercise it is for may have been scrolled away by then.
 */
@Composable
fun RowerChoice() {
    val link = LocalContext.current.container.rowerLink
    val status by link.rower.status.collectAsStateWithLifecycle()
    val last by link.lastUsed.collectAsStateWithLifecycle()
    val erg by link.erg.collectAsStateWithLifecycle()
    val monitors = (status as? Status.Choosing)?.monitors ?: return
    AlertDialog(
        onDismissRequest = link::unlink,
        title = { Text(which(erg)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("rower_choice")) {
                Text(
                    if (monitors.size > 1) {
                        "${monitors.size} are awake nearby. The number is the monitor's serial number; the one you sit at usually has the strongest signal."
                    } else {
                        "The one you were connected to was not found, but this one is awake nearby."
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                monitors.forEach { m ->
                    val used = last?.let { m.isSame(it) } == true
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { link.rower.choose(m.address) }
                            .heightIn(min = 56.dp).padding(vertical = 8.dp).testTag("rower_pick_${m.address}"),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            when (m.signal) {
                                FoundMonitor.Signal.Strong -> Icons.Outlined.SignalCellularAlt
                                FoundMonitor.Signal.Good -> Icons.Outlined.SignalCellularAlt2Bar
                                FoundMonitor.Signal.Weak -> Icons.Outlined.SignalCellularAlt1Bar
                            },
                            null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column(Modifier.weight(1f)) {
                            Text(m.name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                            Text((if (used) "Last used · " else "") + "${m.signal} signal", style = MaterialTheme.typography.bodyMedium)
                        }
                        if (used) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = link::unlink, modifier = Modifier.testTag("rower_choice_cancel")) { Text("Cancel") } },
    )
}

@Composable
private fun Line(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) = Row(
    modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
    content = content,
)

/** "PM5 430123456 · 1 234 m · 4:12 · 1:58 /500m · 24 spm", or "… · ready" before the first stroke. */
internal fun describe(name: String, p: RowerPiece, erg: Erg): String {
    if (!p.started) return "$name · ready, start ${erg.doing}"
    val parts = mutableListOf(name, "${Math.round(p.distanceM)} m", Values.duration(p.elapsedSec.toInt()))
    p.paceSec(erg.paceM)?.let { parts += "${Values.duration(Math.round(it).toInt())} /${erg.paceM}m" }
    (p.additional?.strokeRate?.takeIf { it > 0 } ?: p.averageStrokeRate)?.let { parts += "$it ${erg.rate}" }
    if (p.finished) parts += "done"
    return parts.joinToString(" · ")
}
