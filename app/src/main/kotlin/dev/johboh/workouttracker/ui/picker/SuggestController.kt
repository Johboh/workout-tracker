package dev.johboh.workouttracker.ui.picker

import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.data.swap.SuggestRequest
import dev.johboh.workouttracker.data.swap.SwapDto
import dev.johboh.workouttracker.data.swap.SwapOptionDto
import dev.johboh.workouttracker.data.swap.SwapSuggestions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The picker's Smart shuffle section. */
data class SuggestState(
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
 * The picker's Smart shuffle section, apart from Android so it can be tested: POST /suggest for
 * exercises that fit the workout; Show others asks again without every option shown so far.
 */
class SuggestController(
    private val suggest: suspend (SuggestRequest) -> ApiResult<SwapDto>,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<SuggestState?>(null)
    val state: StateFlow<SuggestState?> = _state.asStateFlow()

    private var base: SuggestRequest? = null
    private var job: Job? = null

    fun open(request: SuggestRequest) {
        base = request
        _state.value = SuggestState()
        load(request)
    }

    fun showOthers() {
        val st = _state.value ?: return
        if (st.loading || st.exhausted || st.error != null) return
        load(base?.copy(exclude = base!!.exclude + st.options.map { it.exercise }) ?: return)
    }

    /** After a failure: the same request again. */
    fun retry() {
        val st = _state.value ?: return
        if (st.loading) return
        load(base?.copy(exclude = base!!.exclude + st.options.map { it.exercise }) ?: return)
    }

    private fun load(request: SuggestRequest) {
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
                    is ApiResult.HttpError -> st.copy(loading = false, error = result.message)
                }
            }
        }
    }
}
