package dev.johboh.workouttracker.ui.settings

import dev.johboh.workouttracker.data.repo.TemplateRepo
import kotlinx.coroutines.flow.map
import dev.johboh.workouttracker.alerts.Chime
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.johboh.workouttracker.data.db.OutboxDao
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.data.repo.HistoryRepo
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.data.sync.ServerSwitch
import dev.johboh.workouttracker.data.sync.SyncEngine
import dev.johboh.workouttracker.data.sync.SyncScheduler
import dev.johboh.workouttracker.data.sync.SyncStatus
import dev.johboh.workouttracker.domain.ServerUrl
import dev.johboh.workouttracker.domain.session.Progression
import java.time.LocalDate
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsState(
    val savedUrl: String = "",
    val urlInput: String = "",
    val error: String? = null,
    /** Seeing what is at the address that was entered. */
    val checking: Boolean = false,
    /** Another server with workouts of its own: to be asked about. */
    val others: ServerSwitch.Found.Others? = null,
    val savedBodyweight: Double? = null,
    val bodyweightDate: LocalDate? = null,
    val bodyweightInput: String = "",
    val bodyweightError: String? = null,
)

/** [waiting]: changes not yet on the server. */
data class DataState(val exercises: Int = 0, val workouts: Int = 0, val sync: SyncStatus = SyncStatus(false, null, null), val waiting: Int = 0)

/** What goes to and comes from Health Connect. */
data class HealthState(val writes: Boolean = false, val weight: Boolean = false, val activities: Boolean = false)

