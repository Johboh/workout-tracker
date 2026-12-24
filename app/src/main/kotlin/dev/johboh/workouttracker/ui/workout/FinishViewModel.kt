package dev.johboh.workouttracker.ui.workout

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.johboh.workouttracker.data.repo.SessionRepo
import dev.johboh.workouttracker.data.repo.TemplateRepo
import dev.johboh.workouttracker.data.repo.WorkoutSaver
import dev.johboh.workouttracker.data.sync.SyncScheduler
import dev.johboh.workouttracker.domain.format.FinishInfo
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.session.Swaps
import dev.johboh.workouttracker.domain.template.ShapeChange
import dev.johboh.workouttracker.domain.template.TemplateUpdate
import dev.johboh.workouttracker.domain.time.Clock
import dev.johboh.workouttracker.domain.time.FinishTimes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FinishState(
    val loading: Boolean = true,
    val editing: Boolean = false,
    val name: String = "",
    val comment: String = "",
    val start: Long = 0,
    val end: Long = 0,
    /** The workout was left open: the end proposed is the last tick + 5 min. */
    val lastTick: Long? = null,
    val setsDone: Int = 0,
    val exercisesDone: Int = 0,
    val timeProblems: List<FinishTimes.Problem> = emptyList(),
    /** The server would refuse the workout (EntryValidator); shown, nothing saved. */
    val invalid: List<String> = emptyList(),
    val saving: Boolean = false,
    val savedKey: String? = null,
    /** A workout done in the app (not an edit of a logged one): its summary celebrates. */
    val live: Boolean = false,
    /** The shape changes against the template, shown with a switch; null when there are none. */
    val question: UpdateQuestion? = null,
    /** The switch: the changes update the template (carry-over "structure"). Off by default. */
    val updateTemplate: Boolean = false,
) {
    val nameMissing: Boolean get() = name.isBlank()
    val canSave: Boolean get() = !loading && !saving && setsDone > 0 && !nameMissing && timeProblems.isEmpty()
}

/**
 * "Keep these changes for next time?": the workout's shape differs from its template's (sets or
 * exercises added or deleted, a new order, a Smart shuffle), one line per change. Weights and reps
 * carry over either way, without asking.
 */
data class UpdateQuestion(val templateName: String, val changes: List<String>) {
    companion object {
        /**
         * Only for a new workout from a template that is not fixed (never for I feel lucky, an
         * empty workout or an edit). Null when there is nothing to ask.
         */
        fun of(s: Session, template: Template?): UpdateQuestion? {
            if (s.mode is SessionMode.Edit || s.templateId == null || template == null || template.fixed) return null
            val changes = ShapeChange.of(template, s).map { it.text }
            return if (changes.isEmpty()) null else UpdateQuestion(template.name, changes)
        }
    }
}

/** The Finish screen: times, name and comment, then the save. */
class FinishViewModel(
    private val sessions: SessionRepo,
    private val saver: WorkoutSaver,
    private val templates: TemplateRepo,
    private val scheduler: SyncScheduler,
    private val clock: Clock,
) : ViewModel() {
    private val _state = MutableStateFlow(FinishState())
    val state: StateFlow<FinishState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val s = sessions.current() ?: return@launch
            val now = clock.now()
            val d = FinishTimes.defaults(s, now)
            val done = s.blocks.flatMap { it.exercises }.filter { e -> e.sets.any { it.done } }
            _state.value = FinishState(
                loading = false,
                editing = (s.mode as? SessionMode.Edit)?.asNew == false,
                live = s.mode is SessionMode.Live,
                name = s.name,
                comment = s.comment.orEmpty(),
                start = d.start,
                end = d.end,
                lastTick = if (d.endFromLastTick) s.sets.mapNotNull { it.checkedAt }.maxOrNull() else null,
                setsDone = done.sumOf { e -> e.sets.count { it.done } },
                exercisesDone = done.map { it.name }.distinct().size,
                question = UpdateQuestion.of(s, s.templateId?.let { templates.get(it) }?.template),
            ).validated(now)
        }
    }

    private fun FinishState.validated(now: Long = clock.now()) = copy(timeProblems = FinishTimes.validate(start, end, now))

    fun setName(v: String) = _state.update { it.copy(name = v, invalid = emptyList()) }
    fun setComment(v: String) = _state.update { it.copy(comment = v, invalid = emptyList()) }
    fun setStart(v: Long) = _state.update { it.copy(start = v, invalid = emptyList()).validated() }
    fun setEnd(v: Long) = _state.update { it.copy(end = v, lastTick = null, invalid = emptyList()).validated() }

    fun setUpdateTemplate(v: Boolean) = _state.update { it.copy(updateTemplate = v) }

    /**
     * Saves. With shape changes, the switch decides: on sends "structure" and keeps the Smart
     * shuffles in the template; off sends "values" and keeps none.
     */
    fun save() {
        val s = _state.value.validated()
        _state.value = s
        if (!s.canSave) return
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            if (s.question == null) return@launch commit(null)
            sessions.update { Swaps.keepAll(it, s.updateTemplate) }
            commit(if (s.updateTemplate) TemplateUpdate.Structure else TemplateUpdate.Values)
        }
    }

    private suspend fun commit(update: TemplateUpdate?) {
        val s = _state.value
        run {
            val info = FinishInfo(s.name.trim(), s.start, s.end, s.comment.trim().ifEmpty { null })
            when (val r = saver.finish(info, update)) {
                is WorkoutSaver.Result.Saved -> {
                    scheduler.request()
                    _state.update { it.copy(saving = false, savedKey = r.key) }
                }
                is WorkoutSaver.Result.Invalid -> _state.update { it.copy(saving = false, invalid = r.problems) }
                WorkoutSaver.Result.NoSession -> _state.update { it.copy(saving = false) }
            }
        }
    }
}
