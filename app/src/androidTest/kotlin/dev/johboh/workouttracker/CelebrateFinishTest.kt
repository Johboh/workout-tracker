package dev.johboh.workouttracker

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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The summary after finishing a workout done live opens with a burst (Settings → Celebrations →
 * Finishing a workout); saving an edit of a logged workout does not, nor does anything with the
 * setting off. Offline.
 */
@RunWith(AndroidJUnit4::class)
class CelebrateFinishTest {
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
        c.settings.setCelebrateFinish(true)
        Unit
    }

    @After fun restore() = runBlocking {
        c.sessions.discard()
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        c.settings.setServerUrl(TestServer.url)
        c.settings.setCelebrateFinish(true)
        Unit
    }

    private fun exists(tag: String) = rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    /** A workout with every set ticked, on the workout screen. */
    private fun doneWorkout(name: String) = runBlocking {
        c.starter.empty(name)
        val ref = c.exercises.lookup().ref("Lat Pulldown")
        c.sessions.update { s -> SessionOps.addExerciseBlock(s, ref, List(2) { SetValues(weight = 50.0, reps = 10) }) }
        c.sessions.update { s -> s.sets.fold(s) { acc, set -> SessionOps.tick(acc, set.id, System.currentTimeMillis() - 60_000) } }
        rule.waitUntil(20_000) { exists("finish_workout") }
    }

    /**
     * Finish, then Save, and whether a burst showed on the summary. The burst lasts under 2 s and
     * waiting for the screen to settle would run it to its end: the clock is held and stepped
     * frame by frame, until well after the summary is up.
     */
    private fun saveAndWatch(): Boolean {
        rule.onNodeWithTag("finish_workout").performClick()
        rule.waitUntil(10_000) { exists("save_workout") }
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("save_workout").performClick()
        val deadline = System.currentTimeMillis() + 20_000
        var seen = false
        var after = 0
        while (!seen && after < 150 && System.currentTimeMillis() < deadline) {
            rule.mainClock.advanceTimeByFrame()
            seen = exists("celebration")
            if (exists("summary_title")) after++
            if (!seen) Thread.sleep(20)
        }
        rule.mainClock.autoAdvance = true
        rule.waitUntil(10_000) { exists("summary_title") }
        return seen
    }

    @Test fun finishingCelebratesButEditsAndTheSettingOffDoNot() = runBlocking {
        doneWorkout("TEST Celebrate")
        assertTrue("a burst on the summary of a workout just finished", saveAndWatch())
        val key = c.history.observeWorkouts().first().single().key

        // Edit the logged workout and save the changes: no burst.
        c.starter.edit(key)
        rule.waitUntil(20_000) { exists("finish_workout") }
        assertFalse("no burst after saving an edit", saveAndWatch())

        // The setting off: no burst for a new workout either.
        rule.onNodeWithTag("summary_done").performClick()
        c.settings.setCelebrateFinish(false)
        doneWorkout("TEST Celebrate off")
        assertFalse("no burst with the setting off", saveAndWatch())
        Unit
    }
}
