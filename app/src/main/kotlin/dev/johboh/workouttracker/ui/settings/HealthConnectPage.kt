package dev.johboh.workouttracker.ui.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.health.HealthConnectGateway
import dev.johboh.workouttracker.data.health.HealthSync
import dev.johboh.workouttracker.health.HealthPrivacyActivity
import kotlinx.coroutines.launch

/**
 * Settings → Health Connect: write the workouts logged here as exercise sessions. Turning that on
 * asks Health Connect for permission to write exercise sessions; each extra (distance, calories)
 * has its own switch, off by default, and asks for its own permission; so does each read (the
 * body weight, other apps' activities). [now]: what is on as the page opens.
 */
@Composable
fun HealthConnectPage(now: HealthState) {
    val context = LocalContext.current
    val c = context.container
    val scope = rememberCoroutineScope()
    val on by c.settings.healthConnect.collectAsStateWithLifecycle(now.writes)
    val status by c.healthSync.status.collectAsStateWithLifecycle()
    var message by remember { mutableStateOf<String?>(null) }
    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        scope.launch {
            if (HealthConnectGateway.WRITE in granted) {
                message = null
                c.settings.setHealthConnect(true)
            } else {
                message = "Health Connect did not allow it. You can allow it there under App permissions."
            }
            c.healthSync.run()
        }
    }
    // The permission can change in Health Connect meanwhile: look again whenever this shows.
    LaunchedEffect(Unit) {
        c.healthSync.run()
        c.healthReads.run()
    }
    // An extra switch waiting for its permission: the permission, and what to turn on.
    var pending by remember { mutableStateOf<Pair<String, suspend () -> Unit>?>(null) }
    val askExtra = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        val p = pending
        pending = null
        if (p != null) scope.launch {
            if (p.first in granted) p.second() else message = "Health Connect did not allow it. You can allow it there under App permissions."
        }
    }
    /** A switch for something more to write, asking for its own permission when turned on. */
    @Composable
    fun Extra(title: String, body: String, on: Boolean, permission: String, tag: String, nested: Boolean = true, set: suspend (Boolean) -> Unit) =
        SettingsSwitch(title, body, on, tag = tag, nested = nested, onChange = { want ->
            scope.launch {
                when {
                    !want -> set(false)
                    !c.healthGateway.available() -> message = "Health Connect is not available on this phone."
                    c.healthGateway.allowed(permission) -> set(true)
                    else -> {
                        pending = permission to { set(true) }
                        askExtra.launch(setOf(permission))
                    }
                }
            }
        })
    val distance by c.settings.healthDistance.collectAsStateWithLifecycle(false)
    val calories by c.settings.healthCalories.collectAsStateWithLifecycle(false)
    val weight by c.settings.healthWeight.collectAsStateWithLifecycle(now.weight)
    val activities by c.settings.healthActivities.collectAsStateWithLifecycle(now.activities)

    SettingsGroup("Write to Health Connect") {
        SettingsSwitch(
            "Workouts",
            "Each workout logged in this app becomes an exercise session there: each set ticked off is a " +
                "segment, and the sets are in the notes. Imported workouts are left out.",
            on, tag = "health_switch",
            onChange = { want ->
                scope.launch {
                    when {
                        !want -> {
                            message = "Sessions already written stay in Health Connect."
                            c.settings.setHealthConnect(false)
                        }
                        !c.healthGateway.available() -> message = "Health Connect is not available on this phone."
                        c.healthGateway.canWrite() -> {
                            message = null
                            c.settings.setHealthConnect(true)
                        }
                        else -> ask.launch(HealthConnectGateway.PERMISSIONS)
                    }
                    c.healthSync.run()
                }
            },
        )
        if (on) {
            Extra(
                "Distance of cardio sets",
                "Rowing and other cardio count towards your distance there. Leave it off if a watch tracks the same piece.",
                distance, HealthConnectGateway.WRITE_DISTANCE, "health_distance_switch", set = c.settings::setHealthDistance,
            )
            Extra(
                "Estimated calories",
                "From the kind of workout, how long it took and your body weight. Leave it off if a watch counts them.",
                calories, HealthConnectGateway.WRITE_CALORIES, "health_calories_switch", set = c.settings::setHealthCalories,
            )
            when (val s = status) {
                HealthSync.Status.NoPermission -> Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingsNote("Not allowed in Health Connect.", Modifier.weight(1f), error = true)
                    TextButton(onClick = { ask.launch(HealthConnectGateway.PERMISSIONS) }, Modifier.padding(end = 8.dp)) { Text("Allow") }
                }
                HealthSync.Status.Unavailable -> SettingsNote("Health Connect is not available on this phone.", error = true)
                is HealthSync.Status.Failed -> SettingsNote("The last write failed: ${s.message}", error = true)
                is HealthSync.Status.Done -> SettingsNote(
                    if (s.total == 1) "1 workout in Health Connect." else "${s.total} workouts in Health Connect.",
                    Modifier.testTag("health_status"),
                )
                else -> Unit
            }
        }
    }
    SettingsGroup("Read from Health Connect") {
        Extra(
            "Body weight from a scale",
            "The latest weight there becomes your body weight here, when it is from a later day than the one you entered.",
            weight, HealthConnectGateway.READ_WEIGHT, "health_weight_switch", nested = false,
        ) { want ->
            c.settings.setHealthWeight(want)
            if (want) c.healthReads.run()
        }
        Extra(
            "Activities from other apps",
            "Runs, rides and walks recorded by a watch or another app show in the history, in grey. They stay on this phone.",
            activities, HealthConnectGateway.READ_EXERCISE, "health_activities_switch", nested = false,
        ) { want ->
            c.settings.setHealthActivities(want)
            c.healthReads.run()
        }
    }
    message?.let { SettingsNote(it) }
    TextButton(onClick = { context.startActivity(Intent(context, HealthPrivacyActivity::class.java)) }, Modifier.padding(top = 8.dp)) {
        Text("What is written to and read from Health Connect")
    }
}
