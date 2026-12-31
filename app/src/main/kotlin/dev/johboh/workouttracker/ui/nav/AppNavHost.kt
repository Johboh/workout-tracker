package dev.johboh.workouttracker.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavDestination.Companion.hasRoute
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.diagnostics.DiagnosticsLog
import dev.johboh.workouttracker.data.repo.SessionStarter
import dev.johboh.workouttracker.ui.common.hasServer
import dev.johboh.workouttracker.ui.history.ExerciseHistoryScreen
import dev.johboh.workouttracker.ui.history.HistoryDetailScreen
import dev.johboh.workouttracker.ui.sync.SyncStatusScreen
import dev.johboh.workouttracker.ui.workout.FinishScreen
import dev.johboh.workouttracker.ui.workout.SummaryScreen
import dev.johboh.workouttracker.ui.workout.WorkoutScreen
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.johboh.workouttracker.ui.exercise.ExerciseInfoScreen
import dev.johboh.workouttracker.ui.exercise.OwnExerciseScreen
import dev.johboh.workouttracker.ui.home.HomeScreen
import dev.johboh.workouttracker.ui.picker.ExercisePickerScreen
import dev.johboh.workouttracker.ui.settings.SettingsPage
import dev.johboh.workouttracker.ui.settings.SettingsPageScreen
import dev.johboh.workouttracker.ui.settings.SettingsScreen
import dev.johboh.workouttracker.ui.settings.settingsViewModel
import dev.johboh.workouttracker.ui.templates.ImportTemplatesScreen
import dev.johboh.workouttracker.ui.templates.TemplateDetailScreen
import dev.johboh.workouttracker.ui.templates.TemplateEditorScreen
import dev.johboh.workouttracker.ui.transfer.ImportWorkoutsScreen
import kotlinx.serialization.Serializable

// Type-safe routes.
@Serializable data object HomeRoute
@Serializable data object SettingsRoute
/** One page of the settings, by its SettingsPage name; always opened from [SettingsRoute]. */
@Serializable data class SettingsPageRoute(val page: String)
/** What is in a chosen CSV file, and its import; opened from Settings → Import and export. */
@Serializable data class ImportWorkoutsRoute(val uri: String)
@Serializable data class TemplateDetailRoute(val id: String)
@Serializable data class TemplateEditorRoute(val id: String? = null)
@Serializable data class ExercisePickerRoute(
    val title: String,
    val multi: Boolean,
    val similarTo: String? = null,
    val workout: List<String> = emptyList(),
    val templateId: String? = null,
    val skipRecent: Boolean = true,
)
@Serializable data class ExerciseInfoRoute(val name: String)
/** A new exercise of the user's own, called [name] to begin with, or a change of the one called [edit]. */
@Serializable data class OwnExerciseRoute(val name: String = "", val edit: String? = null)
@Serializable data object ImportTemplatesRoute
@Serializable data object WorkoutRoute
@Serializable data object FinishRoute
/** [celebrate]: just finished live, so the summary opens with a burst (Settings → Celebrations). */
@Serializable data class SummaryRoute(val key: String, val celebrate: Boolean = false)
@Serializable data class HistoryDetailRoute(val key: String)
@Serializable data class ExerciseHistoryRoute(val name: String)
@Serializable data object SyncStatusRoute
@Serializable data object LuckyRoute

/** The picker's result travels back in the previous entry's SavedStateHandle under this key. */
const val PICKED = "picked"
/** The key under which the form for an exercise hands back its name. */
const val MADE = "made"

