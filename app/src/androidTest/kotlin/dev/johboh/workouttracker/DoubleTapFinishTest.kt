package dev.johboh.workouttracker

import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A double tap on the workout's last unticked set ticks it and opens Finish, as the Finish button
 * does; on any other set it ticks and unticks. No rest timer after the last set. Offline.
 */
@RunWith(AndroidJUnit4::class)
class DoubleTapFinishTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val i = InstrumentationRegistry.getInstrumentation()
    private val c get() = i.targetContext.container

    @Before fun isolate() = runBlocking {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            i.uiAutomation.grantRuntimePermission(i.targetContext.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        }
        c.settings.setServerUrl(TemplateEditorTest.OFFLINE_URL)
        c.syncEngine.run()
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        c.exercises.replaceLibrary(listOf(ExerciseDto("Lat Pulldown", type = "strength", fields = listOf("weight", "reps"))))
    }

    @After fun restore() = runBlocking {
        c.sessions.discard()
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        c.settings.setServerUrl(TestServer.url)
        Unit
    }

    private fun session() = runBlocking { c.sessions.current()!! }
    private fun exists(tag: String) = rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    @Test fun aDoubleTapOnTheLastSetFinishesTheWorkout() = runBlocking {
        c.starter.empty("TEST Double tap")
        val ref = c.exercises.lookup().ref("Lat Pulldown")
        c.sessions.update { SessionOps.addExerciseBlock(it, ref, List(3) { SetValues(weight = 50.0, reps = 10) }) }
        val (first, middle, last) = session().blocks[0].exercises[0].sets.map { it.id }
        c.sessions.update { SessionOps.tick(it, first, 1_000) }
        rule.waitUntil(20_000) { exists("tick_$middle") }

        // Not the last set left: a double tap ticks and unticks it, and the workout stays.
        rule.onNodeWithTag("tick_$middle").performTouchInput { doubleClick() }
        rule.waitForIdle()
        Thread.sleep(500)
        assertEquals(2, SessionOps.pendingCount(session()))
        assertTrue(exists("workout_list"))

        // Ticked one by one, the middle set leaves the last one: a double tap there finishes.
        rule.onNodeWithTag("tick_$middle").performTouchInput { click() }
        rule.waitUntil(5_000) { SessionOps.pendingCount(session()) == 1 }
        rule.onNodeWithTag("tick_$last").performTouchInput { doubleClick() }
        rule.waitUntil(5_000) { exists("finish_name") }
        val s = session()
        assertEquals(0, SessionOps.pendingCount(s))
        assertNull("no rest timer after the last set", s.rest)
        Unit
    }

    @Test fun aSlowSecondTapUnticksTheLastSet() = runBlocking {
        c.starter.empty("TEST Slow taps")
        val ref = c.exercises.lookup().ref("Lat Pulldown")
        c.sessions.update { SessionOps.addExerciseBlock(it, ref, listOf(SetValues(weight = 50.0, reps = 10))) }
        val only = session().blocks[0].exercises[0].sets.single().id
        rule.waitUntil(20_000) { exists("tick_$only") }
        rule.onNodeWithTag("tick_$only").performTouchInput { click() }
        rule.waitUntil(5_000) { SessionOps.pendingCount(session()) == 0 }
        Thread.sleep(800)
        rule.onNodeWithTag("tick_$only").performTouchInput { click() }
        rule.waitUntil(5_000) { SessionOps.pendingCount(session()) == 1 }
        assertTrue(!exists("finish_name"))
        Unit
    }
}
