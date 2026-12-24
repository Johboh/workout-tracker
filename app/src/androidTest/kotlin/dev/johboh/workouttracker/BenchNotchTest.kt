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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * An incline bench exercise has "Bench notch" in its menu, and shows a notch above 0 under its
 * name, where tapping it picks another. Offline throughout, with a library made here.
 */
@RunWith(AndroidJUnit4::class)
class BenchNotchTest {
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
        c.settings.setBar("Incline Bench Press", 20.0)
        c.exercises.replaceLibrary(
            listOf(
                ExerciseDto("Incline Dumbbell Press", "strength", fields = listOf("weight", "reps"), perHand = true, setup = listOf("incline")),
                ExerciseDto("Incline Bench Press", "strength", fields = listOf("weight", "reps"), equipment = "barbell", barKg = 20.0, setup = listOf("incline")),
                ExerciseDto("Lat Pulldown", "strength", fields = listOf("weight", "reps")),
            ),
        )
    }

    @After fun restore() = runBlocking {
        c.sessions.discard()
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        c.settings.setServerUrl(TestServer.url)
        Unit
    }

    @Test fun theBenchNotchIsSetFromTheMenuAndShownAboveZero() = runBlocking {
        c.starter.empty("TEST Bench notch")
        val lookup = c.exercises.lookup()
        for (name in listOf("Incline Dumbbell Press", "Incline Bench Press", "Lat Pulldown")) {
            c.sessions.update { SessionOps.addExerciseBlock(it, lookup.ref(name), listOf(SetValues(weight = 20.0, reps = 8))) }
        }
        val s0 = c.sessions.current()!!
        val dumbbell = s0.blocks[0].exercises[0]
        val barbell = s0.blocks[1].exercises[0]
        val pulldown = s0.blocks[2].exercises[0]
        // As if from a template that says notch 3.
        c.sessions.update { SessionOps.setSetup(it, dumbbell.id, Setup.INCLINE, 3) }
        fun setupOf(id: Long) = runBlocking { c.sessions.current()!! }.blocks.flatMap { it.exercises }.first { it.id == id }.setup

        rule.waitUntil(20_000) { rule.onAllNodes(hasTestTag("incline_${dumbbell.id}")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("incline_${dumbbell.id}").assertTextContains("Bench notch 3")
        // No notch: only the bar shows; the pulldown has neither.
        rule.onNodeWithTag("bar_${barbell.id}").assertTextContains("Bar 20 kg", substring = true)
        assertTrue(rule.onAllNodes(hasTestTag("incline_${barbell.id}")).fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodes(hasTestTag("incline_${pulldown.id}")).fetchSemanticsNodes().isEmpty())

        // The barbell press's menu sets one: notch 5. The picker has no Clear.
        rule.onNodeWithTag("exercise_menu_${barbell.id}").performClick()
        rule.waitUntil(5_000) { rule.onAllNodes(hasTestTag("bench_notch")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("bench_notch").performClick()
        rule.onNodeWithTag("incline_picker").assertExists()
        assertTrue(rule.onAllNodes(androidx.compose.ui.test.hasText("Clear")).fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("notch_5").performClick()
        rule.waitUntil(5_000) { Setup.incline(setupOf(barbell.id)) == 5 }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTestTag("incline_${barbell.id}")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("incline_${barbell.id}").assertTextContains("Bench notch 5")

        // Notch 0 from the chip: kept (the bench is flat), but no chip.
        rule.onNodeWithTag("incline_${dumbbell.id}").performClick()
        rule.onNodeWithTag("notch_0").performClick()
        rule.waitUntil(5_000) { Setup.incline(setupOf(dumbbell.id)) == 0 }
        rule.waitUntil(5_000) { rule.onAllNodes(hasTestTag("incline_${dumbbell.id}")).fetchSemanticsNodes().isEmpty() }
        assertEquals(5, Setup.incline(setupOf(barbell.id)))

        // The pulldown has no incline in the library: no notch in its menu.
        rule.onNodeWithTag("exercise_menu_${pulldown.id}").performClick()
        rule.waitUntil(5_000) { rule.onAllNodes(hasTestTag("change_exercise")).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(rule.onAllNodes(hasTestTag("bench_notch")).fetchSemanticsNodes().isEmpty())
        assertNull(setupOf(pulldown.id))
        Unit
    }
}
