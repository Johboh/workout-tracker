package dev.johboh.workouttracker.data.repo

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.RestTimer
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SetTickerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val db = TestData.memDb()
    private val clock = TestData.FakeClock()
    private val sessions = SessionRepo(db, clock)
    private val settings by lazy { SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "s.preferences_pb") }) }
    private val ticker by lazy { SetTicker(sessions, settings, clock) }

    @After fun close() {
        scope.cancel()
        db.close()
    }

    private suspend fun start(clientId: String = "one") {
        val bench = ExerciseRef("Bench Press", ExerciseKind.WeightReps.fields)
        sessions.start(SessionOps.addExerciseBlock(SessionFactory.empty(clientId, "TEST", clock.now, 72.0), bench, List(3) { SetValues(60.0, 5) }))
    }

    private suspend fun sets() = sessions.current()!!.sets.toList()

    @Test fun `a tick from the widget starts the exercise's own rest, and a second tap changes nothing`() = runTest {
        start()
        settings.setRestFor("Bench Press", 75)
        val id = sets()[0].id
        ticker.set("one", id, done = true)
        val first = clock.now
        clock.now += 1_000
        ticker.set("one", id, done = true)
        assertEquals(listOf(first, null, null), sets().map { it.checkedAt })
        assertEquals(RestTimer.Running(first + 75_000, 75_000), sessions.current()!!.rest)
        ticker.set("one", id, done = false)
        assertEquals(listOf(null, null, null), sets().map { it.checkedAt })
    }

    @Test fun `a widget still showing another workout ticks nothing`() = runTest {
        start("two")
        ticker.set("one", sets()[0].id, done = true)
        assertEquals(0, sets().count { it.done })
        sessions.discard()
        ticker.set("two", 1, done = true)
    }

    @Test fun `the workout screen's tap turns a set on and off`() = runTest {
        start()
        val id = sets()[1].id
        ticker.toggle(id)
        assertEquals(listOf(false, true, false), sets().map { it.done })
        ticker.toggle(id)
        assertEquals(0, sets().count { it.done })
    }
}
