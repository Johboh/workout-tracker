package dev.johboh.workouttracker

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.johboh.workouttracker.data.db.OutboxKind
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Create, edit and discard in the template editor. The server address is pointed at an
 * unreachable host first, so nothing made here can reach the real server.
 */
@RunWith(AndroidJUnit4::class)
class TemplateEditorTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val c get() = InstrumentationRegistry.getInstrumentation().targetContext.container

    @Before fun isolate() = runBlocking {
        c.settings.setServerUrl(OFFLINE_URL)
        c.syncEngine.run() // waits for a sync already running; this one is offline
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        c.exercises.replaceLibrary(
            listOf(
                ExerciseDto("Bench Press", type = "strength", fields = listOf("weight", "reps"), equipment = "barbell", primaryMuscles = listOf("Chest", "Triceps")),
                ExerciseDto("Plank", type = "strength", fields = listOf("bodyweight", "extraWeight", "time"), primaryMuscles = listOf("Abs")),
                ExerciseDto("Dumbbell Press", type = "strength", fields = listOf("weight", "reps"), equipment = "dumbbell", primaryMuscles = listOf("Chest", "Triceps")),
            ),
        )
    }

    @After fun restore() = runBlocking {
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        c.settings.setServerUrl(TestServer.url)
        Unit
    }

    private fun tag(prefix: String, suffix: String = "") = SemanticsMatcher("tag $prefix*$suffix") {
        val t = it.config.getOrNull(SemanticsProperties.TestTag) ?: return@SemanticsMatcher false
        t.startsWith(prefix) && t.endsWith(suffix)
    }

    private fun waitFor(matcher: SemanticsMatcher) =
        rule.waitUntil(10_000) { rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    @Test fun createAWorkout() {
        waitFor(hasTestTag("create_template"))
        rule.onNodeWithTag("create_template").performClick()
        rule.onNodeWithTag("template_name").performTextInput("TEST Editor")
        rule.onNodeWithTag("add_exercise").performClick()

        waitFor(hasTestTag("pick_Bench Press"))
        rule.onNodeWithTag("pick_Bench Press").performClick()
        rule.onNodeWithTag("picker_confirm").performClick()

        waitFor(tag("cell_", "_weight"))
        rule.onAllNodes(tag("cell_", "_weight"))[0].performClick()
        rule.onNodeWithTag("pad_8").performClick()
        rule.onNodeWithTag("pad_0").performClick()
        rule.onNodeWithTag("pad_next").performClick() // → reps
        rule.onNodeWithTag("pad_5").performClick()
        rule.onNodeWithTag("pad_done").performClick()
        rule.onNodeWithTag("save_template").performClick()

        waitFor(hasTestTag("edit_template"))
        rule.onNode(hasText("80 kg × 5")).assertIsDisplayed()
        runBlocking {
            val saved = c.templates.observeAll().first().single()
            assertEquals("TEST Editor", saved.template.name)
            assertEquals(3, saved.template.blocks.single().exercises.single().sets.size)
            assertEquals(listOf(OutboxKind.PutTemplate), c.database.outbox().all().map { it.kind })
        }
    }

    @Test fun discardAsksFirstAndKeepsTheSavedVersion() {
        runBlocking {
            c.templates.save(
                null,
                Template(
                    name = "TEST Discard",
                    blocks = listOf(TBlock(BlockType.Exercise, exercises = listOf(TExercise("Bench Press", sets = listOf(TSet(weight = 60.0, reps = 5)))))),
                ),
            )
        }
        waitFor(hasTestTag("template_TEST Discard"))
        rule.onNodeWithTag("template_TEST Discard").performClick()
        waitFor(hasTestTag("edit_template"))
        rule.onNodeWithTag("edit_template").performClick()

        waitFor(hasTestTag("template_name"))
        rule.onNodeWithTag("template_name").performTextReplacement("TEST Changed")
        rule.onNodeWithTag("editor_close").performClick()
        rule.onNodeWithTag("keep_editing").performClick()
        rule.onNodeWithTag("template_name").assertIsDisplayed()

        rule.onNodeWithTag("editor_close").performClick()
        rule.onNodeWithTag("discard_changes").performClick()
        waitFor(hasTestTag("edit_template"))
        runBlocking { assertEquals("TEST Discard", c.templates.observeAll().first().single().template.name) }
    }

    /** Opens the editor of a saved workout with one exercise, Bench Press. */
    private fun editSaved(name: String) {
        runBlocking {
            c.templates.save(
                null,
                Template(
                    name = name,
                    blocks = listOf(TBlock(BlockType.Exercise, exercises = listOf(TExercise("Bench Press", sets = listOf(TSet(weight = 60.0, reps = 5)))))),
                ),
            )
        }
        waitFor(hasTestTag("template_$name"))
        rule.onNodeWithTag("template_$name").performClick()
        waitFor(hasTestTag("edit_template"))
        rule.onNodeWithTag("edit_template").performClick()
        waitFor(hasTestTag("template_name"))
    }

    @Test fun smartShuffleIsOfferedInTheEditor() {
        editSaved("TEST Shuffle")
        rule.onAllNodes(tag("exercise_menu_"))[0].performClick()
        rule.onNodeWithTag("swap_exercise").performClick()
        // The server is out of reach here: the sheet opens and says so.
        waitFor(hasTestTag("swap_sheet"))
        rule.onNode(hasText("Instead of Bench Press")).assertIsDisplayed()
        waitFor(hasTestTag("swap_error"))
    }

    @Test fun saveAsCopyLeavesTheOriginalAsItWas() {
        editSaved("TEST Copy")
        // A change, then Save as copy under a name of its own.
        rule.onAllNodes(tag("cell_", "_weight"))[0].performClick()
        rule.onNodeWithTag("pad_7").performClick()
        rule.onNodeWithTag("pad_0").performClick()
        rule.onNodeWithTag("pad_done").performClick()
        rule.onNodeWithTag("editor_menu").performClick()
        rule.onNodeWithTag("save_copy").performClick()
        rule.onNode(hasText("TEST Copy (copy)")).assertIsDisplayed()
        rule.onNodeWithTag("dialog_text").performTextReplacement("TEST Copy B")
        rule.onNodeWithTag("dialog_save").performClick()

        // The copy opens, with the change; the original is as it was saved.
        waitFor(hasText("TEST Copy B"))
        waitFor(hasTestTag("edit_template"))
        runBlocking {
            val all = c.templates.observeAll().first().associate { it.template.name to it.template }
            assertEquals(setOf("TEST Copy", "TEST Copy B"), all.keys)
            fun weight(name: String) = all.getValue(name).blocks.single().exercises.single().sets.first().weight
            assertEquals(60.0, weight("TEST Copy"))
            assertEquals(70.0, weight("TEST Copy B"))
        }
        // Back goes to the list, not to the editor.
        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor(hasTestTag("template_TEST Copy"))
    }

    @Test fun changeExerciseCanListSimilarOnes() {
        editSaved("TEST Similar")
        rule.onAllNodes(tag("exercise_menu_"))[0].performClick()
        rule.onNodeWithTag("change_exercise").performClick()
        waitFor(hasTestTag("picker_similar"))
        rule.onNode(hasText("Similar to Bench Press")).assertIsDisplayed()
        rule.onNodeWithTag("pick_Plank").assertExists()
        // Changing one exercise: no Smart shuffle section (that is for adding).
        rule.onNodeWithTag("suggest_section").assertDoesNotExist()
        rule.onNodeWithTag("picker_similar").performClick()
        // Only what works the same main muscles, with the muscles shown.
        rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("pick_Plank")).fetchSemanticsNodes().isEmpty() }
        rule.onNode(hasText("Chest, Triceps", substring = true)).assertIsDisplayed()
        rule.onNodeWithTag("pick_Dumbbell Press").performClick()
        waitFor(hasText("Dumbbell Press"))
        rule.onNodeWithTag("template_name").assertIsDisplayed()
    }

    @Test fun addingShowsSmartShuffleFirst() {
        editSaved("TEST Suggest")
        rule.onNodeWithTag("add_exercise").performClick()
        // Above the library: the section, here saying the server is out of reach.
        waitFor(hasTestTag("suggest_section"))
        rule.onNode(hasText("Fits with the exercises already in the workout")).assertIsDisplayed()
        waitFor(hasTestTag("suggest_error"))
        rule.onNodeWithTag("suggest_retry").assertIsDisplayed()
        // Searching hides it; picking from the list works as before.
        rule.onNodeWithTag("picker_search").performTextInput("plank")
        rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("suggest_section")).fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithTag("pick_Plank").performClick()
        rule.onNodeWithTag("picker_confirm").performClick()
        waitFor(hasText("Plank"))
    }

    companion object {
        const val OFFLINE_URL = "https://test.invalid"
    }
}
