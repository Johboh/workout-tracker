package dev.johboh.workouttracker

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsPersistenceTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val testUrl = "https://test.invalid:8443"

    @After fun restoreDefault() = runBlocking {
        InstrumentationRegistry.getInstrumentation().targetContext.container.settings
            .setServerUrl(TestServer.url)
        Unit
    }

    @Test fun serverUrlSurvivesActivityRecreation() {
        rule.onNodeWithTag("open_settings").performClick()
        rule.onNodeWithTag("settings_server").performScrollTo().performClick()
        rule.onNodeWithTag("server_url").performScrollTo().performTextReplacement("  $testUrl/ ")
        rule.onNodeWithTag("save_server_url").performScrollTo().performClick()
        rule.waitUntil(5_000) {
            rule.onAllNodes(hasText("Server address saved")).fetchSemanticsNodes().isNotEmpty()
        }

        rule.activityRule.scenario.recreate()

        // Navigation state is restored, so the page is shown again, filled from storage.
        rule.onNodeWithTag("server_url").performScrollTo().assertIsDisplayed()
        rule.waitUntil(5_000) {
            rule.onAllNodes(hasText(testUrl)).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
