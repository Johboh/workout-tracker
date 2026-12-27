package dev.johboh.workouttracker

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.foundation.layout.Box
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import dev.johboh.workouttracker.ui.nav.AppNavHost
import dev.johboh.workouttracker.ui.theme.WorkoutTrackerTheme
import dev.johboh.workouttracker.ui.update.UpdateDialog
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    @OptIn(ExperimentalComposeUiApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        // The splash stays until the active-workout row has been read, so the first frame is
        // already the right screen.
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        val hasSession = container.hasSession
        val hasServer = container.hasServer
        splash.setKeepOnScreenCondition { hasSession.value == null || hasServer.value == null }
        enableEdgeToEdge()
        // Not again when the activity is recreated with the same intent (rotation).
        if (savedInstanceState == null) startFrom(intent)
        setContent {
            WorkoutTrackerTheme {
                // Test tags double as resource ids, so the e2e tests can find views with UiAutomator.
                Box(Modifier.semantics { testTagsAsResourceId = true }) {
                    AppNavHost()
                    UpdateDialog(container.updates)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // A newer release offers itself, wherever the app gets its updates from.
        container.updates.opened()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        startFrom(intent)
    }

    /**
     * The widget's Start: starts that template's workout, unless one is going (then this only
     * opens it). The workout screen follows the session row.
     */
    private fun startFrom(intent: Intent) {
        val id = intent.getStringExtra(EXTRA_START_TEMPLATE) ?: return
        intent.removeExtra(EXTRA_START_TEMPLATE)
        container.appScope.launch {
            if (container.sessions.current() == null && container.templates.get(id) != null) container.starter.fromTemplate(id)
        }
    }

    companion object {
        const val EXTRA_START_TEMPLATE = "start_template"
    }
}
