package dev.johboh.workouttracker.data.net

import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ApiClientTest {
    private val server = MockWebServer()
    private lateinit var url: String

    @Before fun start() {
        server.start()
        url = server.url("/").toString().trimEnd('/')
    }

    @After fun stop() = server.close()

    private fun client(base: () -> String = { url }, okHttp: OkHttpClient = ApiClient.defaultOkHttp()) =
        ApiClient({ base() }, okHttp)

    private fun respond(code: Int, body: String) =
        server.enqueue(MockResponse.Builder().code(code).body(body).build())

    @Test fun `200 is parsed, unknown keys ignored`() = runTest {
        respond(200, """{"ok": true, "time": "2026-12-11T10:00:00+01:00", "version": 7}""")
        val r = client().call { health() }
        assertEquals(ApiResult.Ok(HealthDto(true, "2026-12-11T10:00:00+01:00"), 200), r)
        assertEquals("/health", server.takeRequest().target)
    }

    @Test fun `404 is an HttpError with the server's message, not retried`() = runTest {
        respond(404, """{"error": "Not found"}""")
        val r = client().call { workout("abc") } as ApiResult.HttpError
        assertEquals(404, r.code)
        assertEquals("HTTP 404: Not found", r.message)
        assertFalse(r.retryable)
    }

    @Test fun `409 keeps the body for the caller`() = runTest {
        respond(409, """{"error": "start clash", "start": 1796800000000}""")
        val r = client().call { putWorkout("abc", ApiClient.workoutBody(emptyList())) } as ApiResult.HttpError
        assertEquals(409, r.code)
        assertTrue(r.body!!.contains("1796800000000"))
    }

    @Test fun `422 FastAPI detail becomes one line`() = runTest {
        respond(422, """{"detail": [{"loc": ["body", "entries"], "msg": "Field required"}, {"msg": "bad"}]}""")
        val r = client().call { putWorkout("abc", ApiClient.workoutBody(emptyList())) } as ApiResult.HttpError
        assertEquals("HTTP 422: Field required; bad", r.message)
    }

    @Test fun `5xx is retryable`() = runTest {
        respond(503, "")
        val r = client().call { health() } as ApiResult.HttpError
        assertEquals("HTTP 503", r.message)
        assertTrue(r.retryable)
    }

    @Test fun `unreadable body is an error, not a crash`() = runTest {
        respond(200, "<html>proxy login</html>")
        val r = client().call { health() } as ApiResult.HttpError
        assertEquals(0, r.code)
    }

    @Test fun `timeout is offline`() = runTest {
        server.enqueue(MockResponse.Builder().body("{}").headersDelay(2, TimeUnit.SECONDS).build())
        val fast = OkHttpClient.Builder().readTimeout(200, TimeUnit.MILLISECONDS).build()
        assertTrue(client(okHttp = fast).call { health() } is ApiResult.Offline)
    }

    @Test fun `connection refused is offline`() = runTest {
        val port = ServerSocket(0).use { it.localPort }
        assertTrue(client({ "http://127.0.0.1:$port" }).call { health() } is ApiResult.Offline)
    }

    @Test fun `unknown host is offline`() = runTest {
        assertTrue(client({ "http://no-such-host.invalid" }).call { health() } is ApiResult.Offline)
    }

    @Test fun `a changed server address applies to the next call`() = runTest {
        val other = MockWebServer().apply { start() }
        other.enqueue(MockResponse.Builder().body("""{"ok": true}""").build())
        respond(200, """{"ok": true}""")
        var base = url
        val api = client({ base })
        api.call { health() }
        base = other.url("/").toString().trimEnd('/')
        api.call { health() }
        assertEquals(1, server.requestCount)
        assertEquals(1, other.requestCount)
        other.close()
    }

    @Test fun `workout body has every column, null where empty, whole numbers as integers`() = runTest {
        val e = Entry(workout = "W", start = 1, end = 2, exercise = "Bench Press", weight = 20.0, reps = 10, checked = 2)
        respond(201, """{"saved": true, "created": true, "client_id": "abc", "start": 1}""")
        val r = client().call { putWorkout("abc", ApiClient.workoutBody(listOf(e))) }
        assertEquals(ApiResult.Ok(PutWorkoutDto(saved = true, created = true, clientId = "abc", start = 1), 201), r)

        val req = server.takeRequest()
        assertEquals("PUT", req.method)
        assertEquals("/workouts/abc", req.target)
        assertTrue(req.headers["Content-Type"]!!.startsWith("application/json"))
        val text = req.body!!.utf8()
        val entry = DomainJson.entries.parseToJsonElement(text).jsonObject["entries"]!!.jsonArray[0].jsonObject
        assertEquals(COLUMNS, entry.keys.toList())
        assertTrue(text.contains("\"weight\":20,"))
        assertTrue(text.contains("\"extraWeight\":null"))
    }

    @Test fun `template body leaves out defaults and adds base_rev only when known`() {
        val t = Template(
            name = "TEST A",
            blocks = listOf(TBlock(BlockType.Exercise, exercises = listOf(TExercise("Bench Press", sets = listOf(TSet(weight = 60.0, reps = 5)))))),
        )
        val withRev = ApiClient.templateBody(t, 12).utf8()
        assertTrue(withRev, withRev.contains("\"base_rev\":12"))
        assertFalse(withRev, withRev.contains("warmup"))
        assertTrue(withRev, withRev.contains("\"weight\":60"))
        assertFalse(ApiClient.templateBody(t, null).utf8().contains("base_rev"))
    }

    @Test fun `template body always says fixed, never sends the read-only fields`() {
        val t = Template(name = "TEST A", blocks = emptyList(), lastDone = "2026-12-11T10:00:00+01:00", canUndo = true)
        val body = ApiClient.templateBody(t, null).utf8()
        assertTrue(body, body.contains("\"fixed\":false"))
        assertFalse(body, body.contains("last_done"))
        assertFalse(body, body.contains("can_undo"))
        assertTrue(ApiClient.templateBody(t.copy(fixed = true), null).utf8().contains("\"fixed\":true"))
    }

    @Test fun `workout body names the template and the carry-over only when there is one`() {
        assertEquals("{\"entries\":[]}", ApiClient.workoutBody(emptyList()).utf8())
        assertEquals("{\"entries\":[],\"template_id\":\"t1\"}", ApiClient.workoutBody(emptyList(), "t1", "values").utf8())
        assertEquals(
            "{\"entries\":[],\"template_id\":\"t1\",\"template_update\":\"structure\"}",
            ApiClient.workoutBody(emptyList(), "t1", "structure").utf8(),
        )
        assertEquals("{\"entries\":[]}", ApiClient.workoutBody(emptyList(), null, "structure").utf8())
    }

    @Test fun `workout body sends swaps only with a template`() {
        val swaps = listOf(dev.johboh.workouttracker.domain.session.Swap("Romanian Deadlift", "Stiff-Legged Deadlift"), dev.johboh.workouttracker.domain.session.Swap("Squat", "Leg Press", keep = true))
        assertEquals(
            "{\"entries\":[],\"template_id\":\"t1\",\"swaps\":[{\"from\":\"Romanian Deadlift\",\"to\":\"Stiff-Legged Deadlift\",\"keep\":false},{\"from\":\"Squat\",\"to\":\"Leg Press\",\"keep\":true}]}",
            ApiClient.workoutBody(emptyList(), "t1", null, swaps).utf8(),
        )
        assertEquals("{\"entries\":[]}", ApiClient.workoutBody(emptyList(), null, null, swaps).utf8())
        assertEquals("{\"entries\":[],\"template_id\":\"t1\"}", ApiClient.workoutBody(emptyList(), "t1", null, emptyList()).utf8())
    }

    @Test fun `workout body sends the layout with the template, each set done or not`() {
        val layout = listOf(
            dev.johboh.workouttracker.domain.model.TBlock(
                dev.johboh.workouttracker.domain.model.BlockType.Exercise,
                exercises = listOf(
                    dev.johboh.workouttracker.domain.model.TExercise(
                        "Squat",
                        sets = listOf(
                            dev.johboh.workouttracker.domain.model.TSet(weight = 100.0, reps = 5, done = true),
                            dev.johboh.workouttracker.domain.model.TSet(weight = 100.0, reps = 5, done = false),
                        ),
                    ),
                ),
            ),
        )
        assertEquals(
            "{\"entries\":[],\"template_id\":\"t1\",\"layout\":[{\"type\":\"exercise\",\"exercises\":[{\"exercise\":\"Squat\",\"sets\":[{\"weight\":100,\"reps\":5,\"done\":true},{\"weight\":100,\"reps\":5,\"done\":false}]}]}]}",
            ApiClient.workoutBody(emptyList(), "t1", null, emptyList(), layout).utf8(),
        )
        assertEquals("{\"entries\":[]}", ApiClient.workoutBody(emptyList(), null, null, emptyList(), layout).utf8())
    }

    private fun okhttp3.RequestBody.utf8() = Buffer().also { writeTo(it) }.readUtf8()

    companion object {
        val COLUMNS = listOf(
            "workout", "start", "end", "exercise", "specialset", "weight", "bodyweight", "extraWeight",
            "distanceKM", "distanceM", "reps", "rpm", "time-per-500", "calories", "time", "warmup", "max",
            "fail", "checked", "setComment", "workoutComment", "form", "sleep", "calories_2", "stress",
        )
    }
}
