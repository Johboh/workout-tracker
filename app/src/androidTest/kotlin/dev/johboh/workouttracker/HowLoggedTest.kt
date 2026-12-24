package dev.johboh.workouttracker

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.SetValues
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * An exercise logged per hand and per side says so under its name and on the number pad; a plain
 * one says nothing. Offline throughout, with a library made here.
 */
@RunWith(AndroidJUnit4::class)
class HowLoggedTest {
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
        // A bar chosen in an earlier run would change what the sets say.
        c.settings.setBar("Bench Press", 20.0)
        c.exercises.replaceLibrary(
            listOf(
                ExerciseDto("Dumbbell Bulgarian Split Squat", "strength", fields = listOf("weight", "reps"), volumeFactor = 4, perSide = true, perHand = true),
                ExerciseDto("Bench Press", "strength", fields = listOf("weight", "reps"), equipment = "barbell", barKg = 20.0),
            ),
        )
    }

    @After fun restore() = runBlocking {
        c.sessions.discard()
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        c.settings.setServerUrl(TestServer.url)
        Unit
    }

    @Test fun perHandAndPerSideShowUnderTheNameAndOnThePad() = runBlocking {
        c.starter.empty("TEST How logged")
        val lookup = c.exercises.lookup()
        c.sessions.update { dev.johboh.workouttracker.domain.session.SessionOps.addExerciseBlock(it, lookup.ref("Dumbbell Bulgarian Split Squat"), listOf(SetValues(weight = 22.5, reps = 10))) }
        c.sessions.update { dev.johboh.workouttracker.domain.session.SessionOps.addExerciseBlock(it, lookup.ref("Bench Press"), listOf(SetValues(weight = 60.0, reps = 5))) }
        val s = c.sessions.current()!!
        val split = s.blocks[0].exercises[0]
        val bench = s.blocks[1].exercises[0]

        // The name and this line are one tappable node; the line's own tag is in the unmerged tree.
        rule.waitUntil(20_000) { rule.onAllNodes(hasTestTag("how_logged_${split.id}"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("how_logged_${split.id}", useUnmergedTree = true).assertTextEquals("Weight per hand · reps per side")
        // Bench press is a plain total; its bar only shows on the pad.
        assertTrue(rule.onAllNodes(hasTestTag("how_logged_${bench.id}"), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())

        rule.onNodeWithTag("cell_${split.sets[0].id}_${Field.Weight.column}").performClick()
        rule.onNodeWithTag("pad_value").assertTextContains("kg per hand", substring = true)
        rule.onNodeWithTag("pad_next").performClick()
        rule.onNodeWithTag("pad_value").assertTextContains("reps per side", substring = true)
        rule.onNodeWithTag("pad_done").performClick()

        // The bench press is loaded on a bar: the plate helper is there, starting from its usual bar.
        rule.onNodeWithTag("cell_${bench.sets[0].id}_${Field.Weight.column}").performClick()
        rule.onNodeWithTag("pad_bar").assertTextContains("Bar 20 kg", substring = true)
        rule.onNodeWithTag("pad_hint").assertTextContains("Each side: 20", substring = true)
        rule.onNodeWithTag("pad_done").performClick()
        Unit
    }

    @Test fun eachSetSaysWhatToDoToTheBarAndFollowsTheBarChosen() = runBlocking {
        c.starter.empty("TEST Plates per set")
        val lookup = c.exercises.lookup()
        val weights = listOf(40.0, 60.0, 62.5, 62.5)
        c.sessions.update {
            dev.johboh.workouttracker.domain.session.SessionOps.addExerciseBlock(it, lookup.ref("Bench Press"), weights.map { w -> SetValues(weight = w, reps = 5) })
        }
        c.sessions.update { dev.johboh.workouttracker.domain.session.SessionOps.addExerciseBlock(it, lookup.ref("Dumbbell Bulgarian Split Squat"), listOf(SetValues(weight = 22.5, reps = 10))) }
        val s = c.sessions.current()!!
        val bench = s.blocks[0].exercises[0]
        val split = s.blocks[1].exercises[0]
        c.sessions.update { dev.johboh.workouttracker.domain.session.SessionOps.tick(it, bench.sets[0].id, c.clock.now()) }
        fun plates(i: Int) = rule.onNodeWithTag("plates_${bench.sets[i].id}")

        rule.waitUntil(20_000) { rule.onAllNodes(hasTestTag("plates_${bench.sets[0].id}")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("bar_${bench.id}").assertTextContains("Bar 20 kg", substring = true)
        plates(0).assertTextEquals("Each side: 10")
        plates(1).assertTextEquals("Put on 10")
        plates(2).assertTextEquals("Put on 1.25")
        plates(3).assertTextEquals("Same")
        // Not loaded on a bar: no bar and no plates.
        assertTrue(rule.onAllNodes(hasTestTag("bar_${split.id}")).fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodes(hasTestTag("plates_${split.sets[0].id}")).fetchSemanticsNodes().isEmpty())

        // Another bar: every set follows, and the pad shows the same bar.
        rule.onNodeWithTag("bar_${bench.id}").performClick()
        rule.onNode(androidx.compose.ui.test.hasText("15 kg")).performClick()
        rule.waitUntil(5_000) { runCatching { plates(0).assertTextEquals("Each side: 10 + 2.5"); true }.getOrDefault(false) }
        rule.onNodeWithTag("bar_${bench.id}").assertTextContains("Bar 15 kg", substring = true)
        plates(1).assertTextEquals("Put on 10")
        rule.onNodeWithTag("cell_${bench.sets[1].id}_${Field.Weight.column}").performClick()
        rule.onNodeWithTag("pad_bar").assertTextContains("Bar 15 kg", substring = true)
        rule.onNodeWithTag("pad_done").performClick()
        c.settings.setBar("Bench Press", 20.0)
        Unit
    }
}
