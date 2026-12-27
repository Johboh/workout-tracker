package dev.johboh.workouttracker.ui

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.johboh.workouttracker.MainActivity
import dev.johboh.workouttracker.UiTestSetup
import dev.johboh.workouttracker.UiTestSetup.c
import dev.johboh.workouttracker.UiTestSetup.io
import dev.johboh.workouttracker.UiTestSetup.shot
import dev.johboh.workouttracker.UiTestSetup.waitFor
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ExercisesDto
import dev.johboh.workouttracker.shotDialog
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.Collections
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.fakes.RoboCursor

/**
 * An import, its undo and an export through the app, against the server's own answers
 * (resources/transfer: made by its code from a made-up file).
 */
@RunWith(AndroidJUnit4::class)
class TransferFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val server = MockWebServer()
    private val requests = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
    @Volatile private var preview = golden("preview")
    @Volatile private var undone = false
    private val file: Uri = Uri.parse("content://files.test/log%3A1")

    private fun golden(name: String) = requireNotNull(javaClass.getResource("/transfer/$name.json")).readText()

    @Before fun start() {
        UiTestSetup.isolate(rule)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += "${request.method} ${request.target}" to request.body?.utf8().orEmpty()
                val (code, body) = when (request.url.encodedPath) {
                    "/health" -> 200 to """{"ok": true}"""
                    "/templates" -> 200 to """{"rev": 0, "templates": []}"""
                    "/exercises" -> 200 to ApiClient.responseJson.encodeToString(ExercisesDto.serializer(), ExercisesDto(exercises = UiTestSetup.LIBRARY))
                    "/workouts" -> 200 to """{"workouts": [], "total": 0}"""
                    "/data" -> 200 to """{"entries": []}"""
                    "/bodyweight" -> 200 to """{"bodyweight": 72, "date": "2026-12-10"}"""
                    "/import/preview" -> (if ("\"error\"" in preview) 422 else 200) to preview
                    "/import" -> 200 to golden("import")
                    "/imports" -> 200 to golden("imports").let { if (undone) it.replaceFirst("\"undone_at\": null", "\"undone_at\": \"2026-12-23T15:00:00+01:00\"") else it }
                    "/imports/2/undo" -> 200 to golden("undo").also { undone = true }
                    else -> 404 to """{"error": "Not found"}"""
                }
                return MockResponse.Builder().code(code).body(body).build()
            }
        }
        server.start()
        val url = server.url("/").toString().trimEnd('/')
        rule.io { c.settings.setServerUrl(url) }

        val files = shadowOf(rule.activity.contentResolver)
        files.registerInputStreamSupplier(file) { "workout,start\r\nÖvre,1\r\n".byteInputStream() }
        files.setCursor(file, RoboCursor().apply { setColumnNames(listOf(OpenableColumns.DISPLAY_NAME)); setResults(arrayOf(arrayOf("log.csv"))) })

        rule.waitFor(hasTestTag("open_settings"))
        rule.onNodeWithTag("open_settings").performClick()
        rule.waitFor(hasTestTag("settings_transfer"))
        rule.onNodeWithTag("settings_transfer").performScrollTo().performClick()
        rule.waitFor(hasTestTag("transfer_import_2"))
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("settings").fetchSemanticsNodes().isEmpty() }
    }

    @After fun stop() {
        rule.io { c.settings.setServerUrl("https://test.invalid") }
        UiTestSetup.restore(rule)
        server.close()
    }

    /** What the app asked Android for, answered with [uri]. */
    private fun answer(action: String, uri: Uri): Intent {
        var asked: Intent? = null
        rule.waitUntil("$action", 10_000) {
            rule.waitForIdle()
            asked = asked ?: shadowOf(rule.activity).nextStartedActivityForResult?.intent
            asked != null
        }
        assertEquals(action, asked!!.action)
        rule.runOnUiThread { shadowOf(rule.activity).receiveResult(asked, android.app.Activity.RESULT_OK, Intent().setData(uri)) }
        return asked!!
    }

    private fun chooseTheFile() {
        rule.onNodeWithTag("transfer_choose").performScrollTo().performClick()
        answer(Intent.ACTION_OPEN_DOCUMENT, file)
    }

    private fun show(tag: String) = rule.onNodeWithTag("import_workouts").performScrollToNode(hasTestTag(tag))

    private fun sent(path: String): JsonObject =
        ApiClient.responseJson.parseToJsonElement(requests.last { it.first == "POST $path" }.second).jsonObject

    @Test fun anImportFromTheFileToTheHistory() {
        chooseTheFile()
        rule.waitFor(hasTestTag("import_do") and hasText("Import 2 workouts"))
        assertEquals("workout,start\r\nÖvre,1\r\n", String(Base64.getDecoder().decode(sent("/import/preview")["file"]!!.jsonPrimitive.content)))
        assertEquals("log.csv", sent("/import/preview")["filename"]!!.jsonPrimitive.content)
        assertTrue("nothing is imported by looking", requests.none { it.first == "POST /import" })
        shot(rule, rule.activity, "import_plan")

        // Two exercises need a choice; the third is only in a workout that may be a double.
        rule.onNodeWithTag("unknown_Barbell Front Squats").assertTextContains("→ Front Squat", substring = true)
        rule.onNodeWithTag("unknown_Sandbag Carry").assertTextContains("→ A new exercise of your own", substring = true)
        assertTrue(rule.onAllNodesWithTag("unknown_Atlas Stone Lift").fetchSemanticsNodes().isEmpty())

        // A choice from the list, and one from the whole library.
        rule.onNodeWithTag("unknown_Sandbag Carry").performClick()
        rule.waitFor(hasTestTag("choice_skip"))
        shotDialog(rule, "import_choice")
        rule.onNodeWithTag("choice_skip").performClick()
        rule.waitFor(hasTestTag("unknown_Sandbag Carry") and hasText("Its sets are left out", substring = true))
        rule.onNodeWithTag("unknown_Barbell Front Squats").performClick()
        rule.waitFor(hasTestTag("choice_other"))
        rule.onNodeWithTag("choice_other").performClick()
        rule.waitFor(hasText("Barbell Front Squats is…"))
        rule.waitFor(hasText("Bench Press"))
        rule.onNode(hasText("Bench Press")).performClick()
        rule.waitFor(hasTestTag("unknown_Barbell Front Squats") and hasText("→ Bench Press", substring = true))

        // The one that may be a double brings its own exercise, and leaves the choices made.
        show("import_overlapping")
        rule.onNodeWithTag("import_overlapping").performClick()
        rule.waitFor(hasTestTag("import_do") and hasText("Import 3 workouts"))
        show("unknown_Atlas Stone Lift")
        show("unknown_Sandbag Carry")
        rule.onNodeWithTag("unknown_Sandbag Carry").assertTextContains("Its sets are left out", substring = true)
        show("import_overlap")
        rule.onNodeWithTag("import_overlap").performClick()
        rule.waitFor(hasText("You have:", substring = true))
        show("import_unreadable")
        rule.onNodeWithTag("import_unreadable").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("import_workouts").performScrollToNode(hasText("Line 9", substring = true))
        shot(rule, rule.activity, "import_more")

        rule.onNodeWithTag("import_do").assertIsEnabled().performClick()
        rule.waitFor(hasTestTag("import_done") and hasText("2 workouts with 4 sets"))
        shot(rule, rule.activity, "import_done")
        val body = sent("/import")
        assertEquals("true", body["overlapping"].toString())
        assertEquals(
            mapOf("Atlas Stone Lift" to """{"create":true}""", "Barbell Front Squats" to """{"to":"Bench Press"}""", "Sandbag Carry" to """{"skip":true}"""),
            body["exercises"]!!.jsonObject.mapValues { it.value.toString() },
        )
        assertEquals("once", 1, requests.count { it.first == "POST /import" })
        // Then the history is fetched.
        rule.waitUntil("the history", 10_000) { rule.waitForIdle(); requests.indexOfLast { it.first.startsWith("GET /data") } > requests.indexOfFirst { it.first == "POST /import" } }
        rule.onNodeWithTag("import_close").performClick()
        rule.waitFor(hasTestTag("transfer_choose"))
    }

    @Test fun onlyNewWorkoutsUnlessAsked() {
        chooseTheFile()
        rule.waitFor(hasTestTag("import_do") and hasText("Import 2 workouts"))
        rule.onNodeWithTag("import_do").performClick()
        rule.waitFor(hasTestTag("import_done"))
        val body = sent("/import")
        assertEquals("false", body["overlapping"].toString())
        assertEquals("no choice for what is not imported", setOf("Barbell Front Squats", "Sandbag Carry"), body["exercises"]!!.jsonObject.keys)
    }

    @Test fun aFileThatIsNoWorkoutFile() {
        preview = golden("error")
        chooseTheFile()
        rule.waitFor(hasTestTag("import_unreadable") and hasText("This is not a workout file", substring = true))
        assertTrue(rule.onAllNodesWithTag("import_do").fetchSemanticsNodes().isEmpty())
    }

    @Test fun nothingNewCannotBeImported() {
        preview = """{"filename": "log.csv", "workouts": 1, "sets": 2, "counts": {"same": 1}}"""
        chooseTheFile()
        rule.waitFor(hasTestTag("import_do") and hasText("Nothing to import"))
        rule.onNodeWithTag("import_do").assertIsNotEnabled()
    }

    @Test fun anImportIsUndoneAfterAsking() {
        rule.onNodeWithTag("transfer_undo_2").performScrollTo()
        shot(rule, rule.activity, "transfer")
        rule.onNodeWithTag("transfer_undo_2").performClick()
        rule.waitFor(hasText("The 2 workouts of this import will be deleted.", substring = true))
        assertTrue(requests.none { "undo" in it.first })
        rule.onNodeWithTag("transfer_undo_yes").performClick()
        rule.waitUntil("undone", 10_000) { rule.waitForIdle(); rule.onAllNodesWithTag("transfer_undo_2").fetchSemanticsNodes().isEmpty() }
        assertEquals(1, requests.count { it.first == "POST /imports/2/undo" })
    }

    @Test fun anExportIsSavedWhereAsked() {
        rule.io {
            val e = dev.johboh.workouttracker.TestData.workout("TEST", 1_790_000_000_000)
            c.history.applyServerHistory(listOf(dev.johboh.workouttracker.TestData.summary(e, "app", "c1")), e, complete = true)
        }
        rule.waitFor(hasTestTag("transfer_count") and hasText("1 workout."))
        rule.onNodeWithTag("transfer_plain").performScrollTo().performClick()
        val to = Uri.parse("content://files.test/new")
        val saved = ByteArrayOutputStream()
        shadowOf(rule.activity.contentResolver).registerOutputStream(to, saved)
        rule.onNodeWithTag("transfer_save").performScrollTo().performClick()
        val asked = answer(Intent.ACTION_CREATE_DOCUMENT, to)
        assertTrue(asked.getStringExtra(Intent.EXTRA_TITLE)!!, Regex("""workouts-\d{8}-\d{6}\.csv""").matches(asked.getStringExtra(Intent.EXTRA_TITLE)!!))
        rule.waitUntil("written", 10_000) { rule.waitForIdle(); saved.size() > 0 }
        val csv = saved.toString("UTF-8")
        assertTrue(csv, csv.startsWith("workout,start,end,exercise,") && "\r\nTEST,1790000000000," in csv)
        assertFalse("for another app", "heartRate" in csv.lines().first())

        // Shared: the same, handed to another app that may read just this file.
        rule.onNodeWithTag("transfer_share").performScrollTo().performClick()
        var chooser: Intent? = null
        rule.waitUntil("the share sheet", 10_000) { rule.waitForIdle(); chooser = chooser ?: shadowOf(rule.activity).nextStartedActivity?.takeIf { it.action == Intent.ACTION_CHOOSER }; chooser != null }
        @Suppress("DEPRECATION") val send = chooser!!.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        @Suppress("DEPRECATION") val uri = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertEquals("${rule.activity.packageName}.files", uri.authority)
        assertEquals(csv, rule.activity.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() })
    }
}
