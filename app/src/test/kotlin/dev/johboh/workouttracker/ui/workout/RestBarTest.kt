package dev.johboh.workouttracker.ui.workout

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.johboh.workouttracker.domain.model.RestTimer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/** The time that is left has to be readable on a narrow phone too. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RestBarTest {
    @get:Rule val rule = createComposeRule()

    @Test fun theWholeTimeOfAPausedRestShows() = shows("Rest 10:00", RestTimer.Paused(600_000, 600_000))

    @Test fun theWholeTimeOverShows() = shows("Rest over +2:05", RestTimer.Running(NOW - 125_000, 90_000))

    private fun shows(text: String, rest: RestTimer) {
        rule.setContent {
            Box(Modifier.requiredWidth(360.dp)) { RestBar(rest, NOW, {}, {}, {}, {}, {}, sound = true, onToggleSound = {}) }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        check(rule.onNodeWithTag("rest_time").fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts))
        val layout = layouts.single()
        assertEquals(text, layout.layoutInput.text.text)
        assertFalse(layout.hasVisualOverflow)
        assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1))
    }

    private companion object {
        const val NOW = 1_800_000_000_000
    }
}
