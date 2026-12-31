package dev.johboh.workouttracker

import android.content.Context
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Room
import androidx.work.WorkManager
import dev.johboh.workouttracker.alerts.AlertCoordinator
import dev.johboh.workouttracker.alerts.SessionNotifications
import dev.johboh.workouttracker.alerts.Tones
import dev.johboh.workouttracker.data.db.AppDatabase
import dev.johboh.workouttracker.data.media.MediaCache
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.repo.ExerciseRenames
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.data.repo.HistoryRepo
import dev.johboh.workouttracker.data.repo.LastTimeRepo
import dev.johboh.workouttracker.data.repo.SessionRepo
import dev.johboh.workouttracker.data.repo.SessionStarter
import dev.johboh.workouttracker.data.repo.SetTicker
import dev.johboh.workouttracker.data.repo.TemplateRepo
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.data.sync.SyncEngine
import dev.johboh.workouttracker.data.sync.SyncScheduler
import dev.johboh.workouttracker.domain.time.Clock
import dev.johboh.workouttracker.data.chat.ChatClient
import dev.johboh.workouttracker.data.chat.ChatRepo
import dev.johboh.workouttracker.data.db.OutboxKind
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.data.diagnostics.DiagnosticsLog
import dev.johboh.workouttracker.data.diagnostics.DiagnosticsWatch
import dev.johboh.workouttracker.data.diagnostics.LogExport
import dev.johboh.workouttracker.data.diagnostics.LogFile
import dev.johboh.workouttracker.data.health.HealthConnectGateway
import dev.johboh.workouttracker.data.health.HealthSync
import dev.johboh.workouttracker.data.health.HealthWorkouts
import dev.johboh.workouttracker.data.library.LocalLibrary
import dev.johboh.workouttracker.data.muscles.MusclesRepo
import dev.johboh.workouttracker.data.muscles.RecoveringMuscles
import dev.johboh.workouttracker.data.muscles.recoveringMuscles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

internal val Context.settingsDataStore by preferencesDataStore(
    name = "settings",
    produceMigrations = { SettingsStore.migrations() },
)

