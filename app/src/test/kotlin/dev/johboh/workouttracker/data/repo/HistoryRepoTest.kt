package dev.johboh.workouttracker.data.repo

import android.app.Application
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.TestData.summary
import dev.johboh.workouttracker.TestData.workout
import dev.johboh.workouttracker.data.db.EntryEntity
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.domain.model.Entry
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HistoryRepoTest {
    private val db = TestData.memDb()
    private val repo = HistoryRepo(db)
    private val other = "other-app"
    private val app = WorkoutSource.App.api!!

    @After fun close() = db.close()

    private suspend fun apply(vararg ws: Pair<List<Entry>, Pair<String, String?>>, complete: Boolean = true) =
        repo.applyServerHistory(ws.map { (es, src) -> summary(es, src.first, src.second) }, ws.flatMap { it.first }, complete)

    /** A local app workout in the given state, as the finish flow stores it. */
    private suspend fun local(id: String, es: List<Entry>, state: SyncState, structure: String? = null) {
        val w = WorkoutEntity(
            key = id, source = WorkoutSource.App, clientId = id, start = es.first().start, end = es.first().end,
            name = es.first().workout, comment = null, syncState = state, setCount = es.size,
            exercises = es.map { it.exercise }.distinct(), structure = structure,
        )
        db.workouts().put(w, es.mapIndexed { i, e -> EntryEntity.of(id, i, e) })
    }

    @Test fun `golden workouts round-trip through the database exactly`() = runTest {
        val pyramid = TestData.golden("power-emom")
        val hyrox = TestData.golden("hybrid-circuit")
        val r = apply(pyramid to (other to null), hyrox to (other to null))
        assertEquals(2, r.imported)
        assertEquals(pyramid, repo.entries(WorkoutEntity.importedKey(pyramid.first().start)))
        assertEquals(hyrox, repo.entries(WorkoutEntity.importedKey(hyrox.first().start)))
        val w = repo.workout(WorkoutEntity.importedKey(pyramid.first().start))!!
        assertEquals("Power & EMOM", w.name)
        assertEquals(pyramid.size, w.setCount)
        assertEquals(pyramid.map { it.exercise }.distinct(), w.exercises)
    }

    @Test fun `workouts imported from anywhere are kept with their heart rate, under one label`() = runTest {
        val row = workout("Rowing", 1_000).map { it.copy(exercise = "Rowing (Machine)", distanceKM = 5.0, heartRate = 158.0) }
        val r = apply(row to ("concept2" to "r1"), workout("Later", 2_000) to ("something new" to "x1"), workout("A", 3_000) to (other to "s1"), workout("Mine", 4_000) to (app to "a1"))
        assertEquals(3, r.imported)
        assertEquals(row, repo.entries("r1"))
        assertEquals(WorkoutSource.External, repo.workout("r1")!!.source)
        val labels = listOf("r1", "x1", "s1", "a1").map { dev.johboh.workouttracker.ui.history.sourceLabel(repo.workout(it)!!) }
        assertEquals(listOf("External app", "External app", "External app", null), labels)
    }

    @Test fun `imported workouts the server no longer has are removed`() = runTest {
        val a = workout("A", 1_000)
        val b = workout("B", 2_000)
        apply(a to (other to null), b to (other to null))
        val r = apply(b to (other to null))
        assertEquals(1, r.removed)
        assertNull(repo.workout(WorkoutEntity.importedKey(1_000)))
        assertNotNull(repo.workout(WorkoutEntity.importedKey(2_000)))
    }

    @Test fun `nothing is deleted when the list is incomplete or empty`() = runTest {
        val a = workout("A", 1_000)
        val b = workout("B", 2_000)
        apply(a to (other to null), b to (other to null))
        apply(b to (other to null), complete = false)
        assertNotNull(repo.workout(WorkoutEntity.importedKey(1_000)))
        repo.applyServerHistory(emptyList(), emptyList(), complete = true)
        assertEquals(2, db.workouts().bySource(WorkoutSource.External).size)
    }

    @Test fun `more workouts than one query can name are deleted at once`() = runTest {
        val all = (1..1_200L).map { workout("W$it", it * 10_000, sets = 1) }
        repo.applyServerHistory(all.map { summary(it, "import", it.first().workout) }, all.flatten(), complete = true)
        assertEquals(1_200, db.workouts().bySource(WorkoutSource.External).size)
        val left = all.last()
        val r = repo.applyServerHistory(listOf(summary(left, "import", "W1200")), left, complete = true)
        assertEquals(1_199, r.removed)
        assertEquals(listOf("W1200"), db.workouts().bySource(WorkoutSource.External).map { it.name })
    }

    @Test fun `a changed imported workout replaces the local copy`() = runTest {
        apply(workout("A", 1_000, sets = 3) to (other to null))
        apply(workout("A renamed", 1_000, sets = 2) to (other to null))
        val w = repo.workout(WorkoutEntity.importedKey(1_000))!!
        assertEquals("A renamed", w.name)
        assertEquals(2, repo.entries(w.key).size)
    }

    @Test fun `app workouts not yet uploaded are never touched`() = runTest {
        val mine = workout("Mine", 5_000, sets = 3)
        local("c1", mine, SyncState.Queued)
        local("c2", workout("Offline only", 6_000), SyncState.Local)

        // The server has an older version of c1 and does not know c2.
        val r = apply(workout("Old", 5_000, sets = 1) to (app to "c1"))
        assertEquals(1, r.keptLocal)
        assertEquals("Mine", repo.workout("c1")!!.name)
        assertEquals(mine, repo.entries("c1"))
        assertEquals(SyncState.Queued, repo.workout("c1")!!.syncState)
        assertNotNull(repo.workout("c2"))
    }

    @Test fun `uploaded app workouts follow the server, and go when deleted there`() = runTest {
        val es = workout("Mine", 5_000)
        local("c1", es, SyncState.Uploaded, structure = "{blocks}")
        local("c2", workout("Gone", 6_000), SyncState.Uploaded)

        val r = apply(es to (app to "c1"), workout("Other phone", 7_000) to (app to "c3"))
        assertEquals(2, r.app)
        assertEquals(1, r.removed)
        assertNull(repo.workout("c2"))
        assertEquals("{blocks}", repo.workout("c1")!!.structure)
        assertEquals(SyncState.Uploaded, repo.workout("c3")!!.syncState)
        assertEquals(WorkoutSource.App, repo.workout("c3")!!.source)

        // Edited elsewhere: the stored blocks no longer describe the sets, so they are dropped.
        apply(workout("Mine", 5_000, sets = 4) to (app to "c1"), workout("Other phone", 7_000) to (app to "c3"))
        assertNull(repo.workout("c1")!!.structure)
        assertEquals(4, repo.entries("c1").size)
    }

    @Test fun `history moved to another exercise on the server replaces the local copy`() = runTest {
        // Uploaded from this phone as "Bulgarian Split Squat", then moved on the server
        // (POST /exercises/{id}/move-history) to the dumbbell exercise.
        val old = workout("Day A", 5_000, exercise = "Bulgarian Split Squat")
        local("c1", old, SyncState.Uploaded, structure = "{blocks with the old name}")
        val imported = workout("Day A", 1_000, exercise = "Bulgarian Split Squat")
        apply(imported to (other to null), old to (app to "c1"))

        val moved = old.map { it.copy(exercise = "Dumbbell Bulgarian Split Squat") }
        val importedMoved = imported.map { it.copy(exercise = "Dumbbell Bulgarian Split Squat") }
        apply(importedMoved to (other to null), moved to (app to "c1"))

        assertEquals(moved, repo.entries("c1"))
        assertEquals(listOf("Dumbbell Bulgarian Split Squat"), repo.workout("c1")!!.exercises)
        // The stored blocks still had the old name: dropped, so an edit starts from the sets.
        assertNull(repo.workout("c1")!!.structure)
        assertEquals(SyncState.Uploaded, repo.workout("c1")!!.syncState)
        assertEquals(emptyList<Entry>(), repo.exerciseHistory("Bulgarian Split Squat"))
        assertEquals(4, repo.exerciseHistory("Dumbbell Bulgarian Split Squat").size)
    }

    @Test fun `a bench notch written as a comment comes back from the server as the set's setup`() = runTest {
        // Logged with the notch as a set comment; the server turned the comments into setup.
        val old = workout("Day B", 5_000, exercise = "Incline Dumbbell Press").map { it.copy(setComment = "Hack 3 nedifrån") }
        local("c1", old, SyncState.Uploaded)
        val notch = kotlinx.serialization.json.JsonObject(mapOf("incline" to kotlinx.serialization.json.JsonPrimitive(3)))
        val converted = old.map { it.copy(setComment = null, setup = notch) }
        apply(converted to (app to "c1"))

        assertEquals(converted, repo.entries("c1"))
        assertEquals(listOf(3), repo.lastSession("Incline Dumbbell Press", 10_000).map { dev.johboh.workouttracker.domain.model.Setup.incline(it.setup) }.distinct())
    }

    @Test fun `a workout's swaps come with it from the server`() = runTest {
        val es = workout("Day A", 5_000, exercise = "Stiff-Legged Deadlift")
        val swaps = listOf(dev.johboh.workouttracker.domain.session.Swap("Romanian Deadlift", "Stiff-Legged Deadlift", keep = true))
        repo.applyServerHistory(listOf(summary(es, app, "c1").copy(templateId = "t1", swaps = swaps)), es, complete = true)
        assertEquals(swaps, repo.workout("c1")!!.swaps)
        apply(es to (other to null))
        assertEquals(emptyList<dev.johboh.workouttracker.domain.session.Swap>(), repo.workout(WorkoutEntity.importedKey(5_000))!!.swaps)
    }

    @Test fun `the sessions of an exercise in one saved workout, by its template or its name`() = runTest {
        apply(
            workout("Day B", 1_000) to (other to null),
            workout("Pyramid", 2_000) to (other to null),
            workout("day b", 3_000, sets = 3) to (other to null),
            workout("Day B", 5_000, exercise = "Squat") to (other to null),
        )
        val renamed = workout("Day B, old name", 4_000)
        repo.applyServerHistory(listOf(summary(renamed, app, "c1").copy(templateId = "t1")), renamed, complete = false)
        fun starts(s: List<List<Entry>>) = s.map { it.first().start }
        assertEquals(listOf(4_000L, 3_000L, 1_000L), starts(repo.sessionsOf("Bench Press", "t1", "Day B", 10_000)))
        assertEquals(listOf(2, 3, 2), repo.sessionsOf("Bench Press", "t1", "Day B", 10_000).map { it.size })
        assertEquals(listOf(1_000L), starts(repo.sessionsOf("Bench Press", "t1", "Day B", before = 3_000)))
        assertEquals("not from a saved workout: any", listOf(4_000L, 3_000L, 2_000L, 1_000L), starts(repo.sessionsOf("Bench Press", null, null, 10_000)))
    }

    @Test fun `the dumbbells there are, from every exercise done with them`() = runTest {
        ExerciseRepo(db, TestData.FakeClock()).replaceLibrary(
            listOf("Dumbbell Row" to "dumbbell", "Arnold Press" to "dumbbell", "Goblet Squat" to "kettlebell", "Squat" to "barbell")
                .map { (n, eq) -> dev.johboh.workouttracker.data.net.ExerciseDto(n, type = "strength", fields = listOf("weight", "reps"), equipment = eq) },
        )
        fun one(start: Long, exercise: String, vararg kg: Double) =
            kg.map { Entry(workout = "W", start = start, end = start + 1, exercise = exercise, weight = it, reps = 8) } to (other to null)
        apply(
            one(1_000, "Dumbbell Row", 21.0, 23.5), one(2_000, "Dumbbell Row", 23.5, 23.0, 23.0), one(3_000, "Arnold Press", 21.0, 12.5),
            one(4_000, "Arnold Press", 12.5), one(5_000, "Goblet Squat", 28.0), one(6_000, "Goblet Squat", 28.0), one(7_000, "Squat", 60.0), one(8_000, "Squat", 60.0),
        )
        assertEquals("23 was in one workout only", listOf(12.5, 21.0, 23.5), repo.handWeights("Dumbbell Row"))
        assertEquals(listOf(28.0), repo.handWeights("Goblet Squat"))
        assertEquals(emptyList<Double>(), repo.handWeights("Squat"))
        assertEquals(emptyList<Double>(), repo.handWeights("Unknown"))
    }

    @Test fun `last session is the latest earlier workout with the exercise`() = runTest {
        apply(
            workout("A", 1_000, sets = 2) to (other to null),
            workout("B", 2_000, sets = 3) to (other to null),
            workout("C", 3_000, sets = 1, exercise = "Squat") to (other to null),
        )
        assertEquals(3, repo.lastSession("Bench Press", before = 10_000).size)
        assertEquals("A", repo.lastSession("Bench Press", before = 2_000).first().workout)
        assertEquals(emptyList<Entry>(), repo.lastSession("Bench Press", before = 1_000))
        assertEquals(5, repo.exerciseHistory("Bench Press").size)
        assertEquals(mapOf("Bench Press" to 2, "Squat" to 1), repo.exerciseUses())
    }
}
