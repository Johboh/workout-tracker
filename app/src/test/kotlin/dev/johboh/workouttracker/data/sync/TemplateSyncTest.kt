package dev.johboh.workouttracker.data.sync

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.db.MetaKeys
import dev.johboh.workouttracker.data.db.OutboxKind
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.repo.ExerciseRenames
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.data.repo.HistoryRepo
import dev.johboh.workouttracker.data.repo.SessionRepo
import dev.johboh.workouttracker.data.repo.TemplateRepo
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import java.io.File
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.long
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Template sync against a fake server that behaves like the real one: revisions, base_rev conflicts,
 * tombstones, and since_rev pulls.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class TemplateSyncTest {
    @get:Rule val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val db = TestData.memDb()
    private val clock = TestData.FakeClock()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val repo = TemplateRepo(db, clock)
    private lateinit var engine: SyncEngine

    /** The fake server's templates: id → (rev, deleted, body). */
    private data class Stored(val rev: Long, val deleted: Boolean, val body: String?)
    private val stored = Collections.synchronizedMap(mutableMapOf<String, Stored>())
    private var rev = 0L
    private val requests = Collections.synchronizedList(mutableListOf<String>())
    private val putBodies = Collections.synchronizedList(mutableListOf<String>())
    /** Status to answer PUTs with instead of storing (e.g. 422). */
    @Volatile private var failPut: Int? = null

    private fun json(body: String, code: Int = 200) = MockResponse.Builder().code(code).body(body).build()

    private fun item(id: String, s: Stored): String =
        if (s.deleted) """{"id":"$id","rev":${s.rev},"deleted":true,"name":"x"}"""
        else s.body!!.removeSuffix("}") + ""","id":"$id","rev":${s.rev},"deleted":false}"""

    @org.junit.Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = synchronized(this@TemplateSyncTest) {
                val path = request.url.encodedPath
                requests += "${request.method} ${request.target}"
                when {
                    path == "/health" -> json("""{"ok": true}""")
                    path == "/templates" && request.method == "GET" -> {
                        val since = request.url.queryParameter("since_rev")?.toLong() ?: 0
                        val list = stored.filter { it.value.rev > since }.entries.sortedBy { it.value.rev }
                        json("""{"rev":$rev,"templates":[${list.joinToString(",") { item(it.key, it.value) }}]}""")
                    }
                    path.startsWith("/templates/") && request.method == "PUT" -> {
                        val id = path.removePrefix("/templates/")
                        val body = request.body!!.utf8()
                        putBodies += body
                        failPut?.let { return json("""{"error":"entry 0: bad"}""", it) }
                        val obj = DomainJson.template.parseToJsonElement(body).jsonObject
                        val baseRev = (obj["base_rev"] as? JsonPrimitive)?.long
                        val current = stored[id]
                        if (baseRev != null && current != null && current.rev != baseRev) {
                            return json("""{"error":"changed on the server since base_rev","current":{}}""", 409)
                        }
                        val clean = kotlinx.serialization.json.JsonObject(obj - "base_rev").toString()
                        stored[id] = Stored(++rev, false, clean)
                        json(item(id, stored[id]!!))
                    }
                    path.startsWith("/templates/") && request.method == "DELETE" -> {
                        val id = path.removePrefix("/templates/")
                        if (stored[id] == null) return json("""{"error":"no such template"}""", 404)
                        stored[id] = Stored(++rev, true, null)
                        json("""{"deleted":true,"id":"$id","rev":$rev}""")
                    }
                    path == "/bodyweight" -> json("""{"bodyweight": null}""")
                    path == "/exercises" -> json("""{"count":0,"exercises":[]}""")
                    path == "/workouts" -> json("""{"workouts":[]}""")
                    path == "/data" -> json("""{"entries":[]}""")
                    else -> json("""{"error":"Not found"}""", 404)
                }
            }
        }
        server.start()
        val url = server.url("/").toString().trimEnd('/')
        val settings = SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "s.preferences_pb") })
        engine = SyncEngine(ApiClient({ url }), db, ExerciseRepo(db, clock), HistoryRepo(db), repo, settings, ExerciseRenames(db, SessionRepo(db, clock), settings), clock)
    }

    @After fun stop() {
        server.close()
        db.close()
        scope.cancel()
    }

    private fun template(name: String, weight: Double = 60.0) = Template(
        name = name,
        blocks = listOf(TBlock(BlockType.Exercise, exercises = listOf(TExercise("Bench Press", sets = listOf(TSet(weight = weight, reps = 5)))))),
    )

    private fun serverPut(id: String, t: Template) {
        stored[id] = Stored(++rev, false, TemplateRepo.encode(t))
    }

    private fun puts() = requests.filter { it.startsWith("PUT") }

    @Test fun `a new template is pushed without base_rev, then with it`() = runTest {
        val id = repo.save(null, template("TEST A"))
        assertEquals(SyncResult.Ok, engine.run())
        assertEquals(listOf("PUT /templates/$id"), puts())
        assertFalse(putBodies[0].contains("base_rev"))
        val pushed = repo.entity(id)!!
        assertFalse(pushed.dirty)
        assertEquals(stored[id]!!.rev, pushed.serverRev)
        assertTrue(db.outbox().all().isEmpty())

        repo.save(id, template("TEST A", weight = 62.5))
        engine.run()
        assertTrue(putBodies[1], putBodies[1].contains("\"base_rev\":${pushed.serverRev}"))
        assertTrue(stored[id]!!.body!!.contains("62.5"))
    }

    @Test fun `a conflict is resolved by pushing again without base_rev`() = runTest {
        val id = repo.save(null, template("TEST B"))
        engine.run()
        // Changed on another phone meanwhile.
        serverPut(id, template("TEST B", weight = 100.0))
        repo.save(id, template("TEST B mine", weight = 70.0))
        assertEquals(SyncResult.Ok, engine.run())
        assertEquals(3, puts().size)
        assertFalse(putBodies.last().contains("base_rev"))
        assertTrue(stored[id]!!.body!!.contains("TEST B mine"))
        assertFalse(repo.entity(id)!!.dirty)
    }

    @Test fun `a refused template is blocked and does not stop the run`() = runTest {
        failPut = 422
        val id = repo.save(null, template("TEST C"))
        assertEquals(SyncResult.Ok, engine.run())
        val item = db.outbox().all().single()
        assertTrue(item.blocked)
        assertEquals("HTTP 422: entry 0: bad", item.lastError)
        assertTrue(repo.entity(id)!!.dirty)

        requests.clear()
        engine.run()
        assertTrue("blocked items are not retried", puts().isEmpty())
    }

    @Test fun `offline keeps the item for later`() = runTest {
        val id = repo.save(null, template("TEST D"))
        server.close()
        assertEquals(SyncResult.Offline, engine.run())
        assertEquals(OutboxKind.PutTemplate, db.outbox().all().single().kind)
        assertTrue(repo.entity(id)!!.dirty)
    }

    @Test fun `delete reaches the server and then the row goes`() = runTest {
        val id = repo.save(null, template("TEST E"))
        engine.run()
        repo.delete(id)
        assertNull(repo.get(id))
        assertEquals(listOf(OutboxKind.DeleteTemplate), db.outbox().all().map { it.kind })
        engine.run()
        assertTrue(stored[id]!!.deleted)
        assertNull(repo.entity(id))
        assertTrue(db.outbox().all().isEmpty())
    }

    @Test fun `deleting a template never uploaded needs no PUT, and 404 counts as done`() = runTest {
        val id = repo.save(null, template("TEST F"))
        repo.delete(id)
        engine.run()
        assertTrue(puts().isEmpty())
        assertNull(repo.entity(id))
    }

    @Test fun `pull adds new templates, applies tombstones and skips local changes`() = runTest {
        serverPut("a", template("TEST Other phone"))
        serverPut("b", template("TEST To be deleted"))
        engine.run()
        assertEquals(setOf("TEST Other phone", "TEST To be deleted"), repo.observeAllNames())
        assertEquals(rev.toString(), db.syncMeta().get(MetaKeys.TEMPLATES_REV))

        stored["b"] = Stored(++rev, true, null)
        // Edited here and on the server: the local edit is pushed, not overwritten.
        repo.save("a", template("TEST Mine"))
        requests.clear()
        engine.run()
        assertTrue(requests.toString(), requests.any { it.startsWith("GET /templates?since_rev=2") })
        assertEquals(setOf("TEST Mine"), repo.observeAllNames())
    }

    @Test fun `a push only clears dirty when nothing changed meanwhile`() = runTest {
        val id = repo.save(null, template("TEST G"))
        val sent = repo.entity(id)!!.version
        repo.save(id, template("TEST G2"))
        repo.pushed(id, 5, sent)
        assertTrue(repo.entity(id)!!.dirty)
        assertEquals(5L, repo.entity(id)!!.serverRev)
    }

    private suspend fun TemplateRepo.observeAllNames(): Set<String> =
        observeAll().first().map { it.template.name }.toSet()
}
