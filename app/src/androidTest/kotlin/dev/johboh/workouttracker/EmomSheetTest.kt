package dev.johboh.workouttracker

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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
 * The EMOM sheet, copying values to the other minutes, the ⋮ on an EMOM's exercise, no rest timer
 * while an EMOM goes, the get-ready, a first-time record's 🎉, and the picker's search field.
 * Offline throughout, with an empty history.
 */
@RunWith(AndroidJUnit4::class)
class EmomSheetTest {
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
                ExerciseDto("Bench Press", type = "strength", fields = listOf("weight", "reps"), equipment = "barbell", primaryMuscles = listOf("Chest")),
                ExerciseDto("Plank", type = "strength", fields = listOf("bodyweight", "extraWeight", "time"), primaryMuscles = listOf("Abs")),
                ExerciseDto("Farmers Walk", type = "strength", fields = listOf("weight", "distanceM"), primaryMuscles = listOf("Forearms")),
            ),
        )
        c.settings.setEmomGetReadySeconds(10)
        // The history counts as pulled (empty): a first time is then a record.
        c.database.syncMeta().put(dev.johboh.workouttracker.data.db.SyncMetaEntity(dev.johboh.workouttracker.data.db.MetaKeys.LAST_HISTORY_SYNC, "1"))
        c.settings.setCelebrateRecords(true)
        Unit
    }

    @After fun restore() = runBlocking {
        c.sessions.discard()
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        c.settings.setServerUrl(TestServer.url)
        Unit
    }

    private fun tag(prefix: String, suffix: String = "") = SemanticsMatcher("tag $prefix*$suffix") {
        val t = it.config.getOrNull(SemanticsProperties.TestTag) ?: return@SemanticsMatcher false
        t.startsWith(prefix) && t.endsWith(suffix)
    }

    private fun exists(m: SemanticsMatcher) = rule.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(m: SemanticsMatcher, ms: Long = 10_000) = rule.waitUntil(ms) { exists(m) }

    @Test fun theSheetPutsTheSameValuesInEveryMinuteAndEditsThemLater() {
        waitFor(hasTestTag("create_template"))
        rule.onNodeWithTag("create_template").performClick()
        rule.onNodeWithTag("template_name").performTextInput("TEST EMOM sheet")
        rule.onNodeWithTag("add_emom").performClick()
        waitFor(hasTestTag("pick_Bench Press"))
        rule.onNodeWithTag("pick_Bench Press").performClick()
        rule.onNodeWithTag("pick_Plank").performClick()
        rule.onNodeWithTag("picker_confirm").performClick()

        // The sheet, before anything is added: two exercises, 10 min = 5 rounds.
        waitFor(hasTestTag("emom_setup"))
        rule.onNodeWithTag("emom_setup_length").assertTextContains("10 min · 5 rounds")
        val bench = if (exists(hasTestTag("emom_line_0_reps"))) 0 else 1
        val plank = 1 - bench
        rule.onNodeWithTag("emom_line_${bench}_weight").performTextInput("60")
        rule.onNodeWithTag("emom_line_${bench}_reps").performTextInput("5")
        rule.onNodeWithTag("emom_line_${plank}_time").performTextInput("1:30")
        assertTrue("a time longer than the interval is flagged", exists(SemanticsMatcher("error") { n ->
            n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Longer than the interval" } == true
        }))
        rule.onNodeWithTag("emom_line_${plank}_time").performTextReplacement("45")
        rule.onNodeWithTag("emom_setup_more").performClick()
        rule.onNodeWithTag("emom_setup_length").assertTextContains("12 min · 6 rounds")
        rule.onNodeWithTag("emom_setup_save").performClick()

        // Edit EMOM later: 70 kg into every minute.
        waitFor(tag("block_menu_"))
        rule.onAllNodes(tag("block_menu_"))[0].performClick()
        rule.onNodeWithTag("emom_edit").performClick()
        waitFor(hasTestTag("emom_setup"))
        rule.onNodeWithTag("emom_line_${bench}_weight").performTextReplacement("70")
        rule.onNodeWithTag("emom_setup_save").performClick()

        // The ⋮ on an EMOM's exercise opens its menu, with Change exercise.
        waitFor(tag("exercise_menu_"))
        rule.onAllNodes(tag("exercise_menu_"))[0].performClick()
        rule.onNodeWithTag("change_exercise").assertIsDisplayed()
        i.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        rule.waitForIdle()

        rule.onNodeWithTag("save_template").performClick()
        waitFor(hasTestTag("edit_template"))
        runBlocking {
            val block = c.templates.observeAll().first().single().template.blocks.single()
            assertEquals(BlockType.Emom, block.type)
            assertEquals(6, block.rounds)
            val b = block.exercises.single { it.exercise == "Bench Press" }
            assertEquals(List(6) { 70.0 }, b.sets.map { it.weight })
            assertEquals(List(6) { 5 }, b.sets.map { it.reps })
            val p = block.exercises.single { it.exercise == "Plank" }
            assertEquals(6, p.sets.size)
            assertTrue(p.sets.joinToString { it.time.orEmpty() }, p.sets.all { it.time?.endsWith("0:45") == true })
        }
    }

    @Test fun inAWorkoutTheChipCopiesToLaterMinutesTheRestTimerGoesAndAFirstTimeIsCelebrated() = runBlocking {
        c.starter.empty("TEST EMOM workout")
        c.sessions.update {
            val bench = ExerciseRef("Bench Press", ExerciseKind.WeightReps.fields)
            val farmers = ExerciseRef("Farmers Walk", listOf(Field.Weight, Field.DistanceM))
            val s = SessionOps.addExerciseBlock(it, bench, listOf(SetValues(weight = 60.0, reps = 5), SetValues(weight = 60.0, reps = 5)))
            SessionOps.addRoundBlock(s, BlockType.Emom, listOf(farmers), rounds = 5, prefill = { SetValues(weight = 24.0, distanceM = 30.0) })
        }
        val s0 = c.sessions.current()!!
        val benchSet = s0.blocks[0].exercises[0].sets[0].id
        val emom = s0.blocks[1]
        val farmers = emom.exercises[0]
        waitFor(hasTestTag("tick_$benchSet"), 20_000)

        // Bench Press never done: ticking its first set is a record, with 🎉; the rest timer starts.
        // The burst lasts under 2 s, and waiting for the screen to settle would run it to its end:
        // the test's clock is held and stepped frame by frame while looking for it.
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("tick_$benchSet").performClick()
        val deadline = System.currentTimeMillis() + 10_000
        var seen = false
        while (!seen && System.currentTimeMillis() < deadline) {
            rule.mainClock.advanceTimeByFrame()
            seen = exists(hasTestTag("celebration"))
            if (!seen) Thread.sleep(50)
        }
        rule.mainClock.autoAdvance = true
        assertTrue("🎉 when the first set of a new exercise is ticked", seen)
        waitFor(hasTestTag("pr_$benchSet"))
        waitFor(hasTestTag("rest_bar"))

        // Minute 1 of the EMOM changed: the chip copies it to the 4 later minutes.
        c.sessions.update { SessionOps.setValue(it, farmers.sets[0].id, Field.Weight, 32.0) }
        waitFor(hasTestTag("copy_rounds_${farmers.id}"))
        rule.onNodeWithTag("copy_rounds_${farmers.id}").assertTextContains("Copy to 4 later minutes")
        rule.onNodeWithTag("copy_rounds_${farmers.id}").performScrollTo().performClick()
        rule.waitUntil(5_000) { runBlocking { c.sessions.current()!! }.blocks[1].exercises[0].sets.all { it.values.weight == 32.0 } }
        rule.waitUntil(5_000) { !exists(hasTestTag("copy_rounds_${farmers.id}")) }

        // Start: the rest timer goes, and the get-ready counts down first.
        rule.onNodeWithTag("emom_start_${emom.id}").performClick()
        rule.waitUntil(5_000) { !exists(hasTestTag("rest_bar")) }
        assertNull(c.sessions.current()!!.rest)
        rule.onNodeWithTag("emom_now_${emom.id}").assertTextContains("Get ready", substring = true)
        rule.onNodeWithTag("emom_stop_${emom.id}").performClick()
        rule.waitUntil(5_000) { runBlocking { c.sessions.current()!! }.blocks[1].emom == null }
        Unit
    }

    @Test fun thePickerSearchShowsEveryLetterTyped() {
        waitFor(hasTestTag("create_template"))
        rule.onNodeWithTag("create_template").performClick()
        rule.onNodeWithTag("add_exercise").performClick()
        waitFor(hasTestTag("picker_search"))
        // One letter at a time, as typed, without waiting between them.
        for (ch in "plank") rule.onNodeWithTag("picker_search").performTextInput(ch.toString())
        rule.onNodeWithTag("picker_search").assertTextContains("plank")
        waitFor(hasTestTag("pick_Plank"))
        rule.waitUntil(5_000) { !exists(hasTestTag("pick_Bench Press")) }
    }
}
