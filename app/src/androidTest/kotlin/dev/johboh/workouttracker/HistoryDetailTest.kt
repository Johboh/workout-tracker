package dev.johboh.workouttracker

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.data.net.WorkoutSummaryDto
import dev.johboh.workouttracker.domain.model.Entry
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

/** History detail → Train again starts a workout with the same values. Offline, like the editor test. */
@RunWith(AndroidJUnit4::class)
class HistoryDetailTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val c get() = InstrumentationRegistry.getInstrumentation().targetContext.container
    private val start = 1_790_000_000_000L
    private val entries = listOf(60.0, 65.0, 70.0).mapIndexed { i, kg ->
        Entry(workout = "TEST History", start = start, end = start + 3_600_000, exercise = "Bench Press", weight = kg, reps = 5 - i, checked = start + (i + 1) * 60_000L)
    }

    @Before fun isolate() = runBlocking {
        // The workout screen asks for notifications; answered here so no dialog covers the app.
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            val i = InstrumentationRegistry.getInstrumentation()
            i.uiAutomation.grantRuntimePermission(i.targetContext.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        }
        c.settings.setServerUrl(TemplateEditorTest.OFFLINE_URL)
        c.syncEngine.run()
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        c.exercises.replaceLibrary(listOf(ExerciseDto("Bench Press", type = "strength", fields = listOf("weight", "reps"))))
        c.history.applyServerHistory(
            listOf(WorkoutSummaryDto(start = start, end = start + 3_600_000, name = "TEST History", source = "other-app", sets = 3)),
            entries,
            complete = true,
        )
        Unit
    }

    @After fun restore() = runBlocking {
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        c.settings.setServerUrl(TestServer.url)
        Unit
    }

    private fun waitFor(matcher: SemanticsMatcher) =
        rule.waitUntil(10_000) { rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    @Test fun aWorkoutFromTheHistorySaysWhatIsPerHandOrSide() {
        runBlocking {
            c.exercises.replaceLibrary(listOf(ExerciseDto("Bench Press", type = "strength", fields = listOf("weight", "reps"), perHand = true, perSide = true)))
        }
        waitFor(hasText("History"))
        rule.onNodeWithText("History").performClick()
        val key = WorkoutEntity.importedKey(start)
        waitFor(hasTestTag("workout_$key"))
        rule.onNodeWithTag("workout_$key").performClick()
        waitFor(hasTestTag("history_totals"))
        // Under the name, inside its button: in the unmerged tree.
        rule.waitUntil(10_000) { rule.onAllNodes(hasText("Weight per hand · reps per side"), useUnmergedTree = true).fetchSemanticsNodes().size == 1 }
    }

    @Test fun aWorkoutFromTheHistorySaysItsBenchNotch() {
        runBlocking {
            val notch = kotlinx.serialization.json.JsonObject(mapOf("incline" to kotlinx.serialization.json.JsonPrimitive(3)))
            c.history.applyServerHistory(
                listOf(WorkoutSummaryDto(start = start, end = start + 3_600_000, name = "TEST History", source = "other-app", sets = 3)),
                entries.map { it.copy(setup = notch) },
                complete = true,
            )
        }
        waitFor(hasText("History"))
        rule.onNodeWithText("History").performClick()
        val key = WorkoutEntity.importedKey(start)
        waitFor(hasTestTag("workout_$key"))
        rule.onNodeWithTag("workout_$key").performClick()
        waitFor(hasTestTag("history_totals"))
        rule.waitUntil(10_000) { rule.onAllNodes(hasText("Bench notch 3"), useUnmergedTree = true).fetchSemanticsNodes().size == 1 }
    }

    @Test fun aRecordIsMarkedInTheHistory() {
        val earlier = start - 7 * 86_400_000L
        runBlocking {
            // A week before: 60 x 6, 65 x 5, 70 x 2. Then 60 x 5 and 65 x 4 are no records, 70 x 3 is.
            c.history.applyServerHistory(
                listOf(
                    WorkoutSummaryDto(start = earlier, end = earlier + 3_600_000, name = "TEST Before", source = "other-app", sets = 3),
                    WorkoutSummaryDto(start = start, end = start + 3_600_000, name = "TEST History", source = "other-app", sets = 3),
                ),
                listOf(60.0 to 6, 65.0 to 5, 70.0 to 2).map { (kg, reps) ->
                    Entry(workout = "TEST Before", start = earlier, end = earlier + 3_600_000, exercise = "Bench Press", weight = kg, reps = reps)
                } + entries,
                complete = true,
            )
        }
        waitFor(hasText("History"))
        rule.onNodeWithText("History").performClick()
        val key = WorkoutEntity.importedKey(start)
        waitFor(hasTestTag("workout_$key"))
        rule.onNodeWithTag("workout_$key").performClick()
        waitFor(hasTestTag("history_records"))
        rule.onNodeWithText("Personal record: Bench Press").assertExists()
        assertEquals(1, rule.onAllNodes(SemanticsMatcher("PR mark") { n -> n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.TestTag) { null }?.startsWith("pr_") == true }, useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun trainAgainStartsTheSameWorkout() {
        waitFor(hasText("History"))
        rule.onNodeWithText("History").performClick()
        val key = WorkoutEntity.importedKey(start)
        waitFor(hasTestTag("workout_$key"))
        rule.onNodeWithTag("workout_$key").performClick()
        waitFor(hasTestTag("history_totals"))
        rule.onNodeWithTag("train_again").performClick()
        waitFor(hasTestTag("workout_title"))

        val s = runBlocking { c.sessions.current() }!!
        val sets = s.blocks.single().exercises.single().sets
        assertEquals(listOf(60.0, 65.0, 70.0), sets.map { it.values.weight })
        assertEquals(listOf(5, 4, 3), sets.map { it.values.reps })
        assertTrue(sets.none { it.done })
        assertEquals("TEST History", s.name)
    }
}
