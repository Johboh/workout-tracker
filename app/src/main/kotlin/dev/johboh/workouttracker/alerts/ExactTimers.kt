package dev.johboh.workouttracker.alerts

import android.app.AlarmManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.johboh.workouttracker.container
import kotlinx.coroutines.launch

/**
 * May a timer sound on the exact second while the app is not on the screen? The app from GitHub always may. In the one
 * from Google Play the user has to allow it ("Alarms & reminders"); until then Android can hold the sound back.
 */
object ExactTimers {
    fun allowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() != false

    /** Android's page where it is allowed. */
    fun open(context: Context) {
        if (Build.VERSION.SDK_INT < 31) return
        try {
            context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
        } catch (_: ActivityNotFoundException) {
            // A device without that page: the timers stay as they are.
        }
    }
}

/** [ExactTimers.allowed], looked at again when the user comes back from Android's settings. */
@Composable
fun exactTimersAllowed(): Boolean {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(ExactTimers.allowed(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = ExactTimers.allowed(context) }
    return allowed
}

/** Asks once, when a timer [runs] for the first time. Later it is in the settings, under Timers and sounds. */
@Composable
fun AskForExactTimers(runs: Boolean) {
    val context = LocalContext.current
    val settings = context.container.settings
    val asked by settings.exactTimersAsked.collectAsStateWithLifecycle(true)
    val scope = rememberCoroutineScope()
    if (!runs || asked || exactTimersAllowed()) return
    fun done() = scope.launch { settings.setExactTimersAsked() }
    AlertDialog(
        onDismissRequest = { done() },
        modifier = Modifier.testTag("exact_timers_dialog"),
        title = { Text("Let the timers sound on time?") },
        text = {
            Text(
                "When the screen is off, Android can hold back the sound of a timer. If you allow alarms and reminders " +
                    "for Workout Tracker, you hear it on the second.",
            )
        },
        confirmButton = {
            TextButton(onClick = { done(); ExactTimers.open(context) }, modifier = Modifier.testTag("exact_timers_allow")) { Text("Open settings") }
        },
        dismissButton = { TextButton(onClick = { done() }, modifier = Modifier.testTag("exact_timers_later")) { Text("Not now") } },
    )
}
