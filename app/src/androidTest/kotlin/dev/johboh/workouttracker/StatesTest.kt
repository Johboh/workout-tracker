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
import dev.johboh.workouttracker.data.db.OutboxKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The empty and error states lead somewhere. Offline throughout. */
@RunWith(AndroidJUnit4::class)
class StatesTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val c get() = InstrumentationRegistry.getInstrumentation().targetContext.container

    @Before fun isolate() = runBlocking {
        c.settings.setServerUrl(TemplateEditorTest.OFFLINE_URL)
        c.syncEngine.run()
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
    }

    @After fun restore() = runBlocking {
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        c.settings.setServerUrl(TestServer.url)
        Unit
    }

    private fun waitFor(matcher: SemanticsMatcher) =
        rule.waitUntil(10_000) { rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    @Test fun anEmptyOfflineFirstRunExplainsItself() {
        waitFor(hasTestTag("create_template"))
        // Import needs a first sync; until then the text says so.
        rule.onNodeWithTag("import_templates").assertDoesNotExist()
        rule.onNode(hasText("Once the app has synced", substring = true)).assertExists()
        rule.onNodeWithText("History").performClick()
        waitFor(hasText("No history yet"))
    }

    @Test fun aRefusedUploadIsShownWithTryAgain() {
        val id = runBlocking {
            val id = c.database.outbox().enqueue(OutboxKind.DeleteWorkout, "TEST-refused", c.clock.now())
            c.database.outbox().failed(id, "HTTP 400: TEST refused", c.clock.now(), blocked = true)
            id
        }
        waitFor(hasTestTag("refused_banner"))
        rule.onNodeWithTag("refused_banner").performClick()
        waitFor(hasTestTag("retry_$id"))
        rule.onNodeWithText("HTTP 400: TEST refused").assertExists()
    }
}
