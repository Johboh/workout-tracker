package dev.johboh.workouttracker.ui.templates

import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.ui.blocks.LastTimeOffer
import dev.johboh.workouttracker.ui.blocks.AddExercises
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.data.repo.TemplateRepo
import dev.johboh.workouttracker.data.sync.SyncScheduler
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.template.TemplateFactory
import dev.johboh.workouttracker.domain.template.TemplateValidator
import dev.johboh.workouttracker.ui.blocks.EditDialog
import dev.johboh.workouttracker.ui.blocks.MenuActions
import dev.johboh.workouttracker.ui.blocks.PadOrder
import dev.johboh.workouttracker.ui.blocks.PadTarget
import dev.johboh.workouttracker.ui.blocks.PickFor
import dev.johboh.workouttracker.ui.blocks.Sheet
import dev.johboh.workouttracker.ui.common.PadBuffer
import dev.johboh.workouttracker.ui.common.PadKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** What the editor keeps across process death: the work so far and what it started from. */
@Serializable
data class EditorDraft(
    val session: Session,
    val note: String,
    /** The template as loaded (null for a new one): "changed" compares against it. */
    val original: Template?,
    /** Doing the workout never changes the template (no carry-over). */
    val fixed: Boolean = false,
)

data class EditorState(
    val loading: Boolean = true,
    val isNew: Boolean = true,
    val session: Session = SessionFactory.empty(EDITOR_ID, "", 0, 0.0),
    val note: String = "",
    val fixed: Boolean = false,
    val changed: Boolean = false,
    val target: PadTarget? = null,
    val buffer: PadBuffer? = null,
    val sheet: Sheet? = null,
    val dialog: EditDialog? = null,
    val errors: List<String> = emptyList(),
    /** The picker to open; the screen navigates and clears it. */
    val pick: PickFor? = null,
    /** The exercise whose info to open. */
    val info: String? = null,
    /** Set once saved: the screen leaves. */
    val savedId: String? = null,
    /** Set once saved as a copy: the screen opens the copy. */
    val copiedId: String? = null,
    /** "Start from last time?" for exercises just picked. */
    val offer: LastTimeOffer? = null,
    val undo: SessionOps.DeletedSet? = null,
    val notFound: Boolean = false,
)

const val EDITOR_ID = "template-editor"

/**
 * Edits a template as a [Session]: every operation is a SessionOps function the active workout
 * shares. Saving validates with the server's rules and queues the upload.
 */
