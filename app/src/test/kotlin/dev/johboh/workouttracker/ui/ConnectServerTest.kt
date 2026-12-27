package dev.johboh.workouttracker.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.johboh.workouttracker.MainActivity
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.UiTestSetup
import dev.johboh.workouttracker.UiTestSetup.c
import dev.johboh.workouttracker.UiTestSetup.io
import dev.johboh.workouttracker.UiTestSetup.shot
import dev.johboh.workouttracker.UiTestSetup.waitFor
import dev.johboh.workouttracker.data.db.EntryEntity
import dev.johboh.workouttracker.data.db.OutboxKind
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.DataDto
import dev.johboh.workouttracker.data.net.WorkoutsDto
import java.util.Collections
import kotlinx.coroutines.flow.first
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Settings → Server, with a phone that has been used without one. */
@RunWith(AndroidJUnit4::class)
class ConnectServerTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val server = MockWebServer()
    private val requests = Collections.synchronizedList(mutableListOf<String>())
    private val theirs = TestData.workout("Theirs", 1_790_000_000_000, exercise = "Squat")
    private val mine = TestData.workout("Mine", 1_790_100_000_000, exercise = "Squat")

    @Before fun start() {
        UiTestSetup.isolate(rule)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += "${request.method} ${request.url.encodedPath}"
                val there = listOfNotNull(theirs, mine.takeIf { "PUT /workouts/mine" in requests })
                val body = when (request.url.encodedPath) {
                    "/health" -> """{"ok": true, "id": "a"}"""
                    "/templates" -> """{"rev": 0, "templates": []}"""
                    "/workouts" -> ApiClient.responseJson.encodeToString(WorkoutsDto.serializer(), WorkoutsDto(there.map { TestData.summary(it, "app", it[0].workout.lowercase()) }, there.size))
                    "/data" -> ApiClient.responseJson.encodeToString(DataDto.serializer(), DataDto(there.flatten()))
                    "/workouts/mine" -> """{"saved": true, "created": true, "changed": true, "client_id": "mine", "start": 1}"""
                    else -> "{}"
                }
                return MockResponse.Builder().code(200).body(body).build()
            }
        }
        server.start()
        rule.io {
            c.settings.clearServerUrl()
            val es = mine
            c.database.workouts().put(
                WorkoutEntity("mine", WorkoutSource.App, "mine", es[0].start, es[0].end, "Mine", null, SyncState.Queued, es.size, listOf("Squat"), null),
                es.mapIndexed { i, e -> EntryEntity.of("mine", i, e) },
            )
            c.database.outbox().enqueue(OutboxKind.PutWorkout, "mine", 1)
        }
        rule.waitFor(hasTestTag("open_settings"))
        rule.onNodeWithTag("open_settings").performClick()
        rule.waitFor(hasTestTag("settings_server"))
        rule.onNodeWithTag("settings_server").performScrollTo().performClick()
        rule.waitFor(hasTestTag("server_why"))
    }

    @After fun stop() {
        rule.io { c.settings.setServerUrl("https://test.invalid") }
        UiTestSetup.restore(rule)
        server.close()
    }

    private fun enter(url: String) {
        rule.onNodeWithTag("server_url").performScrollTo().performTextReplacement(url)
        rule.onNodeWithTag("save_server_url").performScrollTo().performClick()
    }

    @Test fun aServerWithWorkoutsIsAskedAbout() {
        val url = server.url("/").toString().trimEnd('/')
        enter("  $url/ ")
        rule.waitFor(hasText("This server already has 1 workout, and this phone has 1 workout that the server does not have.", substring = true))
        shot(rule, rule.activity, "combine")
        rule.onNodeWithText("Cancel").performClick()
        assertEquals("", rule.io { c.settings.serverUrl.first() })
        assertTrue(requests.none { it.startsWith("PUT") })

        rule.onNodeWithTag("save_server_url").performClick()
        rule.waitFor(hasTestTag("confirm_combine"))
        rule.onNodeWithTag("confirm_combine").performClick()
        rule.waitUntil("sent", 20_000) { rule.waitForIdle(); "GET /bodyweight" in requests }
        assertTrue("$requests", "PUT /workouts/mine" in requests)
        assertEquals(listOf("Mine", "Theirs"), rule.io { c.syncEngine.changeServer {}; c.database.workouts().all().map { it.name }.sorted() })
        assertEquals(url, rule.io { c.settings.serverUrl.first() })

        rule.activityRule.scenario.recreate()
        rule.waitFor(hasText(url))
        rule.onNodeWithTag("server_url").performScrollTo().assertIsDisplayed()
    }

    @Test fun anAddressWithoutAServerIsNotSaved() {
        enter("https://test.invalid")
        rule.waitFor(hasText("No server answers at this address.", substring = true))
        shot(rule, rule.activity, "no-server")
        assertEquals("", rule.io { c.settings.serverUrl.first() })
        assertTrue(rule.onAllNodesWithTag("leave_server").fetchSemanticsNodes().isEmpty())
    }
}
