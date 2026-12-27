package dev.johboh.workouttracker.data.transfer

import android.app.Application
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.db.MetaKeys
import dev.johboh.workouttracker.data.db.SyncMetaEntity
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.data.repo.HistoryRepo
import dev.johboh.workouttracker.data.sync.SyncResult
import java.util.Base64
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** With a server: it does the imports. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class TransferRepoTest {
    private val db = TestData.memDb()
    private val history = HistoryRepo(db)
    private val server = MockWebServer()
    private var synced: SyncResult = SyncResult.Ok
    private var waiting = 0
    private val calls = mutableListOf<String>()
    private lateinit var repo: TransferRepo

    @Before fun start() {
        server.start()
        val url = server.url("/").toString().trimEnd('/')
        repo = TransferRepo(ApiClient({ url }), sync = { all -> calls += if (all) "sync all" else "sync"; synced }, waiting = { waiting }, phone = PhoneTransfer(db, ExerciseRepo(db, TestData.FakeClock()), TestData.FakeClock()), pulled = { history.pulled() }, hasServer = { true })
    }

    @After fun stop() {
        server.close()
        db.close()
    }

    private fun answer(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    private fun <T> Transferred<T>.ok(): T = (this as? Transferred.Ok)?.value ?: error("$this")
    private fun Transferred<*>.failed(): String = (this as Transferred.Failed).message
    private fun sent(): JsonObject = ApiClient.responseJson.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject

    private val file = ImportFile("log.csv", "workout,start\r\nÖvre,1\r\n".toByteArray())

    @Test fun `an export is made here, of what the server has too`() = runTest {
        synced = SyncResult.Offline
        assertEquals("the workouts were never here", TransferRepo.OFFLINE, repo.export(null, null, false).failed())
        val e = TestData.workout("Legs", 1_790_000_000_000)
        history.applyServerHistory(listOf(TestData.summary(e, "app", "c1")), e, complete = true)
        db.syncMeta().put(SyncMetaEntity(MetaKeys.LAST_HISTORY_SYNC, "1"))
        assertTrue("\r\nLegs,1790000000000," in repo.export(null, null, false).ok().decodeToString())
        assertEquals("what changed on the web page comes first", listOf("sync all", "sync all"), calls)
        assertEquals(0, server.requestCount)
    }

    @Test fun `offline, nothing is asked of the server`() = runTest {
        synced = SyncResult.Offline
        assertEquals(TransferRepo.OFFLINE, repo.preview(file).failed())
        assertEquals(TransferRepo.OFFLINE, repo.import(file, emptyMap(), false).failed())
        assertEquals(TransferRepo.OFFLINE, repo.undo(1).failed())
        assertEquals(0, server.requestCount)
    }

    @Test fun `no import and no undo while a workout here is not on the server`() = runTest {
        waiting = 1
        assertTrue(repo.preview(file).failed().startsWith("A workout changed on this phone is not on the server yet."))
        waiting = 3
        assertTrue(repo.import(file, emptyMap(), false).failed().startsWith("3 workouts changed on this phone are not on the server yet."))
        assertTrue(repo.undo(1).failed().startsWith("3 workouts"))
        assertEquals(0, server.requestCount)
    }

    @Test fun `the preview sends the file whole and reads the plan`() = runTest {
        answer(
            """{"filename": "log.csv", "workouts": 3, "sets": 9, "from": "2026-12-01T06:00:00+01:00", "to": null,
                "counts": {"new": 1, "new_sets": 3, "same": 1, "different": 0, "overlap": 1, "unreadable": 0, "unreadable_lines": 0},
                "new": [{"start": 1000, "start_iso": "x", "name": "A", "sets": 3}], "different": [],
                "overlap": [{"start": 2000, "start_iso": "x", "name": "B", "sets": 3, "other": {"start": 2001, "start_iso": "x", "name": "C"}}],
                "unreadable": [], "notes": ["n"], "matched": [{"name": "squat", "to": "Squat"}],
                "unknown": [
                  {"name": "X", "sets": 1, "workouts": 1, "fields": ["reps"], "suggestions": ["Squat"], "can_create": true, "only_in_overlapping": false, "default": {"to": "Squat"}},
                  {"name": "Y", "sets": 1, "workouts": 1, "fields": [], "suggestions": [], "can_create": true, "only_in_overlapping": true, "default": {"create": true}},
                  {"name": "Z", "sets": 1, "workouts": 1, "fields": [], "suggestions": [], "can_create": false, "only_in_overlapping": false, "default": {"skip": true}}]}""",
        )
        val p = repo.preview(file).ok()
        assertEquals(listOf(ExerciseChoice.As("Squat"), ExerciseChoice.Create, ExerciseChoice.LeaveOut), p.unknown.map { it.default.choice() })
        assertEquals("C", p.overlap.single().other!!.name)
        assertEquals(3, p.counts.newSets)
        val body = sent()
        assertEquals("log.csv", body["filename"]!!.jsonPrimitive.content)
        assertEquals("workout,start\r\nÖvre,1\r\n", String(Base64.getDecoder().decode(body["file"]!!.jsonPrimitive.content)))
        assertEquals("the server refuses keys it does not know", setOf("file", "filename"), body.keys)
    }

    @Test fun `the import sends every choice`() = runTest {
        answer("""{"id": 7, "workouts": 2, "sets": 6, "skipped_sets": 1, "created_exercises": ["Y"], "from": "x", "to": "x", "same": 0, "different": 0, "unreadable": 0, "overlap_left_out": 0}""")
        val d = repo.import(file, mapOf("X" to ExerciseChoice.As("Squat"), "Y" to ExerciseChoice.Create, "Z" to ExerciseChoice.LeaveOut), overlapping = true).ok()
        assertEquals(ImportDoneDto(7, 2, 6, 1, listOf("Y")), d)
        val body = sent()
        assertEquals("""{"X":{"to":"Squat"},"Y":{"create":true},"Z":{"skip":true}}""", body["exercises"].toString())
        assertEquals("true", body["overlapping"].toString())
        assertEquals(setOf("file", "filename", "exercises", "overlapping"), body.keys)
    }

    @Test fun `the server's words are shown as they are`() = runTest {
        answer("""{"error": "The file is empty."}""", 422)
        assertEquals("The file is empty.", repo.preview(file).failed())
        answer("""{"error": "that import is already undone"}""", 409)
        assertEquals("that import is already undone", repo.undo(3).failed())
        server.takeRequest()
        assertEquals("/imports/3/undo", server.takeRequest().target)
    }

    @Test fun `an import without an answer may have been done, and says so`() = runTest {
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        assertEquals(TransferRepo.LOST, repo.import(file, emptyMap(), false).failed())
        assertEquals("sent once", 1, server.requestCount)
    }

    @Test fun `earlier imports`() = runTest {
        answer("""{"imports": [{"id": 2, "filename": null, "created_at": "2026-12-23T14:00:00+01:00", "undone_at": null, "left": 3, "workouts": 4, "sets": 9, "created_exercises": []},
            {"id": 1, "filename": "a.csv", "created_at": "2026-12-22T14:00:00+01:00", "undone_at": "2026-12-22T15:00:00+01:00", "left": 0, "workouts": 1}]}""")
        val list = repo.imports().ok()
        assertEquals(listOf(2L, 1L), list.map { it.id })
        assertEquals(3, list[0].left)
    }
}
