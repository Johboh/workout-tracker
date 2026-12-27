package dev.johboh.workouttracker.data.library

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.db.EntryEntity
import dev.johboh.workouttracker.data.db.ExerciseEntity
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.data.repo.ExerciseRenames
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.data.repo.SessionRepo
import dev.johboh.workouttracker.data.settings.SettingsStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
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
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LocalLibraryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val gitHub = MockWebServer()
    private val files = HashMap<String, ByteArray>()
    private val db = TestData.memDb()
    private val clock = TestData.FakeClock()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val repo = ExerciseRepo(db, clock)
    private var server = false
    private lateinit var renames: ExerciseRenames
    private lateinit var dir: File

    @Before fun start() {
        gitHub.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                files[request.url.encodedPath.removePrefix("/")]?.let { MockResponse.Builder().code(200).body(Buffer().write(it)).build() }
                    ?: MockResponse.Builder().code(404).build()
        }
        gitHub.start()
        dir = File(tmp.root, "exercises")
        renames = ExerciseRenames(db, SessionRepo(db, clock), SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "s.preferences_pb") }))
    }

    @After fun stop() {
        gitHub.close()
        db.close()
        scope.cancel()
    }

    private fun exercise(id: String, name: String, more: LibraryExercise.() -> LibraryExercise = { this }) = LibraryExercise(
        id = id, name = name, type = "strength", equipment = "barbell", primaryMuscles = listOf("Pecs"), fields = listOf("weight", "reps"),
    ).more()

    /** Enough of them to be a whole file, with [own] first. */
    private fun file(version: Long, vararg own: LibraryExercise) =
        LibraryFile(1, version, mapOf("Chest" to listOf("Pecs"), "Back" to listOf("Lats")), own.toList() + (own.size until 300).map { exercise("x$it", "Exercise $it") })

    private fun json(f: LibraryFile) = ApiClient.responseJson.encodeToString(LibraryFile.serializer(), f).toByteArray()

    private fun publish(f: LibraryFile, version: Long = f.version, sha: String? = null, format: Int = 1) {
        val packed = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(json(f)) } }.toByteArray()
        val sum = sha ?: MessageDigest.getInstance("SHA-256").digest(packed).joinToString("") { "%02x".format(it) }
        files["exercises.json.gz"] = packed
        files["latest-1.json"] = """{"format":$format,"version":$version,"file":"exercises.json.gz","count":${f.exercises.size},"bytes":${packed.size},"sha256":"$sum"}""".toByteArray()
    }

    private fun library(builtIn: LibraryFile, address: String = gitHub.url("/").toString().trimEnd('/')) =
        LocalLibrary({ json(builtIn).inputStream() }, builtIn.version, dir, db, repo, renames, { server }, clock, address)

    private suspend fun log(name: String, vararg exercises: String) {
        val es = exercises.flatMap { TestData.workout(name, clock.now, sets = 1, exercise = it) }
        clock.now += 10_000_000
        db.workouts().put(
            WorkoutEntity(name, WorkoutSource.App, name, es.first().start, es.first().end, name, null, SyncState.Local, es.size, exercises.toList(), null),
            es.mapIndexed { i, e -> EntryEntity.of(name, i, e) },
        )
    }

    @Test fun `the exercises inside the app are there from the first start`() = runTest {
        library(file(5, exercise("bench-press", "Bench Press") { copy(perHand = true, similar = listOf("x7")) })).start()
        assertEquals(300, repo.count())
        val e = repo.get("Bench Press")!!
        assertEquals(listOf("Chest"), e.muscles)
        assertEquals(listOf("Chest"), e.categories)
        assertEquals(2, e.volumeFactor)
        assertEquals(listOf("Exercise 7"), repo.details(e).similar)
    }

    @Test fun `with a server its exercises are left alone, but there are some before the first sync`() = runTest {
        server = true
        val lib = library(file(5))
        lib.start()
        assertEquals(300, repo.count())
        repo.replaceLibrary(listOf(ExerciseDto(name = "Only this", type = "strength", fields = listOf("reps"))))
        lib.start()
        assertEquals(1, repo.count())
        assertEquals(LocalLibrary.Look.UpToDate, lib.look())
        assertEquals(0, gitHub.requestCount)
    }

    @Test fun `after leaving the server the user's own exercises and changes stay`() = runTest {
        repo.replaceLibrary(
            listOf(
                ExerciseDto(name = "My Move", id = "custom-1", type = "strength", fields = listOf("reps"), custom = true),
                ExerciseDto(
                    name = "Bench Press", id = "bench-press", type = "strength", equipment = "barbell", perSide = true, barKg = 15.0, note = "slow", volumeFactor = 2,
                    fields = listOf("weight", "reps"), edited = ApiClient.responseJson.decodeFromString("""{"per_side":false,"bar_kg":20}"""),
                ),
            ),
        )
        library(file(5, exercise("bench-press", "Bench Press") { copy(barKg = 20.0, steps = listOf("Press")) })).start()
        assertNotNull(repo.get("My Move"))
        val e = repo.get("Bench Press")!!
        assertTrue(e.perSide)
        assertEquals(15.0, e.barKg!!, 0.0)
        assertEquals("slow", e.note)
        assertEquals(2, e.volumeFactor)
        assertEquals(listOf("Press"), repo.details(e).steps)
    }

    @Test fun `newer exercises from GitHub are used, renames followed, and used ones kept`() = runTest {
        val lib = library(file(5, exercise("bench-press", "Bench Press"), exercise("old", "Old Move"), exercise("old2", "Old Unused")))
        lib.start()
        log("w", "Bench Press", "Old Move")
        publish(file(6, exercise("bench-press", "Barbell Bench Press") { copy(formerNames = listOf("Bench Press")) }, exercise("new", "New Move")))
        val r = lib.look()
        // Not there before: new, and one more to fill up the file.
        assertTrue(r.toString(), r is LocalLibrary.Look.Updated)
        assertNotNull(repo.get("New Move"))
        assertNull(repo.get("Bench Press"))
        assertEquals(listOf("Barbell Bench Press", "Old Move"), db.workouts().get("w")!!.exercises)
        assertTrue(repo.get("Old Move")!!.custom)
        assertNull(repo.get("Old Unused"))
        assertEquals(clock.now(), lib.lookedAt.first())
        // Still used after a restart, and nothing newer to find.
        library(file(5)).start()
        assertNotNull(repo.get("New Move"))
        assertEquals(LocalLibrary.Look.UpToDate, lib.look())
        // An app update that brings a later file wins.
        library(file(7, exercise("newest", "Newest Move"))).start()
        assertNotNull(repo.get("Newest Move"))
    }

    @Test fun `a rename onto one of the user's own exercises is not followed`() = runTest {
        repo.replaceLibrary(listOf(ExerciseDto(name = "Floor Press", id = "custom-1", type = "strength", fields = listOf("reps"), custom = true)))
        library(file(5, exercise("bench-press", "Floor Press") { copy(formerNames = listOf("Bench Press")) })).start()
        log("w", "Bench Press")
        library(file(6, exercise("bench-press", "Floor Press") { copy(formerNames = listOf("Bench Press")) })).start()
        assertEquals(listOf("Bench Press"), db.workouts().get("w")!!.exercises)
        assertEquals("custom-1", repo.get("Floor Press")!!.exerciseId)
    }

    @Test fun `a bad download changes nothing`() = runTest {
        val lib = library(file(5, exercise("a", "Kept")))
        lib.start()
        publish(file(6), sha = "0".repeat(64))
        assertTrue(lib.look() is LocalLibrary.Look.Failed)
        publish(file(6).let { it.copy(exercises = it.exercises.take(10)) })
        assertTrue(lib.look() is LocalLibrary.Look.Failed)
        publish(file(6), version = 8)
        assertTrue(lib.look() is LocalLibrary.Look.Failed)
        files.clear()
        assertEquals(LocalLibrary.Look.Failed("GitHub didn't send the exercises (HTTP 404)."), lib.look())
        assertNotNull(repo.get("Kept"))
        assertNull(lib.lookedAt.first())
        assertFalse(dir.exists() && dir.list()!!.isNotEmpty())
        assertEquals(LocalLibrary.Look.Offline, library(file(5), "http://127.0.0.1:1").look())
    }

    @Test fun `a downloaded file that broke on the phone falls back to the one in the app`() = runTest {
        dir.mkdirs()
        File(dir, "exercises-9.json").writeText("{")
        library(file(5, exercise("a", "Kept"))).start()
        assertNotNull(repo.get("Kept"))
        assertFalse(File(dir, "exercises-9.json").exists())
    }

    @Test fun `GitHub is asked once a week`() = runTest {
        publish(file(5))
        val lib = library(file(5))
        lib.start()
        lib.lookSometimes()
        lib.lookSometimes()
        assertEquals(1, gitHub.requestCount)
        clock.now += LocalLibrary.EVERY_MS
        lib.lookSometimes()
        assertEquals(2, gitHub.requestCount)
    }
}
