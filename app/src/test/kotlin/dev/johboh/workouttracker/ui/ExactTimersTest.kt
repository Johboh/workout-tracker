package dev.johboh.workouttracker.ui

import android.app.AlarmManager
import android.provider.Settings
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.johboh.workouttracker.MainActivity
import dev.johboh.workouttracker.UiTestSetup
import dev.johboh.workouttracker.UiTestSetup.c
import dev.johboh.workouttracker.UiTestSetup.io
import dev.johboh.workouttracker.UiTestSetup.waitFor
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionOps
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager

/** The app from Google Play may only let a timer sound on the exact second when the user allows it. */
@RunWith(AndroidJUnit4::class)
class ExactTimersTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Before fun start() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        UiTestSetup.isolate(rule)
    }

    @After fun stop() {
        rule.io { c.sessions.discard() }
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        UiTestSetup.restore(rule)
    }

    @Test fun askedWhenTheRestTimerFirstRunsAndThenInTheSettings() {
        val set = rule.io {
            c.starter.empty("W")
            c.sessions.update { SessionOps.addExerciseBlock(it, ExerciseRef("Bench Press", ExerciseKind.WeightReps.fields), List(3) { SetValues(weight = 60.0, reps = 5) }) }
            c.sessions.current()!!.blocks[0].exercises[0].sets
        }
        rule.waitFor(hasTestTag("tick_${set[0].id}"))
        rule.onNodeWithTag("tick_${set[0].id}").performClick()
        rule.waitFor(hasTestTag("exact_timers_dialog"))
        rule.onNodeWithTag("exact_timers_allow").performClick()
        rule.waitForIdle()
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, shadowOf(rule.activity).nextStartedActivity.action)
        rule.waitUntil(5_000) { rule.io { c.settings.exactTimersAsked.first() } }
        rule.onNodeWithTag("tick_${set[1].id}").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("only once", 0, rule.onAllNodesWithTag("exact_timers_dialog").fetchSemanticsNodes().size)

        rule.io { c.sessions.discard() }
        rule.waitFor(hasTestTag("open_settings"))
        rule.onNodeWithTag("open_settings").performClick()
        rule.waitFor(hasTestTag("settings_timers"))
        rule.onNodeWithTag("settings_timers").performClick()
        rule.waitFor(hasTestTag("exact_timers"))
    }
}
