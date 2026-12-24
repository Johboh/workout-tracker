package dev.johboh.workouttracker.widget

import android.app.Application
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.testing.unit.hasRunCallbackClickAction
import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.testing.unit.hasContentDescription
import androidx.glance.testing.unit.hasText
import dev.johboh.workouttracker.domain.session.Rotation
import dev.johboh.workouttracker.domain.stats.Weeks
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WorkoutWidgetTest {
    @Test fun `up next with Start, and this week`() = runGlanceAppWidgetUnitTest {
        val next = Rotation.Next("a", "Four day split: Day A", "Day A", lastDoneAt = null, inRotation = true)
        provideComposable { Content(WidgetState(next = next, estimateMs = 70 * 60_000L, week = Weeks.Week(2, 3, 6))) }
        onNode(hasText("Up next · Four day split")).assertExists()
        onNode(hasText("Day A")).assertExists()
        onNode(hasText("≈ 1 h 10 min")).assertExists()
        onNode(hasText("Start")).assertExists()
        onNode(hasText("This week: 2 of 3 · 6-week streak")).assertExists()
    }

    @Test fun `a workout in progress offers Resume`() = runGlanceAppWidgetUnitTest {
        provideComposable { Content(WidgetState(running = WidgetState.Running("Day B", 7, 16, editing = false), week = Weeks.Week(1, 3, 0))) }
        onNode(hasText("Workout in progress")).assertExists()
        onNode(hasText("7 / 16 sets")).assertExists()
        onNode(hasText("Resume")).assertExists()
        onNode(hasText("This week: 1 of 3")).assertExists()
    }

    @Test fun `a workout in progress shows the exercise, and its circles tick`() = runGlanceAppWidgetUnitTest {
        setAppWidgetSize(DpSize(276.dp, 204.dp))
        fun row(id: Long, done: Boolean) = SetCard.Row(id, "$id", null, listOf(SetCard.Cell("80", "kg"), SetCard.Cell("8", "reps")), null, done, next = !done)
        val card = SetCard("c", "Romanian Deadlift", "Bar 20 kg", listOf(row(1, true), row(2, false)))
        provideComposable { Content(WidgetState(running = WidgetState.Running("Day B", 7, 16, editing = false, card = card))) }
        onNode(hasText("Romanian Deadlift")).assertExists()
        onNode(hasText("Bar 20 kg")).assertExists()
        onNode(hasText("7 / 16")).assertExists()
        fun tick(set: Long, done: Boolean) = hasRunCallbackClickAction<TickSet>(actionParametersOf(TickSet.WORKOUT to "c", TickSet.SET to set, TickSet.DONE to done))
        onNode(hasContentDescription("Set 1, done")).assert(tick(1, done = false))
        onNode(hasContentDescription("Set 2, mark done")).assert(tick(2, done = true))
    }

    @Test fun `with every set done it offers Finish`() = runGlanceAppWidgetUnitTest {
        provideComposable { Content(WidgetState(running = WidgetState.Running("Day B", 16, 16, editing = false))) }
        onNode(hasText("All 16 sets done")).assertExists()
        onNode(hasText("Finish")).assertExists()
    }
}
