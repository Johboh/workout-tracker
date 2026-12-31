package dev.johboh.workouttracker.ui.workout

import dev.johboh.workouttracker.domain.session.Swaps
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.ui.blocks.LastTimeOffer
import dev.johboh.workouttracker.ui.blocks.AddExercises
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.johboh.workouttracker.data.muscles.RecoveringMuscles
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.data.repo.HistoryRepo
import dev.johboh.workouttracker.data.repo.SessionRepo
import dev.johboh.workouttracker.data.repo.SessionStarter
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.stats.PrIndex
import dev.johboh.workouttracker.domain.time.RestTimers
import dev.johboh.workouttracker.domain.time.ScreenTicks
import dev.johboh.workouttracker.domain.time.Clock
import dev.johboh.workouttracker.ui.blocks.EditDialog
import dev.johboh.workouttracker.ui.blocks.MenuActions
import dev.johboh.workouttracker.ui.blocks.PadOrder
import dev.johboh.workouttracker.ui.blocks.PadTarget
import dev.johboh.workouttracker.ui.blocks.PickFor
import dev.johboh.workouttracker.ui.blocks.Sheet
import dev.johboh.workouttracker.ui.common.PadBuffer
import dev.johboh.workouttracker.ui.common.PadKey
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What the screen shows besides the session itself. */
data class WorkoutUi(
    val target: PadTarget? = null,
    val buffer: PadBuffer? = null,
    val sheet: Sheet? = null,
    val dialog: EditDialog? = null,
    val pick: PickFor? = null,
    val info: String? = null,
    /** "History and records" asked for this exercise: the screen opens it once. */
    val history: String? = null,
    val undo: SessionOps.DeletedSet? = null,
    val confirm: Confirm? = null,
    val settingsOpen: Boolean = false,
    /** "Last time" per exercise name: the sets of the latest earlier workout. */
    val lastTime: Map<String, List<Entry>> = emptyMap(),
    val records: Map<String, PrIndex> = emptyMap(),
    /** Per exercise name, for the weight increase reminder. */
    val past: Map<String, Past> = emptyMap(),
    /** The note of the saved workout this one was started from. */
    val templateNote: String? = null,
    /** "Start from last time?" for exercises just picked. */
    val offer: LastTimeOffer? = null,
    /** Exercises whose "try 57.5 kg?" chip was waved away (×) in this workout. */
    val noProgression: Set<Long> = emptySet(),
)

/**
 * An exercise's sets in each earlier session of the same saved workout ([sessions], newest first),
 * and the dumbbells there are for it ([weights]).
 */
data class Past(val sessions: List<List<Entry>>, val weights: List<Double>)

/** A question before something that loses done sets. */
sealed interface Confirm {
    data object Discard : Confirm
    data class DeleteBlock(val blockId: Long, val doneSets: Int) : Confirm
    data class RemoveExercise(val exerciseId: Long, val doneSets: Int) : Confirm
}

/**
 * The active workout. The session lives in Room and every change goes through [SessionRepo.update] in
 * order, from one queue; the screen shows only what was stored. Timers are computed from timestamps
 * against [now], which ticks every second.
 */
