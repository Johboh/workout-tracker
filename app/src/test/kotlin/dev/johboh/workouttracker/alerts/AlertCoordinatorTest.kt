package dev.johboh.workouttracker.alerts

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.repo.SessionRepo
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.HoldTimer
import dev.johboh.workouttracker.domain.model.RestTimer
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.time.Alerts.Kind
import dev.johboh.workouttracker.domain.time.Clock
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The timers' sounds with the app on the screen, in real time. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AlertCoordinatorTest {
    @get:Rule val tmp = TemporaryFolder()
    private val db = TestData.memDb()
    private val clock = Clock.System
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val sessions = SessionRepo(db, clock)
    private val settings = SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "s.preferences_pb") })

    /** Each sound with whether it is heard, when it starts; and those that got to their end. */
    private val started = CopyOnWriteArrayList<Pair<Kind, Boolean>>()
    private val ended = CopyOnWriteArrayList<Kind>()
    private val prepared = CopyOnWriteArrayList<Kind>()
    private val alerts = AlertCoordinator(
        RuntimeEnvironment.getApplication(), sessions,
        { kind, sound, _ -> started += kind to sound; delay(300); ended += kind },
        { kinds, _ -> prepared += kinds },
        settings, clock, scope,
    )

    @After fun close() {
        scope.cancel()
        db.close()
    }

    /** A plank held from now on for [holdMs], and with [restMs] a rest timer as well. */
    private suspend fun hold(holdMs: Long, restMs: Long? = null) {
        val plank = ExerciseRef("Plank", listOf(Field.Time))
        val s = SessionOps.addExerciseBlock(SessionFactory.empty("c", "W", clock.now(), 72.0), plank, listOf(SetValues(timeSec = 1), SetValues(timeSec = 1)))
        val now = clock.now()
        sessions.start(
            s.copy(
                hold = HoldTimer(s.blocks[0].exercises[0].sets[0].id, startsAt = now - 1, targetMs = holdMs),
                rest = restMs?.let { RestTimer.Running(now + it, it) },
            ),
        )
        alerts.setForeground(true)
        alerts.start()
    }

    @Test fun `the end of a held set is heard to its end, though the set is saved meanwhile`() = runBlocking {
        hold(3_000)
        withTimeout(10_000) { while (started.isEmpty()) delay(1) }
        // What the screen does just after the last second: the set is logged and the hold is gone.
        delay(5)
        sessions.update { SessionOps.reconcile(it, clock.now()) }
        assertEquals(null, sessions.current()!!.hold)
        delay(700)
        assertEquals(listOf(Kind.LongTone to true), started.toList())
        assertEquals(listOf(Kind.LongTone), ended.toList())
        assertEquals("made before it was due", Kind.LongTone, prepared.first())
    }

    @Test fun `rest and a held set are muted each on its own`() = runBlocking {
        settings.setRestSound(false)
        hold(3_000, restMs = 3_600)
        withTimeout(10_000) { while (ended.size < 2) delay(5) }
        assertEquals(listOf(Kind.LongTone to true, Kind.RestDone to false), started.toList())
    }
}
