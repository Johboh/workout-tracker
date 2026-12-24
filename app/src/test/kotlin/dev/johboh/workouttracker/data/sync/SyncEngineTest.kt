package dev.johboh.workouttracker.data.sync

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.db.MetaKeys
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.DataDto
import dev.johboh.workouttracker.data.net.WorkoutsDto
import dev.johboh.workouttracker.data.repo.ExerciseRenames
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.data.repo.HistoryRepo
import dev.johboh.workouttracker.data.repo.SessionRepo
import dev.johboh.workouttracker.data.repo.TemplateRepo
import dev.johboh.workouttracker.data.settings.SettingsStore
import java.io.File
import java.time.LocalDate
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SyncEngineTest {
    @get:Rule val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val db = TestData.memDb()
    private val clock = TestData.FakeClock()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var settings: SettingsStore
    private lateinit var engine: SyncEngine

    private val pyramid = TestData.golden("power-emom")
    private val paths = Collections.synchronizedList(mutableListOf<String>())
    private val overrides = mutableMapOf<String, MockResponse>()

    private fun json(body: String, code: Int = 200) = MockResponse.Builder().code(code).body(body).build()

    private fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                paths += path
                overrides[path]?.let { return it }
                return when (path) {
                    "/health" -> json("""{"ok": true}""")
                    "/templates" -> json("""{"rev": 0, "templates": []}""")
                    "/exercises" -> json(
                        """{"count": 2, "exercises": [
                            {"name": "Pull-Up", "type": "strength", "fields": ["bodyweight", "extraWeight", "reps"]},
                            {"name": "Air Squat", "type": "strength", "fields": null}]}""",
                    )
                    "/workouts" -> json(
                        ApiClient.responseJson.encodeToString(
                            WorkoutsDto.serializer(),
                            WorkoutsDto(listOf(TestData.summary(pyramid, "other-app"))),
                        ),
                    )
                    "/data" -> json(ApiClient.responseJson.encodeToString(DataDto.serializer(), DataDto(pyramid)))
                    "/bodyweight" -> json("""{"bodyweight": 73.5, "date": "2026-12-10"}""")
                    else -> json("""{"error": "Not found"}""", 404)
                }
            }
        }
        server.start()
        val url = server.url("/").toString().trimEnd('/')
        settings = SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "s.preferences_pb") })
        engine = SyncEngine(
            ApiClient({ url }), db, ExerciseRepo(db, clock), HistoryRepo(db), TemplateRepo(db, clock), settings,
            ExerciseRenames(db, SessionRepo(db, clock), settings), clock,
        )
    }

    @After fun stop() {
        server.close()
        db.close()
        scope.cancel()
    }

    private suspend fun meta(key: String) = db.syncMeta().get(key)

    @Test fun `first sync pulls library, history and body weight`() = runTest {
        start()
        assertEquals(SyncResult.Ok, engine.run())
        assertEquals(listOf("/health", "/templates", "/exercises", "/workouts", "/data", "/bodyweight"), paths)
        assertEquals(2, db.exercises().count())
        assertEquals(pyramid, db.workouts().entries(WorkoutEntity.importedKey(pyramid.first().start)).map { it.toEntry() })
        assertEquals(SettingsStore.Bodyweight(73.5, LocalDate.of(2026, 12, 10)), settings.currentBodyweight())
        assertEquals(clock.now.toString(), meta(MetaKeys.LAST_SYNC_AT))
        assertEquals("ok", meta(MetaKeys.LAST_SYNC_RESULT))
    }

    @Test fun `recent pulls are not repeated, unless asked`() = runTest {
        start()
        engine.run()
        paths.clear()

        clock.now += 30 * 60_000L
        engine.run()
        assertEquals(listOf("/health", "/templates", "/bodyweight"), paths)

        // "Sync now" also fetches the library again: the user may have edited it on the web page.
        paths.clear()
        engine.run(forceHistory = true)
        assertEquals(listOf("/health", "/templates", "/exercises", "/workouts", "/data", "/bodyweight"), paths)

        paths.clear()
        clock.now += 25 * 60 * 60_000L
        engine.run()
        assertEquals(listOf("/health", "/templates", "/exercises", "/workouts", "/data", "/bodyweight"), paths)
    }

    @Test fun `the library and the history are fetched again after the app starts, even when recent`() = runTest {
        start()
        engine.run()
        clock.now += 30 * 60_000L
        // A new process: a new engine on the same database.
        val url = server.url("/").toString().trimEnd('/')
        val again = SyncEngine(ApiClient({ url }), db, ExerciseRepo(db, clock), HistoryRepo(db), TemplateRepo(db, clock), settings, ExerciseRenames(db, SessionRepo(db, clock), settings), clock)
        paths.clear()
        again.run()
        assertEquals(listOf("/health", "/templates", "/exercises", "/workouts", "/data", "/bodyweight"), paths)
        paths.clear()
        again.run()
        assertEquals(listOf("/health", "/templates", "/bodyweight"), paths)
    }

    @Test fun `history uses the full list and all entries`() = runTest {
        start()
        engine.run()
        val requests = (1..server.requestCount).map { server.takeRequest().target }
        assertTrue(requests.toString(), "/workouts?limit=100000" in requests)
        assertTrue(requests.toString(), "/data?all=true" in requests)
        assertFalse("never refresh", requests.any { it.contains("refresh") })
    }

    @Test fun `a workout missing in the list is deleted only when the list is whole`() = runTest {
        val gone = TestData.workout("Deleted on the server", 1_000)
        fun list(total: Int?) = json(
            ApiClient.responseJson.encodeToString(WorkoutsDto.serializer(), WorkoutsDto(listOf(TestData.summary(pyramid, "other-app")), total)),
        )
        start()
        HistoryRepo(db).applyServerHistory(listOf(TestData.summary(gone, "import", "c1")), gone, complete = true)
        suspend fun kept() = db.workouts().get("c1") != null
        assertTrue(kept())

        overrides["/workouts"] = list(total = 2)
        assertEquals(SyncResult.Ok, engine.run(forceHistory = true))
        assertTrue("the server has more than it sent", kept())

        overrides["/workouts"] = list(total = 1)
        assertEquals(SyncResult.Ok, engine.run(forceHistory = true))
        assertFalse(kept())
    }

    @Test fun `an older server's list is whole only below its limit of 1000`() {
        val one = TestData.summary(pyramid, "app")
        assertTrue(WorkoutsDto(List(999) { one }).complete)
        assertFalse(WorkoutsDto(List(1000) { one }).complete)
        assertTrue(WorkoutsDto(List(1000) { one }, total = 1000).complete)
        assertTrue(WorkoutsDto(List(2500) { one }, total = 2500).complete)
        assertFalse(WorkoutsDto(List(1000) { one }, total = 1001).complete)
    }

    @Test fun `unreachable server is offline and keeps the last sync time`() = runTest {
        start()
        engine.run()
        val at = meta(MetaKeys.LAST_SYNC_AT)
        server.close()
        clock.now += 60_000
        assertEquals(SyncResult.Offline, engine.run())
        assertEquals(at, meta(MetaKeys.LAST_SYNC_AT))
        assertEquals("offline", meta(MetaKeys.LAST_SYNC_RESULT))
        assertEquals(1, db.workouts().bySource(WorkoutSource.External).size)
    }

    @Test fun `a failing step is reported but the others still run`() = runTest {
        overrides["/exercises"] = json("", 500)
        start()
        val r = engine.run()
        assertEquals(SyncResult.Failed("HTTP 500", retryable = true), r)
        assertEquals(0, db.exercises().count())
        assertEquals(1, db.workouts().bySource(WorkoutSource.External).size)
        assertEquals(SettingsStore.Bodyweight(73.5, LocalDate.of(2026, 12, 10)), settings.currentBodyweight())
        assertEquals(null, meta(MetaKeys.LAST_SYNC_AT))
        assertEquals("error:HTTP 500", meta(MetaKeys.LAST_SYNC_RESULT))
        assertEquals(SyncResult.Failed("HTTP 500", retryable = false), SyncResult.decode(meta(MetaKeys.LAST_SYNC_RESULT)))
    }

    @Test fun `an older server body weight does not replace the user's`() = runTest {
        start()
        settings.setBodyweight(70.0, LocalDate.of(2026, 12, 11))
        engine.run()
        assertEquals(SettingsStore.Bodyweight(70.0, LocalDate.of(2026, 12, 11)), settings.currentBodyweight())
    }

    @Test fun `a wrong server address is an error, not offline`() = runTest {
        overrides["/health"] = json("""{"error": "Not found"}""", 404)
        start()
        assertEquals(SyncResult.Failed("HTTP 404: Not found", retryable = false), engine.run())
        assertEquals(listOf("/health"), paths)
    }

    @Test fun `an exercise with a new name on the server is renamed here`() = runTest {
        start()
        settings.setRestFor("Chins", 60)
        overrides["/exercises"] = json("""{"count": 1, "exercises": [{"name": "Pull-Up", "aliases": ["Pull"], "former_names": ["Chins"]}]}""")
        assertEquals(SyncResult.Ok, engine.run())
        assertEquals(mapOf("Pull-Up" to 60), settings.restByExercise.first())
        assertEquals(listOf("Pull", "Chins"), db.exercises().get("Pull-Up")!!.aliases)
    }
}