class WorkoutViewModel(
    private val sessions: SessionRepo,
    private val exercises: ExerciseRepo,
    private val history: HistoryRepo,
    private val templates: dev.johboh.workouttracker.data.repo.TemplateRepo,
    private val lastTime: dev.johboh.workouttracker.data.repo.LastTimeRepo,
    private val settings: SettingsStore,
    private val ticker: dev.johboh.workouttracker.data.repo.SetTicker,
    private val clock: Clock,
    private val handle: SavedStateHandle,
    suggest: suspend (dev.johboh.workouttracker.data.swap.SwapRequest) -> dev.johboh.workouttracker.data.net.ApiResult<dev.johboh.workouttracker.data.swap.SwapDto>,
    recovering: kotlinx.coroutines.flow.Flow<RecoveringMuscles>,
    /** Smart shuffle asks the server. */
    private val hasServer: () -> Boolean = { true },
) : ViewModel(), MenuActions {

    val session: StateFlow<Session?> = sessions.session.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _ui = MutableStateFlow(WorkoutUi())
    val ui: StateFlow<WorkoutUi> = _ui.asStateFlow()

    /** The speakers on the rest bar and the EMOM panel; kept in the settings, for every workout. */
    val restSound: StateFlow<Boolean> = settings.restSound.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val holdSound: StateFlow<Boolean> = settings.holdSound.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val emomSound: StateFlow<Boolean> = settings.emomSound.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    fun toggleRestSound() = viewModelScope.launch { settings.setRestSound(!restSound.value) }
    fun toggleHoldSound() = viewModelScope.launch { settings.setHoldSound(!holdSound.value) }
    fun toggleEmomSound() = viewModelScope.launch { settings.setEmomSound(!emomSound.value) }

    /** Whose muscles are still recovering from the workouts before this one. */
    val recovering: StateFlow<RecoveringMuscles> = recovering.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RecoveringMuscles.NONE)

    private val _now = MutableStateFlow(clock.now())
    val now: StateFlow<Long> = _now.asStateFlow()

    /** Changes, applied one at a time in the order they were made. */
    private val queue = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    /**
     * The exercises whose last time and records are loaded. Declared before `init`: its collector
     * can run at once, on the main thread, before fields declared later exist.
     */
    private val loaded = HashSet<String>()

    init {
        viewModelScope.launch { for (job in queue) job() }
        viewModelScope.launch {
            while (isActive) {
                val t = clock.now()
                _now.value = t
                val s = session.value
                if (s != null && (s.hold != null || s.blocks.any { b -> b.emom?.let { it.stoppedAt == null } == true })) {
                    sessions.update { SessionOps.reconcile(it, t) }
                }
                // Rest that ended long ago: the bar closes by itself.
                if (s != null && RestTimers.isStale(s.rest, t)) {
                    sessions.update { if (RestTimers.isStale(it.rest, t)) SessionOps.dismissRest(it) else it }
                }
                // On the timers' own seconds, so a countdown shows 0:30 as its half-way beep plays.
                delay(ScreenTicks.delayMs(session.value, clock.now()))
            }
        }
        // Intervals that passed while the app was dead are filled in at once.
        submit { sessions.update { SessionOps.reconcile(it, clock.now()) } }
        viewModelScope.launch {
            session.collect { s -> if (s != null) loadHistory(s) }
        }
        viewModelScope.launch {
            val id = sessions.current()?.templateId ?: return@launch
            val note = templates.get(id)?.template?.note?.takeIf { it.isNotBlank() }
            _ui.update { it.copy(templateNote = note) }
        }
    }

    private fun submit(job: suspend () -> Unit) {
        queue.trySend(job)
    }

    private suspend fun loadHistory(s: Session) {
        val names = s.blocks.flatMap { b -> b.exercises.map { it.name } }.filter { it !in loaded }
        if (names.isEmpty()) return
        loaded += names
        val last = HashMap<String, List<Entry>>()
        val records = HashMap<String, PrIndex>()
        val past = HashMap<String, Past>()
        // Its name too: workouts done before the app, or imported, have no template. Not started
        // from a saved workout: any workout counts.
        val name = s.templateId?.let { templates.get(it)?.template?.name ?: s.name }
        val known = history.pulled()
        for (n in names) {
            last[n] = history.lastSession(n, s.startedAt)
            val fields = s.blocks.flatMap { it.exercises }.first { it.name == n }.fields
            past[n] = Past(history.sessionsOf(n, s.templateId, name, s.startedAt), history.handWeights(n))
            records[n] = PrIndex.of(history.exerciseHistory(n).filter { it.start < s.startedAt }, fields, known)
        }
        _ui.update { it.copy(lastTime = it.lastTime + last, records = it.records + records, past = it.past + past) }
    }

    // ---------------------------------------------------------------- MenuActions

    override fun edit(op: (Session) -> Session) = submit {
        val out = sessions.update(op) ?: return@submit
        _ui.value.target?.let { t -> if (SessionOps.locate(out, t.setId) == null) closePad() }
    }

    override fun deleteSet(setId: Long) = submit {
        var deleted: SessionOps.DeletedSet? = null
        sessions.update { s -> SessionOps.deleteSet(s, setId)?.let { (out, d) -> deleted = d; out } ?: s }
        if (deleted != null) _ui.update { it.copy(undo = deleted) }
        if (_ui.value.target?.setId == setId) closePad()
    }

    override fun deleteBlock(blockId: Long) {
        val done = session.value?.blocks?.firstOrNull { it.id == blockId }?.exercises?.sumOf { e -> e.sets.count { it.done } } ?: 0
        if (done > 0) _ui.update { it.copy(confirm = Confirm.DeleteBlock(blockId, done)) }
        else super.deleteBlock(blockId)
    }

    override fun removeExercise(exerciseId: Long) {
        val s = session.value ?: return
        val done = s.blocks.flatMap { it.exercises }.firstOrNull { it.id == exerciseId }?.sets?.count { it.done } ?: 0
        if (done > 0) _ui.update { it.copy(confirm = Confirm.RemoveExercise(exerciseId, done)) }
        else super.removeExercise(exerciseId)
    }

    fun undoDelete() {
        val d = _ui.value.undo ?: return
        _ui.update { it.copy(undo = null) }
        edit { SessionOps.restoreSet(it, d) }
    }

    fun undoShown() = _ui.update { it.copy(undo = null) }

    /** Remind to go up after this many sessions at the same weight; 0 = never. */
    val weightReminder: StateFlow<Int> = settings.weightReminder.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    /** The progression chip: take the step, or wave it away for this workout. */
    fun applyProgression(g: dev.johboh.workouttracker.domain.session.Progression.Suggestion) =
        edit { dev.johboh.workouttracker.domain.session.Progression.apply(it, g) }

    fun dismissProgression(exerciseId: Long) = _ui.update { it.copy(noProgression = it.noProgression + exerciseId) }

    override fun pick(p: PickFor) {
        handle[PENDING] = encodePick(p)
        closePad()
        _ui.update { it.copy(pick = p, sheet = null) }
    }

    fun pickOpened() = _ui.update { it.copy(pick = null) }

    override fun dialog(d: EditDialog) = _ui.update { it.copy(dialog = d, sheet = null) }

    fun dismissDialog() = _ui.update { it.copy(dialog = null) }

    override fun now(): Long = clock.now()

    override fun info(exerciseName: String) = _ui.update { it.copy(info = exerciseName, sheet = null) }

    override val canHistory: Boolean get() = true
    override fun history(exerciseName: String) = _ui.update { it.copy(history = exerciseName, sheet = null) }
    fun historyOpened() = _ui.update { it.copy(history = null) }

    // ---------------------------------------------------------------- swap exercise

    /** The Swap exercise sheet (suggestions from the server). */
    val swap = SwapController(suggest, viewModelScope)

    override val canSwap: Boolean get() = hasServer() && session.value?.mode == SessionMode.Live

    override fun swap(exerciseId: Long) {
        val s = session.value ?: return
        closePad()
        _ui.update { it.copy(sheet = null) }
        swap.open(s, exerciseId)
    }

    /** An option was picked: it takes the exercise's place, with its planned sets. */
    fun swapTo(option: dev.johboh.workouttracker.data.swap.SwapOptionDto) {
        val st = swap.state.value ?: return
        swap.close()
        submit {
            val ref = exercises.lookup().ref(option.exercise)
            val out = sessions.update { Swaps.swap(it, st.exerciseId, ref, option.sets) } ?: return@submit
            _ui.value.target?.let { t -> if (SessionOps.locate(out, t.setId) == null) closePad() }
        }
    }

    fun infoOpened() = _ui.update { it.copy(info = null) }

    fun openSheet(sheet: Sheet) {
        closePad()
        _ui.update { it.copy(sheet = sheet) }
    }

    fun dismissSheet() = _ui.update { it.copy(sheet = null) }

    /** The picker returned. */
    fun onPicked(names: List<String>) {
        val p = handle.get<String>(PENDING)?.let(::decodePick) ?: return
        handle.remove<String>(PENDING)
        if (names.isEmpty()) return
        viewModelScope.launch {
            val lookup = exercises.lookup()
            val refs = names.map(lookup::ref)
            // An EMOM: its sheet, each exercise's values from its last EMOM or last time.
            val emom = AddExercises.emomPlan(session.value ?: return@launch, p, refs, lastTime)
            if (emom != null) return@launch dialog(EditDialog.EmomSetup(emom))
            // Done before: ask whether to start from last time (any workout); else add them empty.
            val offer = AddExercises.offer(p, refs, lastTime)
            if (offer != null) _ui.update { it.copy(offer = offer) } else add(p, refs, emptyMap())
        }
    }

    /** The answer to "Start from last time?": "Use these sets" or "Start empty". */
    fun answerOffer(use: Boolean) {
        val o = _ui.value.offer ?: return
        _ui.update { it.copy(offer = null) }
        add(o.pick, o.refs, AddExercises.planned(o, use), AddExercises.setups(o))
    }

    fun dismissOffer() = _ui.update { it.copy(offer = null) }

    private fun add(
        p: PickFor,
        refs: List<ExerciseRef>,
        planned: Map<String, List<TSet>>,
        setups: Map<String, kotlinx.serialization.json.JsonObject> = emptyMap(),
    ) = submit {
        sessions.update { s -> AddExercises.apply(s, p, refs, planned, DEFAULT_SETS, DEFAULT_ROUNDS, DEFAULT_EMOM_ROUNDS, setups) }
    }

    // ---------------------------------------------------------------- ticking, timers

    private val restByExercise: StateFlow<Map<String, Int>> = settings.restByExercise.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    private val defaultRestSeconds: StateFlow<Int> = settings.restSeconds.stateIn(viewModelScope, SharingStarted.Eagerly, SettingsStore.DEFAULT_REST_SECONDS)

    override val canRest: Boolean get() = true
    override fun restOf(exerciseName: String): Int? = restByExercise.value[exerciseName]
    override fun setRest(exerciseName: String, seconds: Int?) {
        viewModelScope.launch { settings.setRestFor(exerciseName, seconds) }
    }
    override fun defaultRest(): Int = defaultRestSeconds.value

    fun onTick(setId: Long) = submit { ticker.toggle(setId) }

    /**
     * A double tap on the workout's last unticked set: the set is ticked (the first tap's tick,
     * queued before this, usually did that already) and, with every set done, [then] goes on as the
     * Finish button does.
     */
    fun tickAndFinish(setId: Long, then: () -> Unit) {
        closePad()
        submit {
            val options = ticker.options(setId)
            val out = sessions.update { SessionOps.tick(it, setId, clock.now(), options) } ?: return@submit
            if (SessionOps.pendingCount(out) == 0) then()
        }
    }

    /**
     * The ▶ on a set logged by time: holds it ([SessionOps.startHold]), both sides in turn for an
     * exercise done one side at a time.
     */
    fun startHold(setId: Long) {
        closePad()
        submit {
            val options = ticker.options(setId)
            val name = sessions.current()?.let { SessionOps.locate(it, setId) }?.exercise?.name ?: return@submit
            val perSide = exercises.observeHowLogged().first()[name]?.perSide == true
            val now = clock.now()
            sessions.update { SessionOps.startHold(it, setId, now, sides = if (perSide) 2 else 1, options = options) }
        }
    }

    fun stopHold() = edit { SessionOps.stopHold(it, clock.now()) }
    fun cancelHold() = edit { SessionOps.cancelHold(it) }
    fun adjustHold(deltaMs: Long) = edit { SessionOps.adjustHold(it, deltaMs) }

    fun startRest() = submit {
        val ms = settings.restSeconds.first().takeIf { it > 0 }.let { it ?: SettingsStore.DEFAULT_REST_SECONDS } * 1000L
        sessions.update { SessionOps.startRest(it, clock.now(), ms) }
    }

    fun pauseRest() = edit { SessionOps.pauseRest(it, clock.now()) }
    fun resumeRest() = edit { SessionOps.resumeRest(it, clock.now()) }
    fun resetRest() = edit { SessionOps.resetRest(it, clock.now()) }
    fun dismissRest() = edit { SessionOps.dismissRest(it) }

    /** +/- on the running rest timer. */
    fun adjustRest(deltaMs: Long) = edit { s ->
        when (val r = s.rest) {
            is dev.johboh.workouttracker.domain.model.RestTimer.Running ->
                s.copy(rest = r.copy(endsAt = maxOf(clock.now(), r.endsAt + deltaMs)))
            is dev.johboh.workouttracker.domain.model.RestTimer.Paused ->
                s.copy(rest = r.copy(remainingMs = (r.remainingMs + deltaMs).coerceAtLeast(0)))
            null -> s
        }
    }

    fun startEmom(blockId: Long) = submit {
        val ready = settings.emomGetReadySeconds.first() * 1000L
        sessions.update { SessionOps.startEmom(it, blockId, clock.now(), ready) }
    }
    fun stopEmom(blockId: Long) = edit { SessionOps.stopEmom(it, blockId, clock.now()) }
    fun pauseEmom(blockId: Long) = edit { SessionOps.pauseEmom(it, blockId, clock.now()) }
    fun resumeEmom(blockId: Long) = edit { SessionOps.resumeEmom(it, blockId, clock.now()) }

    // ---------------------------------------------------------------- workout settings

    fun openSettings() = _ui.update { it.copy(settingsOpen = true, sheet = null).also { closePad() } }

    fun closeSettings() = _ui.update { it.copy(settingsOpen = false) }

    fun saveSettings(name: String, comment: String, startedAt: Long, bodyweight: Double?) {
        edit { s ->
            var out = SessionOps.rename(s, name.trim().ifEmpty { s.name })
            out = SessionOps.setComment(out, comment)
            if (s.mode == SessionMode.Live) out = SessionOps.setStartedAt(out, minOf(startedAt, clock.now()))
            if (bodyweight != null && bodyweight > 0 && bodyweight != s.bodyweight) out = out.copy(bodyweight = bodyweight)
            out
        }
        closeSettings()
    }

    // ---------------------------------------------------------------- finish

    /** "Mark all as done" before finishing: every set not done is ticked now. */
    fun markAllDone(then: () -> Unit) {
        submit {
            sessions.update { SessionOps.markAllDone(it, clock.now()) }
            then()
        }
    }

    // ---------------------------------------------------------------- discard

    fun askDiscard() = _ui.update { it.copy(confirm = Confirm.Discard) }

    fun dismissConfirm() = _ui.update { it.copy(confirm = null) }

    fun confirm() {
        val c = _ui.value.confirm ?: return
        _ui.update { it.copy(confirm = null) }
        when (c) {
            Confirm.Discard -> submit { sessions.discard() }
            is Confirm.DeleteBlock -> super.deleteBlock(c.blockId)
            is Confirm.RemoveExercise -> super.removeExercise(c.exerciseId)
        }
    }

    // ---------------------------------------------------------------- number pad

    fun onCell(setId: Long, field: Field) {
        val s = session.value ?: return
        val loc = SessionOps.locate(s, setId) ?: return
        val value = loc.exercise.sets[loc.index].values[field]
        _ui.update { it.copy(target = PadTarget(setId, field), buffer = PadBuffer.of(field, value), sheet = null) }
    }

    fun onKey(key: PadKey) {
        val t = _ui.value.target ?: return
        val b = (_ui.value.buffer ?: return).press(key)
        _ui.update { it.copy(buffer = b) }
        edit { SessionOps.setValue(it, t.setId, t.field, b.value) }
    }

    fun onNext() {
        val t = _ui.value.target ?: return
        val s = session.value ?: return
        val next = PadOrder.next(s, t, live = true)
        if (next == null) closePad() else onCell(next.setId, next.field)
    }

    fun closePad() = _ui.update { it.copy(target = null, buffer = null) }

    companion object {
        const val DEFAULT_SETS = 3
        const val DEFAULT_ROUNDS = 3
        const val DEFAULT_EMOM_ROUNDS = 5
        private const val PENDING = "pending_pick"

        fun encodePick(p: PickFor): String = when (p) {
            PickFor.Exercises -> "exercises"
            PickFor.Circuit -> "circuit"
            PickFor.Emom -> "emom"
            is PickFor.AddToBlock -> "add:${p.blockId}"
            is PickFor.Change -> "change:${p.exerciseId}"
        }

        fun decodePick(s: String): PickFor? = when {
            s == "exercises" -> PickFor.Exercises
            s == "circuit" -> PickFor.Circuit
            s == "emom" -> PickFor.Emom
            s.startsWith("add:") -> s.removePrefix("add:").toLongOrNull()?.let { PickFor.AddToBlock(it) }
            s.startsWith("change:") -> s.removePrefix("change:").toLongOrNull()?.let { PickFor.Change(it) }
            else -> null
        }
    }
}
