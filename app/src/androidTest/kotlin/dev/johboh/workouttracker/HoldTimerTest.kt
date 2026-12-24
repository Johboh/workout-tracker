package dev.johboh.workouttracker

import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The ▶ on a set logged by time: get ready, hold (a countdown logs itself at the end), the screen
 * kept on meanwhile; a per-side stopwatch switches sides on its first Stop; Cancel logs nothing.
 * Offline, with a library made here; real time (a few seconds per test).
 */
@RunWith(AndroidJUnit4::class)
class HoldTimerTest {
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
        c.exercises.replaceLibrary(
            listOf(
                ExerciseDto("Plank", type = "strength", fields = listOf("bodyweight", "time", "extraWeight")),
                ExerciseDto("Side Plank", type = "strength", fields = listOf("bodyweight", "time", "extraWeight"), perSide = true),
                ExerciseDto("Lat Pulldown", type = "strength", fields = listOf("weight", "reps")),
            ),
        )
    }

    @After fun restore() = runBlocking {
        c.sessions.discard()
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        c.settings.setServerUrl(TestServer.url)
        Unit
    }

    private fun session() = runBlocking { c.sessions.current()!! }
    private fun exists(tag: String) = rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun shows(tag: String, text: String) = runCatching { rule.onNodeWithTag(tag).assertTextContains(text) }.isSuccess
    private fun set(id: Long) = session().blocks.flatMap { it.exercises }.flatMap { it.sets }.first { it.id == id }

    private fun screenHeldOn(): Boolean {
        val pfd = i.uiAutomation.executeShellCommand("dumpsys window windows")
        val out = ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().readText()
        val pkg = i.targetContext.packageName
        return out.split(Regex("\\n\\s*Window #"))
            .filter { it.lineSequence().first().contains("$pkg/") }
            .any { it.contains("KEEP_SCREEN_ON") }
    }

    private fun start(vararg exercises: Pair<String, SetValues>): List<Long> = runBlocking {
        c.starter.empty("TEST Hold")
        val lookup = c.exercises.lookup()
        for ((name, v) in exercises) c.sessions.update { SessionOps.addExerciseBlock(it, lookup.ref(name), listOf(v)) }
        session().blocks.map { it.exercises[0].sets[0].id }
    }

    @Test fun aCountdownLogsItselfAndKeepsTheScreenOnMeanwhile() {
        val (plank, pulldown) = start("Plank" to SetValues(timeSec = 5), "Lat Pulldown" to SetValues(weight = 50.0, reps = 10))
        rule.waitUntil(20_000) { exists("hold_$plank") }
        assertFalse("no ▶ on a set logged by reps", exists("hold_$pulldown"))
        assertFalse(screenHeldOn())

        rule.onNodeWithTag("hold_$plank").performClick()
        rule.waitUntil(5_000) { exists("hold_bar") }
        rule.onNodeWithTag("hold_phase").assertTextContains("Get ready")
        rule.waitUntil(5_000) { screenHeldOn() }
        rule.waitUntil(5_000) { shows("hold_phase", "Hold") }

        // 2 s get-ready + 5 s: logged at the end, without a touch.
        rule.waitUntil(10_000) { set(plank).done }
        assertEquals(5, set(plank).values.timeSec)
        assertNull(session().hold)
        rule.waitUntil(5_000) { !exists("hold_bar") }
        rule.waitUntil(5_000) { !screenHeldOn() }
    }

    @Test fun aPerSideStopwatchSwitchesSidesThenLogs() {
        val (side) = start("Side Plank" to SetValues())
        rule.waitUntil(20_000) { exists("hold_$side") }
        rule.onNodeWithTag("hold_$side").performClick()
        rule.waitUntil(5_000) { shows("hold_phase", "Side 1") }
        assertTrue(shows("hold_stop", "Switch sides"))
        assertFalse("a stopwatch has no ±15", exists("hold_plus"))
        Thread.sleep(1_500)
        rule.onNodeWithTag("hold_stop").performClick()
        rule.waitUntil(5_000) { shows("hold_phase", "Switch sides") }
        assertFalse(set(side).done)
        rule.waitUntil(8_000) { shows("hold_phase", "Side 2") }
        Thread.sleep(1_500)
        rule.onNodeWithTag("hold_stop").performClick()
        rule.waitUntil(5_000) { set(side).done }
        assertTrue((set(side).values.timeSec ?: 0) in 1..3)
    }

    @Test fun cancelLogsNothing() {
        val (plank) = start("Plank" to SetValues(timeSec = 60))
        rule.waitUntil(20_000) { exists("hold_$plank") }
        rule.onNodeWithTag("hold_$plank").performClick()
        rule.waitUntil(5_000) { exists("hold_bar") }
        assertFalse("the held set has no ▶", exists("hold_$plank"))
        rule.waitUntil(5_000) { shows("hold_phase", "Hold") }
        rule.onNodeWithTag("hold_plus").performClick()
        rule.waitUntil(5_000) { session().hold?.targetMs == 75_000L }
        rule.onNodeWithTag("hold_cancel").performClick()
        rule.waitUntil(5_000) { session().hold == null }
        assertFalse(set(plank).done)
        assertEquals(60, set(plank).values.timeSec)
        rule.waitUntil(5_000) { exists("hold_$plank") }
    }
}
