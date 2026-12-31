package dev.johboh.workouttracker.ui

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.johboh.workouttracker.MainActivity
import dev.johboh.workouttracker.data.repo.TemplateItem
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.ui.templates.TemplateList
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TemplateListTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    /** As the app starts: the workouts are there first, "Up next" and the muscle readiness a moment later. */
    @Test fun cardsThatComeLaterAreInView() {
        var late by mutableStateOf(false)
        val items = (1..30).map { TemplateItem("t$it", Template(name = "Workout $it", blocks = emptyList()), null, 0, false) }
        rule.runOnUiThread {
            rule.activity.setContent {
                TemplateList(items, SettingsStore.SORT_NAME, {}, {}) {
                    if (late) Text("Up next", Modifier.height(120.dp).testTag("late_card"))
                }
            }
        }
        rule.waitForIdle()
        rule.runOnUiThread { late = true }
        rule.waitForIdle()
        rule.onNodeWithTag("late_card").assertIsDisplayed()
    }
}
