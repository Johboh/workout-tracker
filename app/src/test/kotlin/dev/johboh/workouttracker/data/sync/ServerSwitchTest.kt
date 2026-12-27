package dev.johboh.workouttracker.data.sync

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.db.EntryEntity
import dev.johboh.workouttracker.data.db.OutboxKind
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.DataDto
import dev.johboh.workouttracker.data.net.WorkoutDto
import dev.johboh.workouttracker.data.net.WorkoutsDto
import dev.johboh.workouttracker.data.repo.ExerciseRenames
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.data.repo.HistoryRepo
import dev.johboh.workouttracker.data.repo.SessionRepo
import dev.johboh.workouttracker.data.repo.TemplateRepo
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Entry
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
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A server connected later, or another one: nothing is lost, and nothing is there twice. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ServerSwitchTest {
    @get:Rule val tmp = TemporaryFolder()

    /** A server that keeps workouts and templates, as the real one does. */
    private class Fake(val id: String?) {
        val workouts = Collections.synchronizedMap(sortedMapOf<String, Pair<List<Entry>, JsonObject>>())
        val templates = Collections.synchronizedMap(sortedMapOf<String, JsonObject>())
        val exercises = Collections.synchronizedMap(sortedMapOf<String, JsonObject>())
        val puts = Collections.synchronizedList(mutableListOf<String>())
        val http = MockWebServer()
        val url get() = http.url("/").toString().trimEnd('/')

        private fun summary(key: String) = TestData.summary(workouts.getValue(key).first, workouts.getValue(key).second["source"]?.jsonPrimitive?.content ?: "app", key)
            .copy(templateId = workouts.getValue(key).second["template_id"]?.jsonPrimitive?.content)

        private fun answer(r: RecordedRequest): Pair<Int, String> {
            val path = r.url.encodedPath
            val key = path.substringAfterLast('/')
            val body = r.body?.utf8()?.takeIf { it.isNotEmpty() }?.let { ApiClient.responseJson.parseToJsonElement(it).jsonObject }
            if (r.method == "PUT") puts += path
            return when {
                path == "/health" -> 200 to if (id == null) """{"ok": true}""" else """{"ok": true, "id": "$id"}"""
                path == "/templates" -> 200 to """{"rev": 5, "templates": [${templates.entries.joinToString { (k, t) -> JsonObject(t + ("id" to kotlinx.serialization.json.JsonPrimitive(k)) + ("rev" to kotlinx.serialization.json.JsonPrimitive(5))).toString() }}]}"""
                path.startsWith("/templates/") -> 200.also { templates[key] = body!! } to """{"id": "$key", "rev": 5}"""
                path == "/exercises" -> 200 to """{"exercises": [{"name": "Bench Press", "type": "strength", "fields": ["weight", "reps"]}]}"""
                path.startsWith("/exercises/") -> 200.also { exercises[key] = body!! } to "{}"
                path == "/workouts" -> 200 to ApiClient.responseJson.encodeToString(WorkoutsDto.serializer(), WorkoutsDto(workouts.keys.map(::summary), workouts.size))
                path == "/data" -> 200 to ApiClient.responseJson.encodeToString(DataDto.serializer(), DataDto(workouts.values.flatMap { it.first }))
                path == "/bodyweight" -> 200 to "{}"
                path.startsWith("/workouts/") && r.method == "PUT" -> {
                    val es = DomainJson.entries.decodeFromJsonElement(ListSerializer(Entry.serializer()), body!!["entries"]!!.jsonArray)
                    if (workouts.any { (k, v) -> k != key && v.first.first().start == es.first().start }) return 409 to """{"error": "another workout already starts at this exact time"}"""
                    workouts[key] = es to body
                    201 to """{"saved": true, "created": true, "changed": true, "client_id": "$key", "start": ${es.first().start}}"""
                }
                path.startsWith("/workouts/") -> workouts.entries.firstOrNull { it.value.first.first().start == key.toLongOrNull() }?.let { (k, v) ->
                    200 to ApiClient.responseJson.encodeToString(WorkoutDto.serializer(), WorkoutDto(v.first.first().start, name = v.first.first().workout, source = summary(k).source, clientId = k, entries = v.first))
                } ?: (404 to "{}")
                else -> 404 to "{}"
            }
        }

        init {
            http.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = answer(request).let { (code, body) -> MockResponse.Builder().code(code).body(body).build() }
            }
            http.start()
        }
    }

    private val db = TestData.memDb()
    private val clock = TestData.FakeClock()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val exercises = ExerciseRepo(db, clock)
    private val templates = TemplateRepo(db, clock)
    private val servers = mutableListOf<Fake>()
    private var url = ""
    private lateinit var switch: ServerSwitch
    private lateinit var engine: SyncEngine

    @Before fun start() {
        val settings = SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "s.preferences_pb") })
        switch = ServerSwitch(db, clock) { url }
        engine = SyncEngine(
            ApiClient({ url }), db, exercises, HistoryRepo(db), templates, settings, ExerciseRenames(db, SessionRepo(db, clock), settings), clock,
            hasServer = { url.isNotEmpty() }, switch = switch,
        )
    }

    @After fun stop() {
        servers.forEach { it.http.close() }
        db.close()
        scope.cancel()
    }

    private fun fake(id: String?) = Fake(id).also { servers += it }

    /** As the settings do it, whatever they were told. */
    private suspend fun connect(s: Fake) {
        engine.changeServer { url = s.url }
        assertEquals(SyncResult.Ok, engine.run(forceHistory = true))
    }

    private suspend fun log(n: Int, source: WorkoutSource = WorkoutSource.App, name: String = "W$n", templateId: String? = null, reps: Int = 5): String {
        val key = "00000000-0000-4000-8000-%012d".format(n)
        val es = TestData.workout(name, T0 + n * DAY).map { it.copy(reps = reps) }
        val w = WorkoutEntity(key, source, key, es[0].start, es[0].end, name, null, SyncState.Queued, es.size, listOf("Bench Press"), null, templateId = templateId)
        db.workouts().put(w, es.mapIndexed { i, e -> EntryEntity.of(key, i, e) })
        db.outbox().enqueue(OutboxKind.PutWorkout, key, clock.now)
        return key
    }

    private suspend fun here() = db.workouts().all().map { it.name }.sorted()
    private fun Fake.names() = workouts.values.map { it.first.first().workout }.sorted()

    @Test fun `a server connected later gets everything, and both have all`() = runTest {
        log(1)
        log(2, WorkoutSource.External)
        val t = templates.save(null, Template("Legs", blocks = listOf(TBlock(BlockType.Exercise, exercises = listOf(TExercise("Sled Push", sets = listOf(TSet(reps = 5))))))))
        val own = exercises.create("Sled Push", listOf("weight", "distanceM"))
        assertEquals(SyncResult.Ok, engine.run())
        val s = fake("a")
        s.workouts["there"] = TestData.workout("Theirs", T0) to JsonObject(emptyMap())
        assertEquals(ServerSwitch.Found.Others(there = 1, here = 2), switch.look(s.url))
        connect(s)
        assertEquals(listOf("Theirs", "W1", "W2"), s.names())
        assertEquals(listOf("Theirs", "W1", "W2"), here())
        assertEquals("import", s.workouts.values.first { it.first[0].workout == "W2" }.second["source"]!!.jsonPrimitive.content)
        assertEquals(setOf(t), s.templates.keys)
        assertEquals("Sled Push", s.exercises.getValue(own)["name"]!!.jsonPrimitive.content)
        assertEquals(0, db.outbox().all().size)
        assertEquals("the same one again", ServerSwitch.Found.Fine, switch.look(s.url))
    }

    @Test fun `what an older server takes for the app's own stays imported here`() = runTest {
        val key = log(2, WorkoutSource.External)
        val s = fake(null)
        connect(s)
        s.workouts[key] = s.workouts.getValue(key).first to JsonObject(emptyMap())
        engine.run(forceHistory = true)
        assertEquals(WorkoutSource.External, db.workouts().get(key)!!.source)
    }

    @Test fun `another server never deletes what it never had`() = runTest {
        val a = fake("a")
        val b = fake("b")
        val t = templates.save(null, Template("Legs", blocks = listOf(TBlock(BlockType.Exercise, exercises = listOf(TExercise("Bench Press", sets = listOf(TSet(reps = 5))))))))
        log(1, templateId = t)
        log(2)
        connect(a)
        b.workouts["there"] = TestData.workout("Theirs", T0) to JsonObject(emptyMap())
        assertEquals(ServerSwitch.Found.Others(there = 1, here = 2), switch.look(b.url))
        log(3, templateId = t)
        connect(b)
        assertEquals(listOf("Theirs", "W1", "W2", "W3"), b.names())
        assertEquals(listOf("Theirs", "W1", "W2", "W3"), here())
        assertEquals("the template first", "/templates/$t", b.puts.first())
        fun update(name: String) = b.workouts.values.first { it.first[0].workout == name }.second["template_update"]?.jsonPrimitive?.content
        assertEquals("it has updated the template already", "none", update("W1"))
        assertNull("this one has not", update("W3"))
    }

    @Test fun `the same data at another address is the same server`() = runTest {
        val a = fake("a")
        val moved = fake("a")
        log(1)
        log(2)
        connect(a)
        moved.workouts.putAll(a.workouts)
        moved.workouts.remove(moved.workouts.keys.first())
        assertEquals(ServerSwitch.Found.Fine, switch.look(moved.url))
        connect(moved)
        assertEquals("deleted on the server, so here too", listOf("W2"), here())
        assertEquals(emptyList<String>(), moved.puts)
    }

    @Test fun `without ids, another address with the same workouts changes nothing`() = runTest {
        val a = fake(null)
        val moved = fake(null)
        log(1)
        templates.save(null, Template("Legs", blocks = listOf(TBlock(BlockType.Exercise, exercises = listOf(TExercise("Bench Press", sets = listOf(TSet(reps = 5))))))))
        connect(a)
        moved.workouts.putAll(a.workouts)
        moved.templates.putAll(a.templates)
        assertEquals(ServerSwitch.Found.Fine, switch.look(moved.url))
        connect(moved)
        assertEquals(emptyList<String>(), moved.puts)
    }

    @Test fun `an app from before this keeps what it has when it is moved`() = runTest {
        val a = fake(null)
        log(1)
        connect(a)
        db.syncMeta().delete(dev.johboh.workouttracker.data.db.MetaKeys.SERVER)
        val b = fake("b")
        b.workouts["there"] = TestData.workout("Theirs", T0) to JsonObject(emptyMap())
        connect(b)
        assertEquals(listOf("Theirs", "W1"), here())
        assertEquals(listOf("Theirs", "W1"), b.names())
    }

    @Test fun `leaving the server and coming back sends only what is new`() = runTest {
        val a = fake("a")
        log(1)
        connect(a)
        a.puts.clear()
        engine.changeServer { url = "" }
        log(2)
        assertEquals(ServerSwitch.Found.Fine, switch.look(a.url))
        connect(a)
        assertEquals(1, a.puts.size)
        assertEquals(listOf("W1", "W2"), a.names())
    }

    @Test fun `a workout both have is not there twice`() = runTest {
        val s = fake("a")
        val same = log(1)
        val changed = log(2, reps = 8)
        s.workouts["there-1"] = TestData.workout("W1", T0 + DAY) to JsonObject(emptyMap())
        s.workouts["there-2"] = TestData.workout("W2", T0 + 2 * DAY) to JsonObject(emptyMap())
        connect(s)
        assertNull(db.workouts().get(same))
        assertEquals(SyncState.Uploaded, db.workouts().get("there-1")!!.syncState)
        assertEquals("with other sets it is kept, next to it", listOf("W1", "W2", "W2"), s.names())
        assertEquals(T0 + 2 * DAY + 1, db.workouts().get(changed)!!.start)
        assertEquals(listOf("W1", "W2", "W2"), here())
    }

    @Test fun `an address without a server is not used`() = runTest {
        val s = MockWebServer().apply { dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse.Builder().code(404).build() }; start() }
        val at = s.url("/").toString().trimEnd('/')
        assertTrue(switch.look(at) is ServerSwitch.Found.Unusable)
        s.close()
        assertTrue((switch.look(at) as ServerSwitch.Found.Unusable).message.startsWith("No server answers"))
    }

    private companion object {
        const val T0 = 1_790_000_000_000
        const val DAY = 86_400_000L
    }
}
