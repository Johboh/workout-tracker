package dev.johboh.workouttracker

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.johboh.workouttracker.UiTestSetup.c
import dev.johboh.workouttracker.UiTestSetup.io
import dev.johboh.workouttracker.UiTestSetup.shot
import dev.johboh.workouttracker.UiTestSetup.waitFor
import dev.johboh.workouttracker.data.net.WorkoutSummaryDto
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.RestTimer
import dev.johboh.workouttracker.domain.model.SBlock
import dev.johboh.workouttracker.domain.model.SExercise
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.rower.Pm5
import dev.johboh.workouttracker.domain.rower.RowerPiece
import dev.johboh.workouttracker.domain.session.SessionOps
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** In a workout: warm-up sets, rest per exercise, the large rest timer, the rower, and the records. */
@RunWith(AndroidJUnit4::class)
class WorkoutExtrasTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Before fun isolate() = UiTestSetup.isolate(rule)

    @After fun restore() {
        rule.io {
            c.settings.setLargeRestTimer(false)
            c.settings.setRestFor("Squat", null)
            c.settings.setWeightReminder(4)
            c.settings.setShowRecovering(true)
        }
        UiTestSetup.restore(rule)
    }

    @Test fun aLongNameKeepsItsEnd() {
        rule.io { c.starter.empty("Four day split: Day A") }
        rule.waitFor(hasTestTag("workout_title"))
        shot(rule, rule.activity, "title")
    }

    private fun start(exercise: String, vararg sets: SetValues): SExercise = rule.io {
        c.starter.empty("TEST Four day split and more: Day A")
        val ref = c.exercises.lookup().ref(exercise)
        c.sessions.update { SessionOps.addExerciseBlock(it, ref, sets.toList()) }!!.blocks[0].exercises[0]
    }.also { rule.waitFor(hasTestTag("set_${it.sets[0].id}")) }

    private fun block(i: Int): SBlock = rule.io { c.sessions.current() }!!.blocks[i]
    private fun exercise(i: Int): SExercise = block(i).exercises[0]

    private fun menuItem(tag: String) {
        rule.onNodeWithTag("exercise_menu_${exercise(0).id}").performClick()
        rule.waitFor(hasTestTag(tag))
        rule.onNodeWithTag(tag).performScrollTo()
    }

    @Test fun warmUpSetsFromTheFirstSet() {
        start("Squat", SetValues(weight = 100.0, reps = 5), SetValues(weight = 100.0, reps = 5))
        rule.onNodeWithTag("workout_elapsed", useUnmergedTree = true).assertTextContains("0 / 2 sets", substring = true)
        menuItem("add_warmups")
        rule.onNodeWithTag("add_warmups").assertTextContains("Add warm-up sets: 20 · 40 · 60 · 80 kg")
        rule.onNodeWithTag("add_warmups").performClick()
        rule.io { c.sessions.session.first { it?.blocks?.first()?.exercises?.first()?.sets?.size == 6 } }
        assertEquals(listOf(20.0, 40.0, 60.0, 80.0, 100.0, 100.0), exercise(0).sets.map { it.values.weight })
        rule.waitFor(hasTestTag("set_${exercise(0).sets[1].id}"))
        shot(rule, rule.activity, "warmups")
    }

    /** Bench Press yesterday: in a workout it says so until its first set, and so does the list to add from. */
    @Test fun exercisesOfRecoveringMusclesAreMarked() {
        rule.io {
            val at = System.currentTimeMillis() - 26 * 3_600_000L
            c.history.applyServerHistory(
                listOf(WorkoutSummaryDto(start = at, end = at + 3_600_000L, name = "TEST Push", source = "other-app", sets = 1)),
                listOf(Entry(workout = "TEST Push", start = at, end = at + 3_600_000L, exercise = "Bench Press", weight = 100.0, reps = 5, checked = at + 60_000L)),
                complete = true,
            )
        }
        val ex = start("Bench Press", SetValues(weight = 100.0, reps = 5), SetValues(weight = 100.0, reps = 5))
        rule.io { c.exercises.lookup().ref("Squat").let { ref -> c.sessions.update { SessionOps.addExerciseBlock(it, ref, listOf(SetValues(weight = 100.0, reps = 5))) } } }
        val line = "recovering_${ex.id}"
        rule.waitFor(hasTestTag(line))
        rule.onNode(hasText("Chest trained", substring = true)).assertExists()
        rule.onNodeWithTag("recovering_${exercise(1).id}").assertDoesNotExist()
        shot(rule, rule.activity, "recovering")

        rule.onNodeWithTag("workout_list").performScrollToNode(hasTestTag("add_exercise"))
        rule.onNodeWithTag("add_exercise").performClick()
        rule.waitFor(hasTestTag("picker_search"))
        rule.onNodeWithTag("picker_search").performTextInput("bench press")
        rule.waitUntil(20_000) { rule.onAllNodes(hasTestTag("recovering_Bench Press"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        shot(rule, rule.activity, "recovering_picker")
        rule.onNodeWithContentDescription("Back").performClick()

        rule.waitFor(hasTestTag("workout_list"))
        rule.onNodeWithTag("workout_list").performScrollToNode(hasTestTag(line))
        rule.io { c.settings.setShowRecovering(false) }
        rule.waitUntil(20_000) { rule.onAllNodes(hasTestTag(line)).fetchSemanticsNodes().isEmpty() }
        rule.io { c.settings.setShowRecovering(true) }
        rule.waitFor(hasTestTag(line))
        rule.onNodeWithTag("tick_${ex.sets[0].id}").performClick()
        rule.waitUntil(20_000) { rule.onAllNodes(hasTestTag(line)).fetchSemanticsNodes().isEmpty() }
    }

    @Test fun restOfItsOwnAndTheLargeTimer() {
        rule.io { c.settings.setLargeRestTimer(true) }
        val ex = start("Squat", SetValues(weight = 100.0, reps = 5), SetValues(weight = 100.0, reps = 5))
        menuItem("exercise_rest")
        rule.onNodeWithTag("exercise_rest").performClick()
        rule.waitFor(hasTestTag("rest_choice_180"))
        rule.onNodeWithTag("rest_choice_180").performClick()
        rule.io { c.settings.restByExercise.first { it["Squat"] == 180 } }
        rule.onNodeWithTag("tick_${ex.sets[0].id}").performClick()
        rule.waitFor(hasTestTag("rest_time"))
        val rest = rule.io { c.sessions.current() }!!.rest as RestTimer.Running
        assertTrue("$rest", rest.endsAt - c.clock.now() in 150_000..180_000)
        shot(rule, rule.activity, "large_rest")
    }

    @Test fun theRowerFillsTheSetAndItsCellsShow() {
        val ex = start("Rowing (Machine)", SetValues(distanceKM = 2.0), SetValues(distanceKM = 2.0))
        fun cell(f: Field) = "cell_${ex.sets[0].id}_${f.column}"
        rule.onNodeWithTag(cell(Field.Rpm)).assertDoesNotExist()
        rule.onNodeWithTag("show_fields_${ex.id}").assertTextContains("rpm, /500m, kcal, bpm", substring = true)
        shot(rule, rule.activity, "rower")
        rule.io {
            c.rowerLink.select(ex.id)
            c.rowerLink.fill(RowerPiece(summary = Pm5.Summary(elapsedSec = 479.6, distanceM = 2000.0, averageStrokeRate = 28, dragFactor = 120, workoutType = 3, averagePaceSec = 119.9, averageHeartRate = 158)))
        }
        rule.waitFor(hasTestTag(cell(Field.Rpm)))
        val set = exercise(0).sets[0]
        assertTrue(set.done)
        assertEquals(28.0, set.values.rpm)
        assertEquals(158.0, set.values.heartRate)
        assertEquals(480, set.values.timeSec)
        rule.onNodeWithTag(cell(Field.TimePer500)).assertTextContains("2:00")
        assertEquals(2.0, set.values.distanceKM)
        shot(rule, rule.activity, "rower_filled")
        rule.onNodeWithTag("cell_${ex.sets[1].id}_${Field.Rpm.column}").assertExists()
    }

    @Test fun anImportedRowShowsItsResultsAndCanGetAHeartRate() {
        val now = System.currentTimeMillis()
        fun row(daysAgo: Int, bpm: Double?) = (now - daysAgo * 86_400_000L).let { at ->
            WorkoutSummaryDto(start = at, end = at + 1_196_000, name = "Rowing", source = "concept2", clientId = "row-$daysAgo", sets = 1) to
                Entry(
                    workout = "Rowing", start = at, end = at + 1_196_000, exercise = "Rowing (Machine)", distanceKM = 5.0, time = "00:19:56",
                    rpm = 26.0, timePer500 = 119.6, calories = 318.0, heartRate = bpm, checked = at + 1_196_000,
                )
        }
        rule.io {
            val rows = listOf(row(9, 158.0), row(3, null))
            c.history.applyServerHistory(rows.map { it.first }, rows.map { it.second }, complete = true)
        }
        rule.waitFor(hasText("History"))
        rule.onNodeWithText("History").performClick()
        rule.waitFor(hasTestTag("workout_row-9"))
        assertEquals(2, rule.onAllNodesWithText("External app", useUnmergedTree = true).fetchSemanticsNodes().size)
        shot(rule, rule.activity, "history_external")
        rule.onNodeWithTag("workout_row-9").performClick()
        rule.waitFor(hasText("5 km · 19:56 · 1:59.6 /500m · 26 rpm · 318 kcal · 158 bpm", substring = true))
        shot(rule, rule.activity, "history_row")

        // The other one had none: editing it offers the cell.
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitFor(hasTestTag("workout_row-3"))
        rule.onNodeWithTag("workout_row-3").performClick()
        rule.waitFor(hasTestTag("edit_workout"))
        rule.onNodeWithTag("edit_workout").performClick()
        rule.waitFor(hasTestTag("workout_title"))
        val ex = exercise(0)
        rule.waitFor(hasTestTag("show_fields_${ex.id}"))
        rule.onNodeWithTag("show_fields_${ex.id}").assertTextContains("bpm", substring = true).performClick()
        rule.waitFor(hasTestTag("cell_${ex.sets[0].id}_${Field.HeartRate.column}"))
        shot(rule, rule.activity, "row_all_cells")
    }

    @Test fun theSameWeightFourTimesSuggestsTheNext() {
        val now = System.currentTimeMillis()
        rule.io {
            val done = (1..4).map { i ->
                val at = now - i * 7 * 86_400_000L
                WorkoutSummaryDto(start = at, end = at + 3_600_000, name = "TEST Legs", source = "other-app", sets = 3) to
                    List(3) { Entry(workout = "TEST Legs", start = at, end = at + 3_600_000, exercise = "Squat", weight = 55.0, reps = 10) }
            }
            c.history.applyServerHistory(done.map { it.first }, done.flatMap { it.second }, complete = true)
        }
        val ex = start("Squat", *Array(3) { SetValues(weight = 55.0, reps = 10) })
        rule.waitFor(hasText("Same weight 4 times: try 57.5 kg"))
        shot(rule, rule.activity, "weight_reminder")

        // Off, or not that long yet: nothing.
        rule.io { c.settings.setWeightReminder(0) }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Same weight", substring = true).fetchSemanticsNodes().isEmpty() }
        rule.io { c.settings.setWeightReminder(4) }
        rule.waitFor(hasTestTag("progression_${ex.id}"))
        rule.onNodeWithTag("progression_${ex.id}").performClick()
        rule.io { c.sessions.session.first { it?.blocks?.first()?.exercises?.first()?.sets?.all { s -> s.values.weight == 57.5 } == true } }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Same weight", substring = true).fetchSemanticsNodes().isEmpty() }
    }

    @Test fun historyAndRecordsFromTheMenu() {
        val day = 86_400_000L
        val now = System.currentTimeMillis()
        rule.io {
            val done = listOf(60, 50, 41, 30, 21, 12, 5).mapIndexed { i, ago ->
                val at = now - ago * day
                val kg = listOf(80.0, 85.0, 82.5, 90.0, 95.0, 92.5, 100.0)[i]
                WorkoutSummaryDto(start = at, end = at + 3_600_000, name = "TEST $i", source = "other-app", sets = 2) to
                    listOf(kg to 5, kg - 10 to 8).map { (w, r) -> Entry(workout = "TEST $i", start = at, end = at + 3_600_000, exercise = "Squat", weight = w, reps = r) }
            }
            c.history.applyServerHistory(done.map { it.first }, done.flatMap { it.second }, complete = true)
        }
        start("Squat", SetValues(weight = 100.0, reps = 5))
        menuItem("exercise_history_menu")
        rule.onNodeWithTag("exercise_history_menu").performClick()
        rule.waitFor(hasTestTag("progress_chart"))
        rule.onNodeWithTag("records_table").assertExists()
        shot(rule, rule.activity, "progress")
    }
}