@Composable
fun AppNavHost(nav: NavHostController = rememberNavController()) {
    val c = LocalContext.current.container
    val hasSession by c.hasSession.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    // The splash waited for the row, so this is known: a workout in progress opens straight away.
    val start = remember { if (hasSession == true) WorkoutRoute else HomeRoute }

    DisposableEffect(nav) {
        // The name of the screen; what it shows (a workout's id, an exercise) is left out.
        val log = NavController.OnDestinationChangedListener { _, to, _ ->
            DiagnosticsLog.log("screen") { to.route.orEmpty().substringBefore('/').substringBefore('?').substringAfterLast('.').removeSuffix("Route") }
        }
        nav.addOnDestinationChangedListener(log)
        onDispose { nav.removeOnDestinationChangedListener(log) }
    }

    // The session gate: while a workout is in progress it is the root, and
    // when it ends (finished or discarded, here or from elsewhere) the workout screens go.
    LaunchedEffect(hasSession) {
        val dest = nav.currentBackStackEntry?.destination
        when (hasSession) {
            true -> if (dest != null && !SESSION_ROUTES.any { dest.hasRoute(it) }) {
                nav.navigate(WorkoutRoute) { popUpTo(0) { inclusive = true } }
            }
            // Not from Finish: it opens the summary itself once the workout is saved.
            false -> if (dest != null && dest.hasRoute(WorkoutRoute::class)) {
                nav.navigate(HomeRoute) { popUpTo(0) { inclusive = true } }
            }
            null -> Unit
        }
    }

    NavHost(navController = nav, startDestination = start) {
        composable<HomeRoute> {
            HomeScreen(
                onOpenSettings = { nav.navigate(SettingsRoute) },
                onOpenTemplate = { nav.navigate(TemplateDetailRoute(it)) },
                onNewTemplate = { nav.navigate(TemplateEditorRoute()) },
                onImport = { nav.navigate(ImportTemplatesRoute) },
                onStartEmpty = { scope.launch { c.starter.empty() } },
                onStartTemplate = { scope.launch { c.starter.fromTemplate(it) } },
                onOpenWorkout = { nav.navigate(HistoryDetailRoute(it)) },
                onOpenSyncStatus = { nav.navigate(SyncStatusRoute) },
                onLucky = { nav.navigate(LuckyRoute) },
            )
        }
        composable<LuckyRoute> {
            dev.johboh.workouttracker.ui.lucky.LuckyScreen(
                onBack = { nav.popBackStack() },
                onInfo = { nav.navigate(ExerciseInfoRoute(it)) },
                onSaved = { id -> nav.navigate(TemplateDetailRoute(id)) { popUpTo<LuckyRoute> { inclusive = true } } },
            )
        }
        composable<SyncStatusRoute> {
            SyncStatusScreen(onBack = { nav.popBackStack() })
        }
        composable<HistoryDetailRoute> { entry ->
            HistoryDetailScreen(
                workoutKey = entry.toRoute<HistoryDetailRoute>().key,
                onBack = { nav.popBackStack() },
                onStarted = { nav.navigate(WorkoutRoute) { popUpTo(0) { inclusive = true } } },
                onOpenTemplate = { id -> nav.navigate(TemplateDetailRoute(id)) },
                onExercise = { nav.navigate(ExerciseInfoRoute(it)) },
            )
        }
        composable<ExerciseHistoryRoute> { entry ->
            ExerciseHistoryScreen(
                name = entry.toRoute<ExerciseHistoryRoute>().name,
                onBack = { nav.popBackStack() },
                // While a workout is in progress the history is for looking only.
                onOpenWorkout = if (hasSession == true) null else ({ nav.navigate(HistoryDetailRoute(it)) }),
            )
        }
        composable<WorkoutRoute> { entry ->
            val picked by entry.savedStateHandle.getStateFlow<ArrayList<String>?>(PICKED, null).collectAsStateWithLifecycle()
            WorkoutScreen(
                pickedNames = picked,
                consumePicked = { entry.savedStateHandle[PICKED] = null },
                onPick = { a -> nav.navigate(ExercisePickerRoute(a.title, a.multi, a.similarTo, a.workout, a.templateId, a.skipRecent)) },
                onInfo = { nav.navigate(ExerciseInfoRoute(it)) },
                onFinish = { nav.navigate(FinishRoute) },
                onHistory = { nav.navigate(ExerciseHistoryRoute(it)) },
            )
        }
        composable<FinishRoute> {
            FinishScreen(
                onBack = { nav.popBackStack() },
                onSaved = { key, live ->
                    nav.navigate(HomeRoute) { popUpTo(0) { inclusive = true } }
                    nav.navigate(SummaryRoute(key, celebrate = live))
                },
            )
        }
        composable<SummaryRoute> { entry ->
            val route = entry.toRoute<SummaryRoute>()
            SummaryScreen(workoutKey = route.key, celebrate = route.celebrate, onDone = { nav.popBackStack() })
        }
        composable<SettingsRoute> { entry ->
            SettingsScreen(
                vm = settingsViewModel(entry),
                onBack = { nav.popBackStack() },
                onOpen = { page -> nav.navigate(SettingsPageRoute(page.name)) { launchSingleTop = true } },
            )
        }
        composable<SettingsPageRoute> { entry ->
            // The same view model as the settings under it, so a page opens with its values there.
            val settings = remember(entry) { nav.getBackStackEntry<SettingsRoute>() }
            val name = entry.toRoute<SettingsPageRoute>().page
            SettingsPageScreen(
                page = SettingsPage.entries.first { it.name == name },
                vm = settingsViewModel(settings),
                onBack = { nav.popBackStack() },
                onOpenSyncStatus = { nav.navigate(SyncStatusRoute) { launchSingleTop = true } },
                onImport = { uri -> nav.navigate(ImportWorkoutsRoute(uri.toString())) { launchSingleTop = true } },
            )
        }
        composable<ImportWorkoutsRoute> { entry ->
            val picked by entry.savedStateHandle.getStateFlow<ArrayList<String>?>(PICKED, null).collectAsStateWithLifecycle()
            ImportWorkoutsScreen(
                uri = entry.toRoute<ImportWorkoutsRoute>().uri,
                picked = picked,
                consumePicked = { entry.savedStateHandle[PICKED] = null },
                onPick = { title -> nav.navigate(ExercisePickerRoute(title, multi = false)) },
                onBack = { nav.popBackStack() },
            )
        }
        composable<TemplateDetailRoute> { entry ->
            val id = entry.toRoute<TemplateDetailRoute>().id
            TemplateDetailScreen(
                templateId = id,
                onBack = { nav.popBackStack() },
                onEdit = { nav.navigate(TemplateEditorRoute(id)) },
                onOpened = { copy -> nav.navigate(TemplateDetailRoute(copy)) { popUpTo<TemplateDetailRoute> { inclusive = true } } },
                onStart = { scope.launch { c.starter.fromTemplate(id) } },
                onInfo = { nav.navigate(ExerciseInfoRoute(it)) },
            )
        }
        composable<TemplateEditorRoute> { entry ->
            val route = entry.toRoute<TemplateEditorRoute>()
            val picked by entry.savedStateHandle.getStateFlow<ArrayList<String>?>(PICKED, null).collectAsStateWithLifecycle()
            TemplateEditorScreen(
                templateId = route.id,
                pickedNames = picked,
                consumePicked = { entry.savedStateHandle[PICKED] = null },
                onPick = { a -> nav.navigate(ExercisePickerRoute(a.title, a.multi, a.similarTo, a.workout, a.templateId, a.skipRecent)) },
                onInfo = { nav.navigate(ExerciseInfoRoute(it)) },
                onSaved = { id ->
                    if (route.id == null) {
                        nav.navigate(TemplateDetailRoute(id)) { popUpTo<TemplateEditorRoute> { inclusive = true } }
                    } else {
                        nav.popBackStack()
                    }
                },
                // Like Duplicate: the copy takes the original's place, Back goes where it went.
                onSavedCopy = { id -> nav.navigate(TemplateDetailRoute(id)) { popUpTo<TemplateDetailRoute> { inclusive = true } } },
                onClose = { nav.popBackStack() },
            )
        }
        composable<ExercisePickerRoute> { entry ->
            val route = entry.toRoute<ExercisePickerRoute>()
            val made by entry.savedStateHandle.getStateFlow<String?>(MADE, null).collectAsStateWithLifecycle()
            ExercisePickerScreen(
                made = made,
                consumeMade = { entry.savedStateHandle[MADE] = null },
                onNew = { nav.navigate(OwnExerciseRoute(it)) { launchSingleTop = true } },
                title = route.title,
                multi = route.multi,
                similarTo = route.similarTo,
                // Not when planning, or for a workout done before: that is for another day.
                showRecovering = route.skipRecent,
                // Adding exercises: Smart shuffle offers some that fit the workout.
                suggestFor = if (route.multi && hasServer()) dev.johboh.workouttracker.data.swap.SuggestRequest(route.workout, route.templateId, skipRecent = route.skipRecent) else null,
                onPicked = { names ->
                    nav.previousBackStackEntry?.savedStateHandle?.set(PICKED, ArrayList(names))
                    nav.popBackStack()
                },
                onInfo = { nav.navigate(ExerciseInfoRoute(it)) },
                onBack = { nav.popBackStack() },
            )
        }
        composable<ExerciseInfoRoute> { entry ->
            // It can have got another name while this page was open.
            val made by entry.savedStateHandle.getStateFlow<String?>(MADE, null).collectAsStateWithLifecycle()
            ExerciseInfoScreen(
                name = made ?: entry.toRoute<ExerciseInfoRoute>().name,
                onBack = { nav.popBackStack() },
                onEdit = { nav.navigate(OwnExerciseRoute(edit = it)) { launchSingleTop = true } },
                onOpenExercise = { nav.navigate(ExerciseInfoRoute(it)) },
                onOpenHistory = { nav.navigate(ExerciseHistoryRoute(it)) },
            )
        }
        composable<OwnExerciseRoute> { entry ->
            val route = entry.toRoute<OwnExerciseRoute>()
            OwnExerciseScreen(
                name = route.name,
                edit = route.edit,
                onSaved = { name ->
                    nav.previousBackStackEntry?.savedStateHandle?.set(MADE, name)
                    nav.popBackStack()
                },
                onBack = { nav.popBackStack() },
            )
        }
        composable<ImportTemplatesRoute> {
            ImportTemplatesScreen(onDone = { nav.popBackStack() }, onBack = { nav.popBackStack() })
        }
    }
}

/** Screens that may be open while a workout is in progress. */
private val SESSION_ROUTES = listOf(WorkoutRoute::class, FinishRoute::class, ExercisePickerRoute::class, ExerciseInfoRoute::class, OwnExerciseRoute::class, ExerciseHistoryRoute::class)
