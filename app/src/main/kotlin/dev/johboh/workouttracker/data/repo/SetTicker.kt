package dev.johboh.workouttracker.data.repo

import dev.johboh.workouttracker.data.diagnostics.DiagnosticsLog
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.time.Clock
import kotlinx.coroutines.flow.first

/** Ticks sets of the active session, from the workout screen and from the widget. */
class SetTicker(private val sessions: SessionRepo, private val settings: SettingsStore, private val clock: Clock) {

    /** The rest after [setId]'s exercise: its own (set in its menu), else the default. */
    suspend fun options(setId: Long): SessionOps.TickOptions {
        val name = sessions.current()?.let { SessionOps.locate(it, setId) }?.exercise?.name
        val rest = name?.let { settings.restByExercise.first()[it] } ?: settings.restSeconds.first()
        return SessionOps.TickOptions(
            restMs = rest.takeIf { it > 0 }?.let { it * 1000L },
            autoAdvance = settings.autoAdvance.first(),
        )
    }

    /** Ticks the set, or unticks it when it is done. */
    suspend fun toggle(setId: Long) {
        val options = options(setId)
        val now = clock.now()
        sessions.update { s ->
            val loc = SessionOps.locate(s, setId) ?: return@update s
            if (loc.exercise.sets[loc.index].done) SessionOps.untick(s, setId) else SessionOps.tick(s, setId, now, options)
        }
    }

    /**
     * Makes the set done or not, whatever it is now, so a second tap on a widget that has not
     * redrawn yet changes nothing. Nothing either when the live workout is no longer [clientId]:
     * set ids start over in each one.
     */
    suspend fun set(clientId: String, setId: Long, done: Boolean) {
        DiagnosticsLog.log("workout") { "Asked by the widget or the notification: set #$setId ${if (done) "done" else "not done"}" }
        val options = options(setId)
        val now = clock.now()
        sessions.update { s ->
            when {
                s.clientId != clientId || s.mode != SessionMode.Live -> s
                done -> SessionOps.tick(s, setId, now, options)
                else -> SessionOps.untick(s, setId)
            }
        }
    }
}
