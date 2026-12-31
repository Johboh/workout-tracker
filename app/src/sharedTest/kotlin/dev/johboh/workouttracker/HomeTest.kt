package dev.johboh.workouttracker

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.johboh.workouttracker.UiTestSetup.c
import dev.johboh.workouttracker.UiTestSetup.io
import dev.johboh.workouttracker.UiTestSetup.shot
import dev.johboh.workouttracker.UiTestSetup.waitFor
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.net.WorkoutSummaryDto
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Home: up next, the Start menu, muscle readiness, and the history's search and records. */
@RunWith(AndroidJUnit4::class)
class HomeTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val day = 86_400_000L
    private val now = System.currentTimeMillis()
    private val dayA = now - 9 * day
    private val dayB = now - 26 * 3_600_000L

    @Before fun isolate() {
        UiTestSetup.isolate(rule)
        rule.io {
            for ((n, exercise) in listOf("A" to "Squat", "B" to "Bench Press", "C" to "Squat")) {
                c.templates.save(null, Template("TEST Rotation: Day $n", blocks = listOf(TBlock(BlockType.Exercise, exercises = listOf(TExercise(exercise, sets = List(3) { TSet(weight = 60.0, reps = 5) }))))))
            }
            fun done(name: String, start: Long, exercise: String) =
                WorkoutSummaryDto(start = start, end = start + 65 * 60_000L, name = name, source = "other-app", sets = 2) to
                    List(2) { Entry(workout = name, start = start, end = start + 65 * 60_000L, exercise = exercise, weight = 100.0, reps = 5, checked = start + (it + 1) * 60_000L) }
            val all = listOf(
                done("TEST Rotation: Day A", dayA, "Squat"),
                done("TEST Rotation: Day B", dayB, "Bench Press"),
                // The same again: no record.
                done("TEST Repeat", dayA + day, "Squat"),
            )
            c.history.applyServerHistory(all.map { it.first }, all.flatMap { it.second }, complete = true)
            c.database.syncMeta().put(dev.johboh.workouttracker.data.db.SyncMetaEntity(dev.johboh.workouttracker.data.db.MetaKeys.LAST_HISTORY_SYNC, "$now"))
        }
    }

    @After fun restore() = UiTestSetup.restore(rule)

    @Test fun upNextStartsTheNextOfTheRotation() {
        // First without the history, which comes a moment later: Day A.
        rule.waitFor(hasTestTag("readiness"))
        rule.waitFor(hasTestTag("this_week"))
        shot(rule, rule.activity, "home")
        rule.onNodeWithTag("start_menu").performClick()
        rule.waitFor(hasTestTag("start_up_next") and hasText("TEST Rotation: Day C") and hasText("Squat"))
        rule.onNodeWithTag("start_up_next").performClick()
        rule.waitFor(hasTestTag("workout_title"))
        assertEquals("TEST Rotation: Day C", rule.io { c.sessions.current() }!!.name)
    }

    @Test fun theStartMenuHasTheRest() {
        rule.waitFor(hasTestTag("start_menu"))
        rule.onNodeWithTag("start_menu").performClick()
        rule.waitFor(hasTestTag("start_empty"))
        rule.onNodeWithTag("lucky_fab").assertExists()
        rule.onNodeWithTag("new_template").assertExists()
        rule.onNodeWithTag("start_empty").performClick()
        rule.waitFor(hasTestTag("workout_title"))
    }

    @Test fun readinessSaysWhatIsRecoveringAndOpens() {
        rule.waitFor(hasTestTag("readiness_toggle") and hasText("Recovering: Chest · Rested longest: Glutes, Quads", substring = true))
        rule.onNodeWithTag("readiness_toggle").performClick()
        rule.waitFor(hasText("Rested a week or more"))
        rule.onNode(hasText("Glutes 7 d, Quads 7 d")).assertExists()
        rule.onNode(hasText("Triceps")).assertExists()
        shot(rule, rule.activity, "readiness")
    }

    @Test fun theHistoryIsSearchedAndMarksRecords() {
        rule.waitFor(hasText("History"))
        rule.onNodeWithTag("tab_history").performClick()
        val a = WorkoutEntity.importedKey(dayA)
        val b = WorkoutEntity.importedKey(dayB)
        val repeat = WorkoutEntity.importedKey(dayA + day)
        rule.waitFor(hasTestTag("workout_$b"))
        rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("records_$a"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasTestTag("records_$b"), useUnmergedTree = true).assertCountEquals(1)
        rule.onAllNodes(hasTestTag("records_$repeat"), useUnmergedTree = true).assertCountEquals(0)
        rule.onNodeWithTag("workout_$b").assertTextContains("1 h 05 min", substring = true)
        shot(rule, rule.activity, "history")

        rule.onNodeWithTag("history_search").performTextInput("squat rot")
        rule.waitUntil(5_000) { rule.onAllNodes(hasTestTag("workout_$b")).fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithTag("workout_$a").assertExists()
        rule.onNodeWithTag("history_search").performTextInput("zzz")
        rule.waitFor(hasTestTag("history_no_match"))
        rule.onNodeWithTag("history_search_clear").performClick()
        rule.waitFor(hasTestTag("workout_$b"))
    }
}
