package dev.johboh.workouttracker.data.rower

import dev.johboh.workouttracker.data.diagnostics.DiagnosticsLog
import dev.johboh.workouttracker.data.repo.SessionRepo
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.rower.Erg
import dev.johboh.workouttracker.domain.rower.FoundMonitor
import dev.johboh.workouttracker.domain.rower.RowerFill
import dev.johboh.workouttracker.domain.rower.RowerPiece
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The rower and the workout: the exercise the monitor rows for ([linked], chosen where it was
 * connected), whose next set every finished piece fills and ticks. When the workout ends the
 * monitor is let go.
 */
class RowerLink(
    val rower: RowerClient,
    private val sessions: SessionRepo,
    private val settings: SettingsStore,
    private val clock: Clock,
    private val scope: CoroutineScope,
    /** Called when a monitor is looked for, on screen: keeps the app running until it is let go ([RowerService]). */
    private val keepRunning: () -> Unit,
) {
    private val _linked = MutableStateFlow<Long?>(null)
    val linked: StateFlow<Long?> = _linked.asStateFlow()

    private val _erg = MutableStateFlow(Erg.Row)
    /** The machine [linked] is done on: what to call it. */
    val erg: StateFlow<Erg> = _erg.asStateFlow()

    /** The monitor connected to last, in this workout or one before. */
    val lastUsed: StateFlow<FoundMonitor?> = settings.lastRower.stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch { rower.status.collect { if (it is RowerClient.Status.Connected) settings.setLastRower(it.monitor) } }
        scope.launch { rower.finished.collect { fill(it) } }
        scope.launch {
            combine(rower.status, sessions.session, ::nothingLeft).distinctUntilChanged().collect { if (it) withContext(Dispatchers.Main) { unlink() } }
        }
        scope.launch {
            sessions.session.map { it != null && it.mode == SessionMode.Live }.distinctUntilChanged().collect { live ->
                if (!live) withContext(Dispatchers.Main) { unlink() }
            }
        }
    }

    /** The last set is in and the monitor went to sleep: nothing to wait for any more. */
    private fun nothingLeft(status: RowerClient.Status, s: Session?): Boolean {
        val sets = s?.blocks?.flatMap { it.exercises }?.firstOrNull { it.id == _linked.value }?.sets ?: return false
        return status is RowerClient.Status.Reconnecting && sets.isNotEmpty() && sets.all { it.done }
    }

    /**
     * Connects (if not yet) and rows for [exerciseId] from now on. Another kind of machine has a monitor of its own:
     * the one before is let go, and it is looked for.
     */
    fun link(exerciseId: Long, erg: Erg = Erg.Row) {
        val other = _linked.value != null && erg != _erg.value
        DiagnosticsLog.log("rower") { "Asked to connect a $erg for exercise #$exerciseId" }
        if (other) rower.disconnect()
        select(exerciseId, erg)
        rower.connect(lastUsed.value.takeIf { !other })
        if (RowerService.neededFor(rower.status.value)) keepRunning()
    }

    /** Rows for [exerciseId], connected or not (the tests fill sets through [fill]). */
    fun select(exerciseId: Long, erg: Erg = Erg.Row) {
        _erg.value = erg
        _linked.value = exerciseId
    }

    fun unlink() {
        if (_linked.value != null) DiagnosticsLog.log("rower") { "Let go" }
        _linked.value = null
        rower.disconnect()
    }

    /** "Fill set": the piece as it is now into the next set, without waiting for its end. */
    fun fillNow() = scope.launch {
        DiagnosticsLog.log("rower") { "Fill set was tapped" }
        fill(rower.take())
    }

    /** Fills the linked exercise's next set with [piece]; public for the tests (there is no erg in the emulator). */
    suspend fun fill(piece: RowerPiece) {
        val id = _linked.value
        DiagnosticsLog.log("rower") { "Into the next set of ${id?.let { "#$it" } ?: "nothing: no exercise is linked"}: ${Math.round(piece.distanceM)} m, ${Math.round(piece.elapsedSec)} s, summary ${piece.summary}" }
        if (id == null) return
        // The rower's own rest time (its menu), else the default.
        val name = sessions.current()?.blocks?.flatMap { it.exercises }?.firstOrNull { it.id == id }?.name
        val rest = name?.let { settings.restByExercise.first()[it] } ?: settings.restSeconds.first()
        val options = SessionOps.TickOptions(
            restMs = rest.takeIf { it > 0 }?.let { it * 1000L },
            autoAdvance = settings.autoAdvance.first(),
        )
        val now = clock.now()
        sessions.update { s -> if (s.mode == SessionMode.Live) RowerFill.apply(s, id, piece, now, options) else s }
    }
}
