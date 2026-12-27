package dev.johboh.workouttracker.health

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import dev.johboh.workouttracker.data.update.GitHubReleases
import dev.johboh.workouttracker.ui.theme.WorkoutTrackerTheme

/**
 * What the app does with Health Connect. Health Connect opens this from its permission screen
 * ("Read privacy policy") and from its app settings; it requires an app to have one.
 */
class HealthPrivacyActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            WorkoutTrackerTheme {
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Text("Health Connect") },
                            navigationIcon = { IconButton(onClick = ::finish) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                        )
                    },
                ) { padding ->
                    Column(
                        Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        TEXT.forEach { (heading, body) ->
                            Text(heading, style = MaterialTheme.typography.titleMedium)
                            Text(body, style = MaterialTheme.typography.bodyLarge)
                        }
                        val uriHandler = LocalUriHandler.current
                        TextButton(onClick = { runCatching { uriHandler.openUri(GitHubReleases.PRIVACY) } }) { Text("The whole privacy policy") }
                    }
                }
            }
        }
    }

    private companion object {
        val TEXT = listOf(
            "What is written" to
                "When you turn on Health Connect in the app's settings, each workout you log in this app is written " +
                "to Health Connect as an exercise session: its name, when it started and ended, its kind (strength " +
                "training, interval training, boot camp, rowing or other workout), each set you ticked off as a " +
                "segment (the exercise's type, the reps and when it was done) with the rests between, and its sets " +
                "as text in the notes. Changing a workout here changes its session; deleting it here removes the session.",
            "If you turn them on" to
                "Two more switches each write one more thing, and each asks Health Connect for its own permission: " +
                "the distance of rowing and other cardio sets, as distance records; and an estimate of the active " +
                "calories, worked out from the kind of workout, how long it took and your body weight. Both are off " +
                "until you turn them on; turning one off removes what it wrote.",
            "What is read" to
                "Nothing, unless you turn it on under Settings → Health Connect → Read from Health Connect, which asks " +
                "for its own permission. Body weight from a scale: the latest weight of the last 60 days becomes your " +
                "body weight in the app when it is from a later day than the one you entered; it then goes on to your " +
                "workouts as the body weight always has. Activities from other apps: the exercise sessions other apps " +
                "wrote in the last year (the kind, the title, when, and which app) are shown in the history, kept " +
                "only on this phone; turning it off removes them from the app.",
            "What is not" to
                "Imported workouts are not written: the app they came from speaks for them. Nothing else is read.",
            "Where it goes" to
                "What is written goes only to Health Connect on this phone. What is read stays on this phone, except " +
                "a body weight read from a scale, which goes with your workouts to your own workout server, if you " +
                "connected one. Your workouts themselves go there too. Nothing goes to the maker of the app, and nothing is " +
                "used for ads or sold.",
            "Stopping" to
                "Turn it off in the app's settings, or take away the permission in Health Connect. Sessions already " +
                "written stay in Health Connect until you delete them there.",
        )
    }
}