class SettingsViewModel(
    private val settings: SettingsStore,
    exercises: ExerciseRepo,
    history: HistoryRepo,
    private val engine: SyncEngine,
    private val scheduler: SyncScheduler,
    outbox: OutboxDao,
    private val templates: TemplateRepo,
    private val switch: ServerSwitch,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {
    private val _state = MutableStateFlow(SettingsState())
    val state: StateFlow<SettingsState> = _state

    val data: StateFlow<DataState> =
        combine(exercises.observeCount(), history.observeCount(), engine.status, outbox.observeAll()) { e, w, s, o -> DataState(e, w, s, o.size) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DataState())

    val health: StateFlow<HealthState> =
        combine(settings.healthConnect, settings.healthWeight, settings.healthActivities, ::HealthState)
            .stateIn(viewModelScope, SharingStarted.Eagerly, HealthState())

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    private var urlTouched = false
    private var bodyweightTouched = false

    init {
        viewModelScope.launch {
            settings.serverUrl.collect { saved ->
                _state.update { s ->
                    // Fill the field from storage until the user starts typing.
                    s.copy(savedUrl = saved, urlInput = if (urlTouched) s.urlInput else saved)
                }
            }
        }
        viewModelScope.launch {
            settings.bodyweight.collect { bw ->
                _state.update { s ->
                    s.copy(
                        savedBodyweight = bw.kg,
                        bodyweightDate = bw.date,
                        bodyweightInput = if (bodyweightTouched) s.bodyweightInput else formatKg(bw.kg),
                    )
                }
            }
        }
    }

    /** Typed but not saved: back to what is stored, before a field is shown again. */
    fun discardEdits() {
        urlTouched = false
        bodyweightTouched = false
        _state.update {
            it.copy(urlInput = it.savedUrl, error = null, others = null, bodyweightInput = it.savedBodyweight?.let(::formatKg).orEmpty(), bodyweightError = null)
        }
    }

    fun onUrlChange(text: String) {
        urlTouched = true
        _state.update { it.copy(urlInput = text, error = null, others = null) }
    }

    /** Looks at the server first: nothing is saved for one that does not answer, and [SettingsState.others] is asked about. */
    fun save() {
        if (_state.value.checking) return
        val url = when (val r = ServerUrl.parse(_state.value.urlInput)) {
            is ServerUrl.Result.Valid -> r.url
            is ServerUrl.Result.Invalid -> return _state.update { it.copy(error = r.reason) }
        }
        _state.update { it.copy(checking = true, error = null) }
        viewModelScope.launch {
            val found = switch.look(url)
            _state.update { it.copy(checking = false) }
            when (found) {
                is ServerSwitch.Found.Unusable -> _state.update { it.copy(error = found.message) }
                is ServerSwitch.Found.Others -> _state.update { it.copy(others = found) }
                ServerSwitch.Found.Fine -> store(url)
            }
        }
    }

    /** The answer to [SettingsState.others]. */
    fun combine(yes: Boolean) {
        if (_state.value.others == null) return
        _state.update { it.copy(others = null) }
        val url = (ServerUrl.parse(_state.value.urlInput) as? ServerUrl.Result.Valid)?.url ?: return
        if (yes) viewModelScope.launch { store(url) }
    }

    private suspend fun store(url: String) {
        engine.changeServer { settings.setServerUrl(url) }
        urlTouched = false
        _state.update { it.copy(urlInput = url, savedUrl = url, error = null) }
        _messages.send("Server address saved")
        scheduler.syncNow()
    }

    /** Back to using the app without a server. What is on the phone stays. */
    fun leaveServer() {
        viewModelScope.launch {
            engine.changeServer { settings.clearServerUrl() }
            templates.carryOverWaiting()
            discardEdits()
            _messages.send("The app no longer uses a server")
        }
    }

    fun onBodyweightChange(text: String) {
        bodyweightTouched = true
        _state.update { it.copy(bodyweightInput = text, bodyweightError = null) }
    }

    /** False when what was typed is no weight; the field then says so. */
    fun saveBodyweight(): Boolean {
        val kg = parseKg(_state.value.bodyweightInput)
        if (kg == null || kg <= 0 || kg >= 500) {
            _state.update { it.copy(bodyweightError = "Enter a weight in kg, such as 72.5") }
            return false
        }
        viewModelScope.launch {
            settings.setBodyweight(kg, today())
            bodyweightTouched = false
            _state.update { it.copy(bodyweightInput = formatKg(kg), bodyweightError = null) }
            _messages.send("Body weight saved")
        }
        return true
    }

    fun syncNow() = scheduler.syncNow()

    /** A message at the bottom of the page. */
    fun say(text: String) { _messages.trySend(text) }

    val restSeconds: StateFlow<Int> = settings.restSeconds
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, SettingsStore.DEFAULT_REST_SECONDS)

    val emomGetReady: StateFlow<Int> = settings.emomGetReadySeconds
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, SettingsStore.DEFAULT_EMOM_GET_READY)

    /** The EMOM's get-ready in steps of 5 s, up to a minute; 0 starts it at once. */
    fun stepEmomGetReady(delta: Int) {
        viewModelScope.launch { settings.setEmomGetReadySeconds((emomGetReady.value + delta).coerceIn(0, 60)) }
    }

    val autoAdvance: StateFlow<Boolean> = settings.autoAdvance
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, true)

    val largeRestTimer: StateFlow<Boolean> = settings.largeRestTimer
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, false)

    fun setLargeRestTimer(on: Boolean) {
        viewModelScope.launch { settings.setLargeRestTimer(on) }
    }

    /** The rest timer in steps of 15 s; 0 turns the automatic rest timer off. */
    fun stepRest(delta: Int) {
        viewModelScope.launch { settings.setRestSeconds((restSeconds.value + delta).coerceIn(0, 600)) }
    }

    fun setAutoAdvance(on: Boolean) {
        viewModelScope.launch { settings.setAutoAdvance(on) }
    }

    val liveBody: StateFlow<Boolean> = settings.liveBody
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, true)

    fun setLiveBody(on: Boolean) {
        viewModelScope.launch { settings.setLiveBody(on) }
    }

    /** Sessions at the same weight before the next one is offered; 0 = never. */
    val weightReminder: StateFlow<Int> = settings.weightReminder
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, Progression.DEFAULT_TIMES)

    fun setWeightReminder(times: Int) {
        viewModelScope.launch { settings.setWeightReminder(times) }
    }

    val showRecovering: StateFlow<Boolean> = settings.showRecovering
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, true)

    fun setShowRecovering(on: Boolean) {
        viewModelScope.launch { settings.setShowRecovering(on) }
    }

    val celebrateRecords: StateFlow<Boolean> = settings.celebrateRecords
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, true)

    fun setCelebrateRecords(on: Boolean) {
        viewModelScope.launch { settings.setCelebrateRecords(on) }
    }

    val celebrateFinish: StateFlow<Boolean> = settings.celebrateFinish
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, true)

    fun setCelebrateFinish(on: Boolean) {
        viewModelScope.launch { settings.setCelebrateFinish(on) }
    }

    /** The timers' chime, and whether each timer plays it (the speakers on the timers). */
    val timerSound: StateFlow<Chime.Style> = settings.timerSound.map { Chime.Style.of(it) }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, Chime.Style.DEFAULT)
    val restSound: StateFlow<Boolean> = settings.restSound
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, true)
    val holdSound: StateFlow<Boolean> = settings.holdSound
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, true)
    val emomSound: StateFlow<Boolean> = settings.emomSound
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, true)

    fun setTimerSound(style: Chime.Style) {
        viewModelScope.launch { settings.setTimerSound(style.id) }
    }

    fun setRestSound(on: Boolean) {
        viewModelScope.launch { settings.setRestSound(on) }
    }

    fun setHoldSound(on: Boolean) {
        viewModelScope.launch { settings.setHoldSound(on) }
    }

    fun setEmomSound(on: Boolean) {
        viewModelScope.launch { settings.setEmomSound(on) }
    }

    companion object {
        fun parseKg(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()

        fun formatKg(kg: Double): String =
            if (kg % 1.0 == 0.0) kg.toLong().toString() else kg.toBigDecimal().stripTrailingZeros().toPlainString()
    }
}
