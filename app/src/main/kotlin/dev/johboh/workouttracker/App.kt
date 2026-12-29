package dev.johboh.workouttracker

import android.app.Application
import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Configuration
import dev.johboh.workouttracker.data.diagnostics.DiagnosticsLog
import dev.johboh.workouttracker.data.diagnostics.DiagnosticsWatch
import dev.johboh.workouttracker.data.sync.AppWorkerFactory
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

class App : Application(), Configuration.Provider {
    lateinit var container: AppContainer
        private set

    @OptIn(FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // First, so the log has what happens while the app starts.
        DiagnosticsWatch(this, container).start()
        container.syncScheduler.schedulePeriodic()
        container.notifications.createChannel()
        container.alerts.start()
        // The exercises are there from the first start, with or without a server, and follow a removed one.
        container.appScope.launch { container.settings.hasServer.collect { container.library.start() } }
        // The ongoing notification follows the session row, and is redrawn when its countdown ends.
        container.appScope.launch {
            container.sessions.session.collectLatest { s ->
                while (true) {
                    val at = container.notifications.show(s) ?: break
                    delay((at - container.clock.now()).coerceAtLeast(0) + 50)
                }
            }
        }
        // Health Connect follows the logged workouts: a finish, an edit or a delete (or turning
        // it on) writes the difference. Settled for a moment first, so a sync's burst of changes
        // makes one write.
        container.appScope.launch {
            combine(
                container.history.observeWorkouts(),
                container.settings.healthConnect,
                container.settings.healthDistance,
                container.settings.healthCalories,
            ) { _, on, _, _ -> on }
                .debounce(2_000)
                .collect { container.healthSync.run() }
        }
        // The widget follows the session, the templates and the history.
        container.appScope.launch {
            combine(container.sessions.session, container.templates.observeAll(), container.history.observeWorkouts()) { _, _, _ -> }
                .debounce(1_000)
                .collect { runCatching { dev.johboh.workouttracker.widget.WorkoutWidget.refresh(this@App) } }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                DiagnosticsLog.log("app") { "On screen" }
                container.alerts.setForeground(true)
                container.syncScheduler.onForeground()
                container.appScope.launch { container.library.lookSometimes() }
                container.appScope.launch { container.healthReads.run() }
            }

            override fun onStop(owner: LifecycleOwner) {
                DiagnosticsLog.log("app") { "Not on screen" }
                container.alerts.setForeground(false)
            }
        })
    }

    // WorkManager starts on demand with this configuration (the default initializer is removed in
    // the manifest), so workers get their dependencies from the container.
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setMinimumLoggingLevel(android.util.Log.INFO)
            .setWorkerFactory(AppWorkerFactory { container.syncEngine })
            .build()
}

val Context.container: AppContainer get() = (applicationContext as App).container