class TemplateEditorViewModel(
    private val templateId: String?,
    private val templates: TemplateRepo,
    private val exercises: ExerciseRepo,
    private val lastTime: dev.johboh.workouttracker.data.repo.LastTimeRepo,
    private val scheduler: SyncScheduler,
    private val handle: SavedStateHandle,
    suggest: suspend (dev.johboh.workouttracker.data.swap.SwapRequest) -> dev.johboh.workouttracker.data.net.ApiResult<dev.johboh.workouttracker.data.swap.SwapDto>,
    /** Smart shuffle asks the server. */
    private val hasServer: () -> Boolean = { true },
) : ViewModel(), MenuActions {
    private val _state = MutableStateFlow(EditorState(isNew = templateId == null))
    val state: StateFlow<EditorState> = _state.asStateFlow()

    private var original: Template? = null
    private var pending: PickFor? = null

    init {
        val saved = handle.get<String>(DRAFT)?.let { runCatching { DomainJson.local.decodeFromString(EditorDraft.serializer(), it) }.getOrNull() }
        if (saved != null) {
            original = saved.original
            pending = handle.get<String>(PENDING)?.let { decodePick(it) }
            setDraft(saved.session, saved.note, loading = false, fixed = saved.fixed)
        } else {
            viewModelScope.launch {
                if (templateId == null) {
                    setDraft(SessionFactory.empty(EDITOR_ID, "", 0, 0.0), "", loading = false)
                    return@launch
                }
                val item = templates.get(templateId)
                if (item == null) {
                    _state.update { it.copy(loading = false, notFound = true) }
                    return@launch
                }
                original = item.template
                val s = SessionFactory.fromTemplate(item.template, templateId, EDITOR_ID, 0, 0.0, exercises.lookup())
                setDraft(s, item.template.note.orEmpty(), loading = false, fixed = item.template.fixed)
            }
        }
    }

    private fun setDraft(session: Session, note: String, loading: Boolean = _state.value.loading, fixed: Boolean = _state.value.fixed) {
        val current = TemplateFactory.fromSession(session, session.name, note).copy(fixed = fixed)
        // The read-only fields the server adds (last_done, can_undo) are not edits.
        val changed = original?.let { it.copy(lastDone = null, canUndo = false) != current }
            ?: (session.name.isNotBlank() || session.blocks.isNotEmpty() || note.isNotBlank() || fixed)
        _state.update { it.copy(loading = loading, session = session, note = note, fixed = fixed, changed = changed) }
        handle[DRAFT] = DomainJson.local.encodeToString(EditorDraft.serializer(), EditorDraft(session, note, original, fixed))
    }

    fun setFixed(fixed: Boolean) = setDraft(_state.value.session, _state.value.note, fixed = fixed)

    // ---------------------------------------------------------------- MenuActions

    override fun edit(op: (Session) -> Session) {
        val s = _state.value.session
        val out = op(s)
        if (out === s) return
        setDraft(out, _state.value.note)
        // The cell being edited may be gone (set deleted, round removed).
        _state.value.target?.let { t -> if (SessionOps.locate(out, t.setId) == null) closePad() }
        if (_state.value.errors.isNotEmpty()) _state.update { it.copy(errors = emptyList()) }
    }

    override fun deleteSet(setId: Long) {
        val (out, deleted) = SessionOps.deleteSet(_state.value.session, setId) ?: return
        setDraft(out, _state.value.note)
        _state.update { it.copy(undo = deleted) }
        if (_state.value.target?.setId == setId) closePad()
    }

    fun undoDelete() {
        val d = _state.value.undo ?: return
        _state.update { it.copy(undo = null) }
        edit { SessionOps.restoreSet(it, d) }
    }

    fun undoShown() = _state.update { it.copy(undo = null) }

    override fun pick(p: PickFor) {
        pending = p
        handle[PENDING] = encodePick(p)
        closePad()
        _state.update { it.copy(pick = p) }
    }

    fun pickOpened() = _state.update { it.copy(pick = null) }

    override fun dialog(d: EditDialog) = _state.update { it.copy(dialog = d, sheet = null) }

    fun dismissDialog() = _state.update { it.copy(dialog = null) }

    override fun info(exerciseName: String) = _state.update { it.copy(info = exerciseName, sheet = null) }

    fun infoOpened() = _state.update { it.copy(info = null) }

    fun openSheet(sheet: Sheet) {
        closePad()
        _state.update { it.copy(sheet = sheet) }
    }

    fun dismissSheet() = _state.update { it.copy(sheet = null) }

    // ---------------------------------------------------------------- smart shuffle

    /** The Smart shuffle sheet: the server's suggestions for another exercise in its place. */
    val swap = dev.johboh.workouttracker.ui.workout.SwapController(suggest, viewModelScope)

    override val canSwap: Boolean get() = hasServer()

    override fun swap(exerciseId: Long) {
        closePad()
        _state.update { it.copy(sheet = null) }
        // A template is for some other day: what was done today or yesterday may be offered.
        swap.open(_state.value.session, exerciseId, skipRecent = false)
    }

    /** An option was picked: it replaces the exercise, with its planned sets. */
    fun swapTo(option: dev.johboh.workouttracker.data.swap.SwapOptionDto) {
        val st = swap.state.value ?: return
        swap.close()
        viewModelScope.launch {
            val ref = exercises.lookup().ref(option.exercise)
            edit { dev.johboh.workouttracker.domain.session.Swaps.swap(it, st.exerciseId, ref, option.sets, record = false) }
        }
    }

    /** The picker returned. */
    fun onPicked(names: List<String>) {
        val p = pending ?: return
        pending = null
        handle.remove<String>(PENDING)
        if (names.isEmpty()) return
        viewModelScope.launch {
            val lookup = exercises.lookup()
            val refs = names.map(lookup::ref)
            // An EMOM: its sheet, each exercise's values from its last EMOM or last time.
            val emom = AddExercises.emomPlan(_state.value.session, p, refs, lastTime)
            if (emom != null) return@launch dialog(EditDialog.EmomSetup(emom))
            // Done before: ask whether to start from last time (any workout); else add them empty.
            val offer = AddExercises.offer(p, refs, lastTime)
            if (offer != null) _state.update { it.copy(offer = offer) } else add(p, refs, emptyMap())
        }
    }

    /** The answer to "Start from last time?": "Use these sets" or "Start empty". */
    fun answerOffer(use: Boolean) {
        val o = _state.value.offer ?: return
        _state.update { it.copy(offer = null) }
        add(o.pick, o.refs, AddExercises.planned(o, use), AddExercises.setups(o))
    }

    fun dismissOffer() = _state.update { it.copy(offer = null) }

    private fun add(
        p: PickFor,
        refs: List<ExerciseRef>,
        planned: Map<String, List<TSet>>,
        setups: Map<String, kotlinx.serialization.json.JsonObject> = emptyMap(),
    ) = edit { s -> AddExercises.apply(s, p, refs, planned, DEFAULT_SETS, DEFAULT_ROUNDS, DEFAULT_EMOM_ROUNDS, setups) }

    // ---------------------------------------------------------------- name, note

    fun rename(name: String) = edit { SessionOps.rename(it, name) }

    fun setNote(note: String) = setDraft(_state.value.session, note)

    // ---------------------------------------------------------------- number pad

    fun onCell(setId: Long, field: dev.johboh.workouttracker.domain.model.Field) {
        val loc = SessionOps.locate(_state.value.session, setId) ?: return
        val value = loc.exercise.sets[loc.index].values[field]
        _state.update { it.copy(target = PadTarget(setId, field), buffer = PadBuffer.of(field, value), sheet = null) }
    }

    fun onKey(key: PadKey) {
        val t = _state.value.target ?: return
        val b = (_state.value.buffer ?: return).press(key)
        _state.update { it.copy(buffer = b) }
        edit { SessionOps.setValue(it, t.setId, t.field, b.value) }
    }

    fun onNext() {
        val t = _state.value.target ?: return
        val next = PadOrder.next(_state.value.session, t, live = false)
        if (next == null) closePad() else onCell(next.setId, next.field)
    }

    fun closePad() = _state.update { it.copy(target = null, buffer = null) }

    // ---------------------------------------------------------------- save

    fun save() {
        val s = _state.value
        val template = TemplateFactory.fromSession(s.session, s.session.name, s.note).copy(fixed = s.fixed)
        val problems = TemplateValidator.validate(template)
        if (problems.isNotEmpty()) {
            _state.update { it.copy(errors = problems) }
            return
        }
        viewModelScope.launch {
            val id = templates.save(templateId, template)
            scheduler.request()
            handle.remove<String>(DRAFT)
            _state.update { it.copy(savedId = id) }
        }
    }

    /**
     * Saves the workout as it is now as a new one named [name]; the one being edited stays as it
     * was saved.
     */
    fun saveAsCopy(name: String) {
        val s = _state.value
        val template = TemplateFactory.fromSession(s.session, name.trim(), s.note).copy(fixed = s.fixed)
        val problems = TemplateValidator.validate(template)
        if (problems.isNotEmpty()) {
            _state.update { it.copy(errors = problems) }
            return
        }
        viewModelScope.launch {
            val id = templates.save(null, template)
            scheduler.request()
            handle.remove<String>(DRAFT)
            _state.update { it.copy(copiedId = id) }
        }
    }

    companion object {
        /** The name a copy is offered. */
        fun copyName(name: String) = if (name.isBlank()) "" else "${name.trim()} (copy)"

        const val DEFAULT_SETS = 3
        const val DEFAULT_ROUNDS = 3
        const val DEFAULT_EMOM_ROUNDS = 5
        private const val DRAFT = "draft"
        private const val PENDING = "pending_pick"

        private fun encodePick(p: PickFor): String = when (p) {
            PickFor.Exercises -> "exercises"
            PickFor.Circuit -> "circuit"
            PickFor.Emom -> "emom"
            is PickFor.AddToBlock -> "add:${p.blockId}"
            is PickFor.Change -> "change:${p.exerciseId}"
        }

        private fun decodePick(s: String): PickFor? = when {
            s == "exercises" -> PickFor.Exercises
            s == "circuit" -> PickFor.Circuit
            s == "emom" -> PickFor.Emom
            s.startsWith("add:") -> s.removePrefix("add:").toLongOrNull()?.let { PickFor.AddToBlock(it) }
            s.startsWith("change:") -> s.removePrefix("change:").toLongOrNull()?.let { PickFor.Change(it) }
            else -> null
        }
    }
}
