package dev.johboh.workouttracker.ui.workout

import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.data.swap.SwapDto
import dev.johboh.workouttracker.data.swap.SwapOptionDto
import dev.johboh.workouttracker.data.swap.SwapRequest
import dev.johboh.workouttracker.data.swap.SwapSuggestions
import dev.johboh.workouttracker.domain.model.Session
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The Swap exercise sheet. */
data class SwapState(
    val exerciseId: Long,
    val exercise: String,
    /** Sets of it already done: the swap replaces them. */
    val doneSets: Int,
    /** Every option shown so far, in order. */
    val options: List<SwapOptionDto> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    /** Fewer options fit than asked for. */
    val short: String? = null,
    /** Show others would find nothing more. */
    val exhausted: Boolean = false,
)

/**
 * The Swap exercise sheet's logic, apart from Android so it can be tested. Opening asks for
 * [SwapSuggestions.COUNT] options; Show others asks again without every option shown so far and
 * adds what comes back. Nothing is stored anywhere until an option is picked.
 */
class SwapController(
    private val suggest: suspend (SwapRequest) -> ApiResult<SwapDto>,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<SwapState?>(null)
    val state: StateFlow<SwapState?> = _state.asStateFlow()

    private var base: SwapRequest? = null
    private var job: Job? = null

    /** [skipRecent] false in the workout editor: what was done yesterday doesn't matter there. */
    fun open(s: Session, exerciseId: Long, skipRecent: Boolean = true) {
        val request = SwapSuggestions.request(s, exerciseId, skipRecent = skipRecent) ?: return
        val done = s.blocks.flatMap { it.exercises }.first { it.id == exerciseId }.sets.count { it.done }
        base = request
        _state.value = SwapState(exerciseId, request.exercise, done)
        load(request)
    }

    fun showOthers() {
        val st = _state.value ?: return
        if (st.loading || st.exhausted) return
        load(base?.copy(exclude = st.options.map { it.exercise }) ?: return)
    }

    /** After a failure: the same request again. */
    fun retry() {
        val st = _state.value ?: return
        if (st.loading) return
        load(base?.copy(exclude = st.options.map { it.exercise }) ?: return)
    }

    fun close() {
        job?.cancel()
        base = null
        _state.value = null
    }

    private fun load(request: SwapRequest) {
        job?.cancel()
        _state.update { it?.copy(loading = true, error = null) }
        job = scope.launch {
            val result = suggest(request)
            _state.update { st ->
                if (st == null) return@update null
                when (result) {
                    is ApiResult.Ok -> {
                        val fresh = result.value.options.filter { o -> st.options.none { it.exercise == o.exercise } }
                        st.copy(
                            options = st.options + fresh,
                            loading = false,
                            short = SwapSuggestions.shortText(result.value.short, fresh.size),
                            exhausted = fresh.size < request.count || result.value.short != null,
                        )
                    }
                    is ApiResult.Offline -> st.copy(loading = false, error = "Can't reach the server. Smart shuffle needs it: check the connection and try again.")
                    is ApiResult.HttpError -> st.copy(
                        loading = false,
                        error = if (result.code == 404) "${request.exercise} is not in the exercise library, so there is nothing to suggest." else result.message,
                        exhausted = result.code == 404,
                    )
                }
            }
        }
    }
}