/** Manual dependency injection: one instance per process, created by [App]. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    /** Work that must outlive a screen, such as a sync started from the UI. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val clock: Clock = Clock.System

    /** Outside the backup: neither the log nor that it is on goes to another phone. */
    val diagnosticsLog: LogFile by lazy { LogFile(java.io.File(appContext.noBackupFilesDir, "diagnostics"), DiagnosticsWatch::header).also(DiagnosticsLog::install) }

    val database: AppDatabase by lazy {
        Room.databaseBuilder(appContext, AppDatabase::class.java, AppDatabase.NAME).build()
    }

    val settings: SettingsStore by lazy { SettingsStore(appContext.settingsDataStore) }

    val api: ApiClient by lazy { ApiClient(baseUrl = { settings.serverUrl.first() }) }

    val exercises: ExerciseRepo by lazy { ExerciseRepo(database, clock) }

    /** The bar chosen per exercise, kept current for the pad and the set list. */
    val bars: StateFlow<Map<String, Double>> by lazy { settings.bars.stateIn(appScope, SharingStarted.Eagerly, emptyMap()) }

    /** How each exercise's numbers are logged (per hand, per side, on a bar), kept current for the screens. */
    val howLogged: StateFlow<Map<String, dev.johboh.workouttracker.domain.model.HowLogged>> by lazy {
        exercises.observeHowLogged().stateIn(appScope, SharingStarted.Eagerly, emptyMap())
    }

    val history: HistoryRepo by lazy { HistoryRepo(database, templates, settings.hasServer) }

    val templates: TemplateRepo by lazy { TemplateRepo(database, clock) }

    val lastTime: LastTimeRepo by lazy { LastTimeRepo(api, history) }

    val muscles: MusclesRepo by lazy { MusclesRepo(exercises) }

    /** Which exercises work muscles that are still recovering. */
    val recovering: Flow<RecoveringMuscles> by lazy { recoveringMuscles(history, exercises, settings, clock::now) }

    val chat: ChatRepo by lazy { ChatRepo(api, ChatClient(baseUrl = { settings.serverUrl.first() })) }

    val media: MediaCache by lazy { MediaCache(appContext) }

    val videos: dev.johboh.workouttracker.data.repo.VideoRepo by lazy { dev.johboh.workouttracker.data.repo.VideoRepo(api, exercises::pathSegment) }

    val lucky: dev.johboh.workouttracker.data.lucky.LuckyRepo by lazy { dev.johboh.workouttracker.data.lucky.LuckyRepo(api) }

    val swaps: dev.johboh.workouttracker.data.swap.SwapRepo by lazy { dev.johboh.workouttracker.data.swap.SwapRepo(api) }

    val sessions: SessionRepo by lazy { SessionRepo(database, clock) }

    val ticker: SetTicker by lazy { SetTicker(sessions, settings, clock) }

    val starter: SessionStarter by lazy { SessionStarter(sessions, templates, exercises, history, settings, clock) }

    /** Whether a workout is in progress; null until the row has been read (the splash waits). */
    val hasSession: StateFlow<Boolean?> by lazy {
        sessions.session.map { it != null }.stateIn(appScope, SharingStarted.Eagerly, null)
    }

    /** Whether there is a server; null until the settings have been read (the splash waits). */
    val hasServer: StateFlow<Boolean?> by lazy { settings.hasServer.stateIn(appScope, SharingStarted.Eagerly, null) }

    val tones: Tones by lazy { Tones(appContext) }

    val alerts: AlertCoordinator by lazy { AlertCoordinator(appContext, sessions, tones::play, tones::prepare, settings, clock, appScope) }

    val notifications: SessionNotifications by lazy { SessionNotifications(appContext, clock) }

    /** Workouts logged here, written to Health Connect when the user has turned that on. */
    val healthGateway: HealthConnectGateway by lazy { HealthConnectGateway(appContext) }

    val healthSync: HealthSync by lazy {
        HealthSync(
            gateway = healthGateway,
            ledger = settings.healthLedger,
            enabled = { settings.healthConnect.first() },
            workouts = {
                val lookup = exercises.lookup()
                val info = exercises.muscleInfo()
                // Each extra only while its switch is on and Health Connect still allows it.
                val options = HealthWorkouts.Options(
                    distance = settings.healthDistance.first() && healthGateway.allowed(HealthConnectGateway.WRITE_DISTANCE),
                    calories = settings.healthCalories.first() && healthGateway.allowed(HealthConnectGateway.WRITE_CALORIES),
                    bodyweight = settings.currentBodyweight().kg,
                )
                database.workouts().bySource(WorkoutSource.App).mapNotNull { w ->
                    HealthWorkouts.of(w, history.entries(w.key), lookup, options) { name -> info(name)?.type }
                }
            },
            now = clock::now,
        )
    }

    /** What is read from Health Connect, each read turned on in the settings. */
    val healthReads: dev.johboh.workouttracker.data.health.HealthReads by lazy {
        dev.johboh.workouttracker.data.health.HealthReads(healthGateway, settings, healthActivities, clock::now)
    }

    /** Other apps' activities read from Health Connect, for the history. */
    val healthActivities: dev.johboh.workouttracker.data.health.HealthActivities by lazy {
        dev.johboh.workouttracker.data.health.HealthActivities(java.io.File(appContext.filesDir, "health_activities.json"), appScope)
    }

    /** In-app updates: release builds on Android 9 and later only. */
    val updates: dev.johboh.workouttracker.data.update.UpdateController by lazy {
        dev.johboh.workouttracker.data.update.UpdateController(
            api = api,
            gitHub = dev.johboh.workouttracker.data.update.GitHubReleases(),
            source = { settings.updateSource.first() },
            updater = if (!BuildConfig.DEBUG && BuildConfig.UPDATES_ITSELF && android.os.Build.VERSION.SDK_INT >= 28) {
                dev.johboh.workouttracker.data.update.AppUpdater(appContext)
            } else {
                null
            },
            baseUrl = { settings.serverUrl.first() },
            scope = appScope,
            version = BuildConfig.VERSION_NAME,
            mayLook = { settings.updateCheck.first() && sessions.current() == null },
        )
    }

    /** A Concept2 monitor over Bluetooth, and the exercise it fills sets of. */
    val rowerLink: dev.johboh.workouttracker.data.rower.RowerLink by lazy {
        dev.johboh.workouttracker.data.rower.RowerLink(
            rower = dev.johboh.workouttracker.data.rower.RowerClient(appContext, appScope),
            sessions = sessions,
            settings = settings,
            clock = clock,
            scope = appScope,
            keepRunning = { dev.johboh.workouttracker.data.rower.RowerService.start(appContext) },
        )
    }

    val renames by lazy { ExerciseRenames(database, sessions, settings) }

    val syncEngine: SyncEngine by lazy { SyncEngine(api, database, exercises, history, templates, settings, renames, clock, hasServer = { settings.hasServer.first() }, switch = serverSwitch) }

    val serverSwitch: dev.johboh.workouttracker.data.sync.ServerSwitch by lazy {
        dev.johboh.workouttracker.data.sync.ServerSwitch(database, clock) { settings.serverUrl.first() }
    }

    /** The exercises without a server: inside the app, and newer ones from GitHub. */
    val library: LocalLibrary by lazy {
        LocalLibrary(
            builtIn = { appContext.assets.open("exercises.json") },
            builtInVersion = BuildConfig.EXERCISES_VERSION,
            dir = java.io.File(appContext.filesDir, "exercises"),
            db = database,
            exercises = exercises,
            renames = renames,
            hasServer = { settings.hasServer.first() },
            clock = clock,
        )
    }

    val logExport: LogExport by lazy {
        LogExport(
            log = diagnosticsLog,
            // A long log takes a while to send.
            api = ApiClient(baseUrl = { settings.serverUrl.first() }, okHttp = ApiClient.patientOkHttp()),
            dir = java.io.File(appContext.cacheDir, "exports"),
        )
    }

    /** Import and export of workouts as a CSV file. */
    val transfer: dev.johboh.workouttracker.data.transfer.TransferRepo by lazy {
        dev.johboh.workouttracker.data.transfer.TransferRepo(
            api = ApiClient(baseUrl = { settings.serverUrl.first() }, okHttp = ApiClient.patientOkHttp()),
            sync = { syncEngine.run(forceHistory = it) },
            waiting = { database.outbox().all().count { it.kind.family == OutboxKind.PutWorkout.family } },
            phone = dev.johboh.workouttracker.data.transfer.PhoneTransfer(database, exercises, clock),
            pulled = { history.pulled() },
            hasServer = { settings.hasServer.first() },
        )
    }

    val syncScheduler: SyncScheduler by lazy {
        SyncScheduler({ WorkManager.getInstance(appContext) }, syncEngine, appScope)
    }
}
