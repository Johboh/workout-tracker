package dev.johboh.workouttracker.ui.lucky

import dev.johboh.workouttracker.data.lucky.Lucky
import dev.johboh.workouttracker.data.lucky.LuckyDto
import dev.johboh.workouttracker.data.lucky.LuckyRequest
import dev.johboh.workouttracker.data.lucky.LuckyWorkout
import dev.johboh.workouttracker.data.net.ApiResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What is being generated: the whole workout, the row, or one pick (by position). */
sealed interface LuckyWork {
    data object All : LuckyWork
    data object Row : LuckyWork
    data class Pick(val index: Int) : LuckyWork
}

data class LuckyState(
    val familiarity: Int = Lucky.DEFAULT_FAMILIARITY,
    val count: Int = Lucky.DEFAULT_COUNT,
    val workout: LuckyWorkout? = null,
    val working: LuckyWork? = LuckyWork.All,
    /** Nothing to show: why. */
    val error: String? = null,
    /** A one-off notice (a snackbar). */
    val message: String? = null,
)

/**
 * The "I feel lucky" screen's logic, apart from Android so it can be tested. Every change asks
 * the server again; nothing is stored. The latest request wins.
 */
class LuckyController(
    private val generate: suspend (LuckyRequest) -> ApiResult<LuckyDto>,
    private val scope: CoroutineScope,
    private val seed: () -> Int = { kotlin.random.Random.nextInt(1, Int.MAX_VALUE) },
) {
    private val _state = MutableStateFlow(LuckyState())
    val state: StateFlow<LuckyState> = _state.asStateFlow()

    /** Exercises replaced one by one since the last full generation: never picked again. */
    private var replaced = listOf<String>()
    /** Row distances replaced so far. */
    private var avoidedRows = listOf<Double>()
    private var job: Job? = null

    /** The best combination for the slider and count: no seed. */
    fun open() = regenerate()

    fun retry() = regenerate()

    /** While dragging: only the text follows. */
    fun setFamiliarity(value: Int) = _state.update { it.copy(familiarity = (Math.round(value / 5.0) * 5).toInt().coerceIn(0, 100)) }

    /** On release. */
    fun familiarityDone() = regenerate()

    fun setCount(count: Int) {
        if (count == _state.value.count) return
        _state.update { it.copy(count = count) }
        regenerate()
    }

    fun shuffle() {
        val w = _state.value.workout ?: return regenerate()
        run(LuckyWork.All, base().copy(avoid = w.names, seed = seed()), onDone = { replaced = emptyList() }) { _, fresh -> fresh }
    }

    fun replace(index: Int) {
        val w = _state.value.workout ?: return
        val name = w.names.getOrNull(index) ?: return
        val excluded = replaced + name
        val request = base().copy(
            keep = w.names.filterIndexed { i, _ -> i != index },
            exclude = excluded,
            rowingKm = w.row?.distanceKm,
            seed = seed(),
        )
        run(LuckyWork.Pick(index), request, "No other exercise fits right now", onDone = { replaced = excluded }) { old, fresh ->
            old?.let { Lucky.replaced(it, index, fresh) }
        }
    }

    fun anotherRow() {
        val w = _state.value.workout ?: return
        val current = w.row?.distanceKm ?: return
        val avoided = (avoidedRows + current).distinct()
        val request = base().copy(keep = w.names, avoidRowingKm = avoided, seed = seed())
        run(LuckyWork.Row, request, "No other distance to suggest", onDone = { avoidedRows = avoided }) { old, fresh ->
            old?.let { Lucky.withNewRow(it, fresh) }
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    private fun base() = _state.value.let { LuckyRequest(familiarity = it.familiarity, count = it.count) }

    private fun regenerate() {
        run(LuckyWork.All, base(), onDone = { replaced = emptyList(); avoidedRows = emptyList() }) { _, fresh -> fresh }
    }

    private fun run(
        work: LuckyWork,
        request: LuckyRequest,
        nothingNew: String = "",
        /** Runs when the answer was used: the lists of what was replaced change only then. */
        onDone: () -> Unit = {},
        merge: (LuckyWorkout?, LuckyWorkout) -> LuckyWorkout?,
    ) {
        job?.cancel()
        _state.update { it.copy(working = work, error = null) }
        job = scope.launch {
            val result = generate(request)
            val s = _state.value
            _state.value = when (result) {
                is ApiResult.Ok -> {
                    val merged = merge(s.workout, Lucky.of(result.value, request.count))
                    if (merged == null) {
                        s.copy(working = null, message = nothingNew)
                    } else {
                        onDone()
                        s.copy(workout = merged, working = null)
                    }
                }
                is ApiResult.Offline -> failed(s, "Can't reach the server. I feel lucky needs it: check the connection and try again.")
                is ApiResult.HttpError -> failed(s, result.message)
            }
        }
    }

    /** With a workout on screen it stays, and the failure is a notice; without one it is the screen. */
    private fun failed(s: LuckyState, message: String) =
        if (s.workout == null) s.copy(working = null, error = message) else s.copy(working = null, message = message)
}
