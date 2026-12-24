package dev.johboh.workouttracker

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.johboh.workouttracker.alerts.SessionNotifications
import dev.johboh.workouttracker.domain.format.FinishInfo
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.data.repo.WorkoutSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The ongoing notification is there exactly while a workout is in progress. Offline throughout. */
@RunWith(AndroidJUnit4::class)
class NotificationTest {
    private val i = InstrumentationRegistry.getInstrumentation()
    private val c get() = i.targetContext.container
    private val nm get() = i.targetContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    @Before fun isolate() = runBlocking {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            i.uiAutomation.grantRuntimePermission(i.targetContext.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        }
        c.settings.setServerUrl(TemplateEditorTest.OFFLINE_URL)
        c.syncEngine.run()
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
    }

    @After fun restore() = runBlocking {
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        c.settings.setServerUrl(TestServer.url)
        Unit
    }

    private fun ongoing(): Notification? = nm.activeNotifications.firstOrNull { it.id == SessionNotifications.ID }?.notification

    private fun waitUntil(what: String, check: () -> Boolean) {
        val until = System.currentTimeMillis() + 10_000
        while (!check()) {
            if (System.currentTimeMillis() > until) throw AssertionError(what)
            Thread.sleep(100)
        }
    }

    @Test fun shownWhileAWorkoutIsInProgressAndGoneAfterDiscard() = runBlocking {
        c.starter.empty("TEST Notification")
        waitUntil("notification shown") { ongoing() != null }
        val n = ongoing()!!
        assertTrue(n.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertTrue(n.contentIntent != null)
        c.sessions.discard()
        waitUntil("notification gone after discard") { ongoing() == null }
    }

    @Test fun showsTheNextSetAndCountsDownTheRest() = runBlocking {
        c.starter.empty("TEST Notification")
        c.sessions.update { SessionOps.addExerciseBlock(it, ExerciseRef("Romanian Deadlift", ExerciseKind.WeightReps.fields), List(3) { SetValues(weight = 60.0, reps = 8) }) }
        fun text() = ongoing()?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        waitUntil("next set shown") { text() == "Romanian Deadlift 1/3" }
        assertTrue(ongoing()!!.extras.getBoolean(Notification.EXTRA_SHOW_WHEN).not())
        c.sessions.update { s -> SessionOps.tick(s, s.sets.first().id, c.clock.now(), SessionOps.TickOptions(restMs = 90_000)) }
        waitUntil("rest countdown shown") {
            val n = ongoing()
            text() == "Romanian Deadlift 2/3" && n!!.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN) && n.`when` > c.clock.now()
        }
        c.sessions.discard()
    }

    @Test fun goneAfterFinish() = runBlocking {
        c.starter.empty("TEST Notification")
        c.sessions.update { SessionOps.addExerciseBlock(it, ExerciseRef("Bench Press", ExerciseKind.WeightReps.fields), listOf(SetValues(weight = 60.0, reps = 5))) }
        c.sessions.update { s -> SessionOps.tick(s, s.sets.first().id, c.clock.now()) }
        waitUntil("notification shown") { ongoing() != null }
        val s = c.sessions.current()!!
        WorkoutSaver(c.database, c.sessions, c.clock).finish(FinishInfo("TEST Notification", s.startedAt, c.clock.now() + 1))
        waitUntil("notification gone after finish") { ongoing() == null }
    }
}
