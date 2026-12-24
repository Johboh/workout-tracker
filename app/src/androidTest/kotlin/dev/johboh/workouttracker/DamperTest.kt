package dev.johboh.workouttracker

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.domain.model.Setup
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A rowing machine has "Damper" in its menu, a 1-10 picker, and a "Damper 7" chip under its name
 * that opens the same picker. Offline, with a library made here.
 */
@RunWith(AndroidJUnit4::class)
class DamperTest {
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
                ExerciseDto("Rowing (Machine)", type = "cardio", fields = listOf("distanceKM", "time"), setup = listOf("damper")),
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

    private fun exists(tag: String) = rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    @Test fun theDamperIsSetFromTheMenuAndTheChip() = runBlocking {
        c.starter.empty("TEST Damper")
        val lookup = c.exercises.lookup()
        c.sessions.update { SessionOps.addExerciseBlock(it, lookup.ref("Rowing (Machine)"), listOf(SetValues(distanceKM = 5.0))) }
        c.sessions.update { SessionOps.addExerciseBlock(it, lookup.ref("Lat Pulldown"), listOf(SetValues(weight = 50.0, reps = 10))) }
        val s0 = c.sessions.current()!!
        val rower = s0.blocks[0].exercises[0]
        val pulldown = s0.blocks[1].exercises[0]
        fun damper() = Setup.value(runBlocking { c.sessions.current()!! }.blocks[0].exercises[0].setup, Setup.DAMPER)

        rule.waitUntil(20_000) { exists("exercise_menu_${rower.id}") }
        assertTrue("no chip before a damper is set", !exists("damper_${rower.id}"))

        // The menu: "Damper", a picker of 1-10 (no 0, no notch).
        rule.onNodeWithTag("exercise_menu_${rower.id}").performClick()
        rule.waitUntil(5_000) { exists("setup_damper") }
        assertTrue(!exists("bench_notch"))
        rule.onNodeWithTag("setup_damper").performClick()
        rule.onNodeWithTag("damper_picker").assertExists()
        assertTrue(exists("damper_1") && exists("damper_10") && !exists("damper_0") && !exists("damper_11"))
        rule.onNodeWithTag("damper_7").performClick()
        rule.waitUntil(5_000) { damper() == 7 }
        rule.waitUntil(5_000) { exists("damper_${rower.id}") }
        rule.onNodeWithTag("damper_${rower.id}").assertTextContains("Damper 7")

        // The chip opens the same picker.
        rule.onNodeWithTag("damper_${rower.id}").performClick()
        rule.onNodeWithTag("damper_8").performClick()
        rule.waitUntil(5_000) { damper() == 8 }
        rule.waitUntil(5_000) { runCatching { rule.onNodeWithTag("damper_${rower.id}").assertTextContains("Damper 8") }.isSuccess }

        // The menu now says the value; the pulldown has no damper.
        rule.onNodeWithTag("exercise_menu_${rower.id}").performClick()
        rule.waitUntil(5_000) { exists("setup_damper") }
        rule.onNodeWithTag("setup_damper").assertTextContains("Damper: 8")
        i.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        rule.waitUntil(5_000) { !exists("setup_damper") }
        rule.onNodeWithTag("exercise_menu_${pulldown.id}").performClick()
        rule.waitUntil(5_000) { exists("change_exercise") }
        assertTrue(!exists("setup_damper"))
        assertEquals(null, c.sessions.current()!!.blocks[1].exercises[0].setup)
        Unit
    }
}
