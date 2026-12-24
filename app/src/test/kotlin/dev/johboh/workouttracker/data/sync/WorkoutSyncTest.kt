package dev.johboh.workouttracker.data.sync

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.db.OutboxKind
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.repo.ExerciseRenames
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.data.repo.HistoryRepo
import dev.johboh.workouttracker.data.repo.SessionRepo
import dev.johboh.workouttracker.data.repo.TemplateRepo
import dev.johboh.workouttracker.data.repo.WorkoutSaver
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.format.FinishInfo
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.template.TemplateUpdate
import java.io.File
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Workout uploads against a fake server that answers like the real one. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WorkoutSyncTest {
    @get:Rule val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val db = TestData.memDb()
    private val clock = TestData.FakeClock()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var engine: SyncEngine
    @Volatile private var url = "http://127.0.0.1:1"

    /** client_id → entries as stored. */
    private val stored = Collections.synchronizedMap(mutableMapOf<String, List<Entry>>())
    private val requests = Collections.synchronizedList(mutableListOf<String>())
    /** Starts another workout already has (409 on PUT). */
    private val taken = Collections.synchronizedSet(mutableSetOf<Long>())
    /** Answer the next PUT with this status after storing it: a response lost on the way. */
    @Volatile private var loseNextResponse = false
    @Volatile private var refuse: Int? = null
    /** client_id → the PUT body's template_id and template_update (null when left out). */
    private val carryOver = Collections.synchronizedMap(mutableMapOf<String, Pair<String?, String?>>())
    /** The server's copy of the template a workout updated (carry-over), as JSON; rev 7 once set. */
    @Volatile private var carried: String? = null
    @Volatile private var undoable = true
    /** client_id → the PUT body's layout (null when left out). */
    private val layouts = Collections.synchronizedMap(mutableMapOf<String, String?>())
    /** Refuse any PUT that has a layout (422), as for a layout the server finds not valid. */
    @Volatile private var refuseLayout = false

    private fun json(body: String, code: Int = 200) = MockResponse.Builder().code(code).body(body).build()

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = synchronized(this@WorkoutSyncTest) {
                val path = request.url.encodedPath
                requests += "${request.method} $path"
                when {
                    path == "/health" -> json("""{"ok": true}""")
                    path.startsWith("/workouts/") && request.method == "PUT" -> {
                        refuse?.let { return json("""{"error":"entry 0: bad"}""", it) }
                        val id = path.removePrefix("/workouts/")
                        val root = DomainJson.entries.parseToJsonElement(request.body!!.utf8()).jsonObject
                        val entries = DomainJson.entries.decodeFromJsonElement(ListSerializer(Entry.serializer()), root["entries"]!!.jsonArray)
                        val templateId = root["template_id"]?.jsonPrimitive?.content
                        val update = root["template_update"]?.jsonPrimitive?.content
                        carryOver[id] = templateId to update
                        layouts[id] = root["layout"]?.toString()
                        if (refuseLayout && root["layout"] != null) return json("""{"error":"layout: block 0 is not valid"}""", 422)
                        val start = entries.first().start
                        if (start in taken) return json("""{"error":"another workout already starts at this exact time","source":"other-app"}""", 409)
                        val before = stored.put(id, entries)
                        if (loseNextResponse) {
                            loseNextResponse = false
                            return json("""{"error":"gateway timeout"}""", 504)
                        }
                        val created = before == null
                        // Carry-over, as the server does it: the template takes the sets as logged.
                        val template = if (templateId == null || update == "none") "null" else {
                            val w = entries.first().weight
                            carried = """{"id":"$templateId","rev":7,"name":"TEST A","blocks":[{"type":"exercise","exercises":[{"exercise":"Bench Press","sets":[{"weight":$w,"reps":5}]}]}],"fixed":false,"last_done":"2026-12-11T10:00:00+01:00","can_undo":true}"""
                            """{"id":"$templateId","updated":true,"rev":7,"mode":"${update ?: "values"}"}"""
                        }
                        json("""{"saved":true,"created":$created,"changed":${before != entries},"client_id":"$id","start":$start,"template":$template}""", if (created) 201 else 200)
                    }
                    path.startsWith("/workouts/") && request.method == "DELETE" -> {
                        val id = path.removePrefix("/workouts/")
                        if (stored.remove(id) == null) json("""{"error":"no such workout"}""", 404)
                        else json("""{"deleted":true,"client_id":"$id","start":1}""")
                    }
                    path == "/templates" -> {
                        val since = request.url.queryParameter("since_rev")?.toLong() ?: 0
                        val t = carried
                        if (t != null && since < 7) json("""{"rev":7,"templates":[$t]}""") else json("""{"rev":${if (t != null) 7 else 0},"templates":[]}""")
                    }
                    path.startsWith("/templates/") && request.method == "PUT" ->
                        json("""{"id":"${path.removePrefix("/templates/")}","rev":1,"name":"TEST A","blocks":[]}""")
                    path.endsWith("/undo") && request.method == "POST" ->
                        if (undoable) { undoable = false; json("""{"id":"t","rev":8,"name":"TEST A","blocks":[]}""") }
                        else json("""{"error":"nothing to undo"}""", 409)
                    path == "/bodyweight" -> json("""{"bodyweight": null}""")
                    path == "/exercises" -> json("""{"count":0,"exercises":[]}""")
                    path == "/workouts" -> json("""{"workouts":[]}""")
                    path == "/data" -> json("""{"entries":[]}""")
                    else -> json("""{"error":"Not found"}""", 404)
                }
            }
        }
        server.start()
        val settings = SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "s.preferences_pb") })
        engine = SyncEngine(ApiClient({ url }), db, ExerciseRepo(db, clock), HistoryRepo(db), TemplateRepo(db, clock), settings, ExerciseRenames(db, SessionRepo(db, clock), settings), clock)
    }

    private fun online() { url = server.url("/").toString().trimEnd('/') }

    @After fun stop() {
        server.close()
        db.close()
        scope.cancel()
    }

    private val t0 = clock.now - 3_600_000

    /** Finishes a workout of one Bench Press set; returns its client_id. */
    private suspend fun finish(
        id: String = "client-1",
        templateId: String? = null,
        update: TemplateUpdate? = null,
        weight: Double = 60.0,
    ): String {
        val sessions = SessionRepo(db, clock)
        val empty = SessionFactory.empty(id, "TEST", t0, 72.0).copy(templateId = templateId)
        val s = SessionOps.addExerciseBlock(empty, ExerciseRef("Bench Press", ExerciseKind.WeightReps.fields), listOf(SetValues(weight = weight, reps = 5)))
        sessions.start(s)
        sessions.update { SessionOps.tick(it, s.blocks.first().exercises.first().sets.first().id, t0 + 60_000) }
        WorkoutSaver(db, sessions, clock).finish(FinishInfo("TEST", t0, clock.now), update)
        return id
    }

    private fun puts() = requests.filter { it.startsWith("PUT") }

    @Test fun `finished offline, uploaded once when the server is back`() = runTest {
        val id = finish()
        assertEquals(SyncResult.Offline, engine.run())
        assertEquals(SyncState.Queued, db.workouts().get(id)!!.syncState)

        online()
        assertEquals(SyncResult.Ok, engine.run())
        assertEquals(SyncResult.Ok, engine.run())
        assertEquals(listOf("PUT /workouts/$id"), puts())
        assertEquals(SyncState.Uploaded, db.workouts().get(id)!!.syncState)
        assertEquals(db.workouts().entries(id).map { it.toEntry() }, stored[id])
        assertTrue(db.outbox().all().isEmpty())
    }

    @Test fun `a lost response is retried and the retry is harmless`() = runTest {
        online()
        val id = finish()
        loseNextResponse = true
        assertTrue(engine.run() is SyncResult.Failed)
        assertEquals(1, db.outbox().all().size)
        assertEquals(SyncResult.Ok, engine.run())
        assertEquals(2, puts().size)
        assertEquals(1, stored.size)
        assertEquals(SyncState.Uploaded, db.workouts().get(id)!!.syncState)
    }

    @Test fun `a refused workout is kept, blocked and not retried`() = runTest {
        online()
        val id = finish()
        refuse = 422
        assertEquals(SyncResult.Ok, engine.run())
        val item = db.outbox().all().single()
        assertTrue(item.blocked)
        assertTrue(item.lastError!!.endsWith("entry 0: bad"))
        assertEquals(SyncState.Failed, db.workouts().get(id)!!.syncState)
        engine.run()
        assertEquals(1, puts().size)
    }

    @Test fun `a clash on the exact start moves it 1 ms later, here and there`() = runTest {
        online()
        val id = finish()
        taken += t0
        assertEquals(SyncResult.Ok, engine.run())
        assertEquals(t0 + 1, db.workouts().get(id)!!.start)
        assertTrue(db.workouts().entries(id).all { it.start == t0 + 1 })
        assertEquals(t0 + 1, stored[id]!!.first().start)
        assertEquals(SyncState.Uploaded, db.workouts().get(id)!!.syncState)
    }

    @Test fun `a delete of a workout the server does not have is done`() = runTest {
        online()
        db.outbox().enqueue(OutboxKind.DeleteWorkout, "gone", clock.now)
        assertEquals(SyncResult.Ok, engine.run())
        assertTrue(db.outbox().all().isEmpty())
        assertEquals(listOf("DELETE /workouts/gone"), requests.filter { it.startsWith("DELETE") })
    }

    @Test fun `an ad-hoc workout says nothing about templates`() = runTest {
        online()
        val id = finish()
        assertEquals(SyncResult.Ok, engine.run())
        assertEquals(null to null, carryOver[id])
        assertEquals(null, db.workouts().get(id)!!.templateId)
    }

    @Test fun `a workout from a template names it, and the carried-over template arrives in the same run`() = runTest {
        online()
        val templates = TemplateRepo(db, clock)
        val tid = templates.save(null, Template("TEST A", blocks = listOf(TBlock(BlockType.Exercise, exercises = listOf(TExercise("Bench Press", sets = listOf(TSet(weight = 50.0, reps = 5))))))))
        assertEquals(SyncResult.Ok, engine.run())
        val id = finish(templateId = tid, weight = 55.0)
        assertEquals(SyncResult.Ok, engine.run())
        // "values" is the server's default, so it is left out.
        assertEquals(tid to null, carryOver[id])
        // The app never PUTs the template after a workout: the server did the update.
        assertEquals(1, puts().count { it == "PUT /templates/$tid" })
        val t = templates.get(tid)!!.template
        assertEquals(55.0, t.blocks.single().exercises.single().sets.single().weight)
        assertTrue(t.canUndo)
        assertEquals("2026-12-11T10:00:00+01:00", t.lastDone)
    }

    @Test fun `the answer to the question is sent, and an edit keeps it`() = runTest {
        online()
        val id = finish(templateId = "tid", update = TemplateUpdate.Structure)
        assertEquals(SyncResult.Ok, engine.run())
        assertEquals("tid" to "structure", carryOver[id])
        assertEquals("structure", db.workouts().get(id)!!.templateUpdate)

        // Edit and save again: same template, same choice, uploaded again.
        val sessions = SessionRepo(db, clock)
        val starter = dev.johboh.workouttracker.data.repo.SessionStarter(sessions, TemplateRepo(db, clock), ExerciseRepo(db, clock), HistoryRepo(db), SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "s2.preferences_pb") }), clock)
        starter.edit(id)
        WorkoutSaver(db, sessions, clock).finish(FinishInfo("TEST edited", t0, clock.now))
        carryOver.clear()
        assertEquals(SyncResult.Ok, engine.run())
        assertEquals("tid" to "structure", carryOver[id])
    }

    /** Finishes a workout from template [tid]: Bench Press with one set done, one planned and skipped, one added and left undone. */
    private suspend fun finishSkipping(tid: String, id: String = "client-1"): String {
        val sessions = SessionRepo(db, clock)
        val empty = SessionFactory.empty(id, "TEST", t0, 72.0).copy(templateId = tid)
        val one = SessionOps.addExerciseBlock(empty, ExerciseRef("Bench Press", ExerciseKind.WeightReps.fields), listOf(SetValues(weight = 60.0, reps = 5), SetValues(weight = 60.0, reps = 5)))
        // As if both came from the template.
        val planned = one.copy(blocks = one.blocks.map { b -> b.copy(exercises = b.exercises.map { e -> e.copy(sets = e.sets.map { it.copy(added = false) }) }) })
        val s = SessionOps.addSet(planned, planned.blocks.first().exercises.first().id)
        sessions.start(s)
        sessions.update { SessionOps.tick(it, s.blocks.first().exercises.first().sets.first().id, t0 + 60_000) }
        WorkoutSaver(db, sessions, clock).finish(FinishInfo("TEST", t0, clock.now))
        return id
    }

    @Test fun `a workout from a template sends its layout, skipped sets in, added ones out, and says the template was updated`() = runTest {
        online()
        val id = finishSkipping("tid")
        assertEquals(null, engine.carryOver(id).first())
        assertEquals(SyncResult.Ok, engine.run())
        assertEquals(
            """[{"type":"exercise","exercises":[{"exercise":"Bench Press","sets":[{"weight":60,"reps":5,"done":true},{"weight":60,"reps":5,"done":false}]}]}]""",
            layouts[id],
        )
        assertEquals(1, stored[id]!!.size)
        val t = engine.carryOver(id).first()!!
        assertTrue(t.updated)
        assertEquals("tid", t.id)
        // Without a template there is no layout.
        finish(id = "client-2")
        engine.run()
        assertEquals(null, layouts["client-2"])
    }

    @Test fun `a layout the server refuses never keeps the workout from it`() = runTest {
        online()
        refuseLayout = true
        val id = finishSkipping("tid")
        assertEquals(SyncResult.Ok, engine.run())
        assertEquals(listOf("PUT /workouts/$id", "PUT /workouts/$id"), puts())
        assertEquals(null, layouts[id])
        assertEquals(SyncState.Uploaded, db.workouts().get(id)!!.syncState)
    }

    @Test fun `undo takes back the last carry-over, once`() = runTest {
        online()
        assertEquals(SyncEngine.UndoResult.Undone, engine.undoTemplate("t"))
        assertEquals(SyncEngine.UndoResult.Nothing, engine.undoTemplate("t"))
        url = "http://127.0.0.1:1"
        assertEquals(SyncEngine.UndoResult.Offline, engine.undoTemplate("t"))
    }
}

