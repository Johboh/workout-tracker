package dev.johboh.workouttracker.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.muscles.MusclesRepo
import dev.johboh.workouttracker.data.muscles.ReadinessView
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.data.repo.HistoryRepo
import dev.johboh.workouttracker.data.repo.TemplateItem
import dev.johboh.workouttracker.data.repo.TemplateRepo
import dev.johboh.workouttracker.data.repo.Training
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.data.sync.SyncEngine
import dev.johboh.workouttracker.data.sync.SyncScheduler
import dev.johboh.workouttracker.data.sync.SyncStatus
import dev.johboh.workouttracker.domain.session.Rotation
import dev.johboh.workouttracker.domain.stats.Readiness
import dev.johboh.workouttracker.domain.stats.Weeks
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import dev.johboh.workouttracker.ui.templates.lastCompleted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** "Up next" and this week, for the card on Home. */
data class NextUp(val next: Rotation.Next?, val week: Weeks.Week)

class HomeViewModel(
    outbox: dev.johboh.workouttracker.data.db.OutboxDao,
    history: HistoryRepo,
    templates: TemplateRepo,
    exercises: ExerciseRepo,
    muscles: MusclesRepo,
    private val settings: SettingsStore,
    engine: SyncEngine,
    private val scheduler: SyncScheduler,
    now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    /** Null while loading. */
    val templates: StateFlow<List<TemplateItem>?> = templates.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val sort: StateFlow<String> = settings.templateSort
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsStore.SORT_NAME)

    fun setSort(sort: String) {
        viewModelScope.launch { settings.setTemplateSort(sort) }
    }

    val sync: StateFlow<SyncStatus> = engine.status
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SyncStatus(false, null, null))

    /** Null while loading. */
    val workouts: StateFlow<List<WorkoutEntity>?> = history.observeWorkouts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** When a workout of each template was last completed, for the "Recently completed" sort. */
    val completed: StateFlow<Map<String, Long>> = combine(templates.observeAll(), history.observeWorkouts(), ::lastCompleted)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Null while loading. */
    val nextUp: StateFlow<NextUp?> = combine(templates.observeAll(), history.observeWorkouts()) { t, w ->
        now().let { NextUp(Training.upNext(t, w, it), Training.week(w, it)) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** About how long each template takes, by its id. */
    val estimates: StateFlow<Map<String, Long>> = combine(templates.observeAll(), history.observeWorkouts(), Training::estimates)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /**
     * Null while loading, and when nothing was trained lately. Worked out again when the history or
     * the library changes, and when Home is shown again (time passes).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val readiness: StateFlow<ReadinessView?> = combine(history.observeWorkouts(), exercises.observeCount()) { _, _ -> }
        .mapLatest { now().let { t -> muscles.readiness(history.entriesSince(t - Readiness.LOOK_BACK_MS), t) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** In how many exercises each workout set a personal record, by its key: the 🏆 in the history. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val records: StateFlow<Map<String, Int>> = combine(history.observeWorkouts(), exercises.observeCount(), history.observePulled()) { _, _, _ -> }
        .mapLatest { exercises.lookup().let { lookup -> history.records { lookup.ref(it).fields } } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun syncNow() = scheduler.syncNow()

    /** Changes the server refused: shown on Home until dealt with. */
    val refused: StateFlow<Int> = outbox.observeAll().map { items -> items.count { it.blocked } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
}
