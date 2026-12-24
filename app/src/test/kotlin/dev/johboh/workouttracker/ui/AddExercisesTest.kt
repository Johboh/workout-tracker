package dev.johboh.workouttracker.ui

import android.app.Application
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.db.EntryEntity
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.repo.HistoryRepo
import dev.johboh.workouttracker.data.repo.LastTimeRepo
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.ui.blocks.AddExercises
import dev.johboh.workouttracker.ui.blocks.LastTimeOffer
import dev.johboh.workouttracker.ui.blocks.PickFor
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * "Start from last time?" when adding exercises, in the editor and in a workout. The lookups run in
 * real time: the server timeout must not be skipped by virtual time.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AddExercisesTest {
    private val server = MockWebServer()
    private val db = TestData.memDb()
    @Volatile private var url = "http://127.0.0.1:1"
    private val row = ExerciseRef("Dumbbell Row", ExerciseKind.WeightReps.fields, 2)
    private val plank = ExerciseRef("Plank", ExerciseKind.BodyweightTime.fields)

    private fun set(weight: Double, reps: Int, warmup: Boolean = false) = Entry(
        workout = "Day B", start = 1_796_700_000_000, exercise = "Dumbbell Row", weight = weight, reps = reps, warmup = warmup, setComment = "note",
    )

    private val last = LastTimeRepo.Session(1_796_700_000_000, "Day B", listOf(set(20.0, 10, true), set(31.0, 8), set(31.0, 8), set(31.0, 8)))

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val name = request.url.queryParameter("name")
                val body = if (name == "Dumbbell Row") {
                    """{"exercise":"Dumbbell Row","sessions":[{"start":1796700000000,"workout":"Day B","sets":[
                       {"workout":"Day B","start":1796700000000,"exercise":"Dumbbell Row","weight":31,"reps":8,"warmup":false,"max":false,"fail":false}]}]}"""
                } else """{"exercise":"$name","sessions":[]}"""
                return MockResponse.Builder().code(200).body(body).build()
            }
        }
        server.start()
    }

    @After fun stop() {
        server.close()
        db.close()
    }

    @Test fun `the summary reads like the web page`() {
        assertEquals("warm-up 10 @ 20 kg, 3 × 8 @ 31 kg", AddExercises.summary(last.sets, row.fields))
    }

    @Test fun `use these sets copies them, start empty adds blank sets`() {
        val offer = LastTimeOffer(PickFor.Exercises, listOf(row), mapOf(row.name to last))
        val empty = SessionFactory.empty("c", "W", 0, 72.0)
        val used = AddExercises.apply(empty, PickFor.Exercises, listOf(row), AddExercises.planned(offer, true), 3, 3, 5)
        val sets = used.blocks.single().exercises.single().sets
        assertEquals(listOf(20.0, 31.0, 31.0, 31.0), sets.map { it.values.weight })
        assertEquals(listOf(true, false, false, false), sets.map { it.warmup })
        assertTrue("the session's notes stay there", sets.all { it.comment == null })

        val blank = AddExercises.apply(empty, PickFor.Exercises, listOf(row), AddExercises.planned(offer, false), 3, 3, 5)
        assertEquals(3, blank.blocks.single().exercises.single().sets.size)
        assertTrue(blank.blocks.single().exercises.single().sets.all { it.values.weight == null })
    }

    @Test fun `the equipment is set up as last time, also when starting empty`() {
        val rower = ExerciseRef("Rowing (Machine)", ExerciseKind.WeightReps.fields)
        val damper = dev.johboh.workouttracker.domain.model.Setup.with(null, "damper", 7)
        val rowed = LastTimeRepo.Session(1_796_700_000_000, "Day B", listOf(set(0.0, 1).copy(exercise = rower.name, setup = damper)))
        val offer = LastTimeOffer(PickFor.Exercises, listOf(rower, row), mapOf(rower.name to rowed, row.name to last))
        assertEquals(mapOf(rower.name to damper), AddExercises.setups(offer))
        val start = SessionFactory.empty("c", "W", 0, 72.0)
        for (use in listOf(true, false)) {
            val s = AddExercises.apply(start, PickFor.Exercises, listOf(rower, row), AddExercises.planned(offer, use), 3, 3, 5, AddExercises.setups(offer))
            assertEquals(damper, s.blocks[0].exercises[0].setup)
            assertNull(s.blocks[1].exercises[0].setup)
            // Added again: the new one gets it, the one already there keeps its own.
            val changed = dev.johboh.workouttracker.domain.session.SessionOps.setSetup(s, s.blocks[0].exercises[0].id, "damper", 9)
            val again = AddExercises.apply(changed, PickFor.Exercises, listOf(rower), emptyMap(), 3, 3, 5, AddExercises.setups(offer))
            assertEquals(listOf(9, 7), again.blocks.flatMap { it.exercises }.filter { it.name == rower.name }.map {
                dev.johboh.workouttracker.domain.model.Setup.value(it.setup, "damper")
            })
        }
    }

    @Test fun `in a circuit or EMOM each round gets a working set`() {
        val offer = LastTimeOffer(PickFor.Emom, listOf(row, plank), mapOf(row.name to last))
        val s = AddExercises.apply(SessionFactory.empty("c", "W", 0, 72.0), PickFor.Emom, listOf(row, plank), AddExercises.planned(offer, true), 3, 3, 5)
        val b = s.blocks.single()
        assertEquals(BlockType.Emom, b.type)
        assertEquals(List(5) { 31.0 }, b.exercises[0].sets.map { it.values.weight })
        assertTrue(b.exercises[0].sets.none { it.warmup })
        assertEquals("never done: empty sets, one per round", 5, b.exercises[1].sets.size)

        val added = AddExercises.apply(s, PickFor.AddToBlock(b.id), listOf(row), AddExercises.planned(offer, true), 3, 3, 5)
        assertEquals(List(5) { 31.0 }, added.blocks.single().exercises[2].sets.map { it.values.weight })
    }

    @Test fun `last time comes from the server, and never done means no question`() = runBlocking {
        url = server.url("/").toString().trimEnd('/')
        val repo = LastTimeRepo(ApiClient({ url }), HistoryRepo(db))
        val s = repo.of("Dumbbell Row")!!
        assertEquals("Day B", s.workout)
        assertEquals(31.0, s.sets.single().weight)
        assertNull(repo.of("Plank"))
        assertNull(AddExercises.offer(PickFor.Exercises, listOf(plank), repo))
        assertEquals(setOf("Dumbbell Row"), AddExercises.offer(PickFor.Exercises, listOf(row, plank), repo)!!.sessions.keys)
        assertNull("changing an exercise never asks", AddExercises.offer(PickFor.Change(1), listOf(row), repo))
    }

    @Test fun `offline, the history on the phone answers`() = runBlocking {
        val w = WorkoutEntity("imported:1", WorkoutSource.External, null, 1_796_700_000_000, null, "Day B", null, SyncState.Uploaded, 4, listOf("Dumbbell Row"), null)
        db.workouts().put(w, last.sets.mapIndexed { i, e -> EntryEntity.of("imported:1", i, e) })
        val repo = LastTimeRepo(ApiClient({ url }), HistoryRepo(db))
        val s = repo.of("Dumbbell Row")!!
        assertEquals(4, s.sets.size)
        assertEquals("Day B", s.workout)
        assertNull("not done, offline: nothing to offer", repo.of("Plank"))
    }

    @Test fun `a new EMOM opens its sheet, where a plank done as 3_00 and 2_30 starts empty, the last EMOM wins`() = runBlocking {
        // Offline: the history on the phone answers. A plank done as normal sets, a carry last in an EMOM.
        fun e(ex: String, start: Long, time: String? = null, weight: Double? = null, m: Double? = null, special: String? = null) =
            Entry(workout = "W", start = start, exercise = ex, time = time, weight = weight, distanceM = m, extraWeight = if (time != null) 0.0 else null, specialset = special)
        val planks = listOf(e("Plank", 1_796_800_000_000, "00:03:00"), e("Plank", 1_796_800_000_000, "00:02:30"))
        val carries = listOf(e("Suitcase Carry", 1_796_700_000_000, weight = 24.0, m = 32.0, special = "emom"), e("Suitcase Carry", 1_796_700_000_000, weight = 24.0, m = 32.0, special = "emom"))
        val newer = listOf(e("Suitcase Carry", 1_796_800_000_000, weight = 40.0, m = 20.0))
        db.workouts().put(WorkoutEntity("imported:1", WorkoutSource.External, null, 1_796_700_000_000, null, "W", null, SyncState.Uploaded, 2, listOf("Suitcase Carry"), null), carries.mapIndexed { i, x -> EntryEntity.of("imported:1", i, x) })
        db.workouts().put(WorkoutEntity("imported:2", WorkoutSource.External, null, 1_796_800_000_000, null, "W", null, SyncState.Uploaded, 3, listOf("Plank", "Suitcase Carry"), null), (planks + newer).mapIndexed { i, x -> EntryEntity.of("imported:2", i, x) })
        val repo = LastTimeRepo(ApiClient({ url }), HistoryRepo(db))
        val carry = ExerciseRef("Suitcase Carry", ExerciseKind.WeightDistance.fields, 2)
        val empty = SessionFactory.empty("c", "W", 0, 72.0)
        assertNull("not an EMOM: no sheet", AddExercises.emomPlan(empty, PickFor.Circuit, listOf(plank), repo))
        val plan = AddExercises.emomPlan(empty, PickFor.Emom, listOf(carry, plank), repo)!!
        assertEquals(5, plan.rounds)
        val (c, p) = plan.lines
        assertEquals(24.0, c.values.weight)
        assertEquals(32.0, c.values.distanceM)
        assertTrue(c.note!!.startsWith("From an EMOM on "))
        assertNull(p.values.timeSec)
        assertEquals("Last time 3:00: longer than the interval, so left empty", p.note)
    }
}
