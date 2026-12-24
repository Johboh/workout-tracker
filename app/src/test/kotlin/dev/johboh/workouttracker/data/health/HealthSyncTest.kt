package dev.johboh.workouttracker.data.health

import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.session.ExerciseLookup
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord

class HealthSyncTest {
    private class FakeGateway : HealthGateway {
        var available = true
        var allowed = true
        var fail = false
        val sessions = mutableMapOf<String, Pair<HealthWorkout, Long>>()
        var writes = 0

        override suspend fun available() = available
        override suspend fun canWrite() = allowed
        override suspend fun upsert(workouts: List<HealthWorkout>, version: Long) {
            if (fail) error("Health Connect said no")
            writes += workouts.size
            workouts.forEach { w ->
                val old = sessions[w.id]
                // Health Connect replaces a record only for a higher version.
                if (old == null || version > old.second) sessions[w.id] = w to version
            }
        }
        override suspend fun delete(ids: List<String>) { ids.forEach { sessions.remove(it) } }
    }

    private class MemoryLedger : HealthLedger {
        var map = emptyMap<String, String>()
        override suspend fun written() = map
        override suspend fun setWritten(written: Map<String, String>) { map = written }
    }

    private fun hw(id: String, title: String = "Day A", end: Long = 2_000) = HealthWorkout(id, 1_000, end, title, "Squat: 60 kg × 8", exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING)

    private var clock = 10L
    private val gateway = FakeGateway()
    private val ledger = MemoryLedger()
    private var on = true
    private var workouts = listOf(hw("a"), hw("b"))
    private val sync = HealthSync(gateway, ledger, enabled = { on }, workouts = { workouts }, now = { clock++ })

    @Test fun `turned on, every workout is written once`() = runBlocking {
        assertEquals(HealthSync.Status.Done(total = 2, written = 2, removed = 0), sync.run())
        assertEquals(setOf("a", "b"), gateway.sessions.keys)
        assertEquals(HealthSync.Status.Done(total = 2, written = 0, removed = 0), sync.run())
        assertEquals(2, gateway.writes)
    }

    @Test fun `an edited workout replaces its session, a deleted one removes it, a new one is added`() = runBlocking {
        sync.run()
        workouts = listOf(hw("a", title = "Day A (edited)", end = 2_500), hw("c"))
        assertEquals(HealthSync.Status.Done(total = 2, written = 2, removed = 1), sync.run())
        assertEquals(setOf("a", "c"), gateway.sessions.keys)
        assertEquals("Day A (edited)", gateway.sessions.getValue("a").first.title)
        assertEquals(2_500L, gateway.sessions.getValue("a").first.end)
    }

    @Test fun `off, without Health Connect or without permission nothing is written`() = runBlocking {
        on = false
        assertEquals(HealthSync.Status.Off, sync.run())
        on = true
        gateway.available = false
        assertEquals(HealthSync.Status.Unavailable, sync.run())
        gateway.available = true
        gateway.allowed = false
        assertEquals(HealthSync.Status.NoPermission, sync.run())
        assertTrue(gateway.sessions.isEmpty())
        assertTrue(ledger.map.isEmpty())
    }

    @Test fun `a failed write is tried again on the next run`() = runBlocking {
        gateway.fail = true
        assertTrue(sync.run() is HealthSync.Status.Failed)
        assertTrue(ledger.map.isEmpty())
        gateway.fail = false
        assertEquals(HealthSync.Status.Done(total = 2, written = 2, removed = 0), sync.run())
        assertEquals(setOf("a", "b"), gateway.sessions.keys)
    }

    @Test fun `the status is kept for the settings screen`() = runBlocking {
        assertNull(sync.status.value)
        sync.run()
        assertEquals(HealthSync.Status.Done(2, 2, 0), sync.status.value)
    }

    // ---------------------------------------------------------------- the mapping

    private val lookup = ExerciseLookup { name ->
        when (name) {
            "Rowing (Machine)" -> ExerciseRef(name, listOf(Field.DistanceM, Field.Time))
            else -> ExerciseRef(name, listOf(Field.Weight, Field.Reps))
        }
    }
    private val types = mapOf("Squat" to "strength", "Rowing (Machine)" to "cardio")

    private fun entity(source: WorkoutSource = WorkoutSource.App, end: Long? = 1_000_000 + 3_600_000, comment: String? = null) =
        WorkoutEntity("app-1", source, "app-1", 1_000_000, end, "Day A", comment, SyncState.Uploaded, 3, listOf("Squat"), null)

    private fun set(exercise: String, weight: Double? = null, reps: Int? = null, warmup: Boolean = false, distanceM: Double? = null, time: String? = null) =
        Entry(workout = "Day A", start = 1_000_000, end = 1_000_000 + 3_600_000, exercise = exercise, weight = weight, reps = reps, warmup = warmup, distanceM = distanceM, time = time)

    @Test fun `a logged workout becomes a strength session with its sets in the notes`() {
        val w = HealthWorkouts.of(
            entity(comment = "Felt strong"),
            listOf(set("Squat", 40.0, 5, warmup = true), set("Squat", 60.0, 8), set("Squat", 60.0, 8)),
            lookup,
        ) { types[it] }!!
        assertEquals("app-1", w.id)
        assertEquals("Day A", w.title)
        assertEquals(1_000_000L, w.start)
        assertEquals(4_600_000L, w.end)
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, w.exerciseType)
        assertEquals("Felt strong\n\nSquat: warm-up 40 kg × 5, 60 kg × 8, 60 kg × 8", w.notes)
    }

    @Test fun `rowing only is a rowing session, other cardio other workout`() {
        val w = HealthWorkouts.of(entity(), listOf(set("Rowing (Machine)", distanceM = 2000.0, time = "00:08:00")), lookup) { types[it] }!!
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE, w.exerciseType)
        assertEquals("Rowing (Machine): 2000 m · 8:00", w.notes)
        val run = HealthWorkouts.of(entity(), listOf(set("Running", distanceM = 2000.0)), lookup) { "cardio" }!!
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT, run.exerciseType)
    }

    @Test fun `a segment per set ticked live, rests between, types Health Connect allows`() {
        val t = 1_000_000L
        val sets = listOf(
            set("Rowing (Machine)", distanceM = 2000.0, time = "00:08:00").copy(checked = t + 600_000),
            set("Squat", 60.0, 8).copy(checked = t + 700_000),
            set("Squat", 60.0, 8).copy(checked = t + 800_000),
        )
        val w = HealthWorkouts.of(entity(), sets, lookup) { types[it] }!!
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, w.exerciseType)
        assertEquals(
            listOf(
                // A rower segment is not allowed in strength training: "other workout".
                HealthWorkout.Segment(t + 120_000, t + 600_000, ExerciseSegment.EXERCISE_SEGMENT_TYPE_OTHER_WORKOUT, 0),
                HealthWorkout.Segment(t + 600_000, t + 660_000, ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST, 0),
                HealthWorkout.Segment(t + 660_000, t + 700_000, ExerciseSegment.EXERCISE_SEGMENT_TYPE_SQUAT, 8),
                HealthWorkout.Segment(t + 700_000, t + 760_000, ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST, 0),
                HealthWorkout.Segment(t + 760_000, t + 800_000, ExerciseSegment.EXERCISE_SEGMENT_TYPE_SQUAT, 8),
            ),
            w.segments,
        )
        assertEquals("a rowing session keeps its rower segments", ExerciseSegment.EXERCISE_SEGMENT_TYPE_ROWING_MACHINE,
            HealthTypes.fitted(ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE, ExerciseSegment.EXERCISE_SEGMENT_TYPE_ROWING_MACHINE))
        assertEquals("boot camp allows anything", ExerciseSegment.EXERCISE_SEGMENT_TYPE_ROWING_MACHINE,
            HealthTypes.fitted(ExerciseSessionRecord.EXERCISE_TYPE_BOOT_CAMP, ExerciseSegment.EXERCISE_SEGMENT_TYPE_ROWING_MACHINE))
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_DEADLIFT, HealthTypes.segment("Romanian Deadlift", "strength"))
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_LUNGE, HealthTypes.segment("Bulgarian Split Squat", "strength"))
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_WEIGHTLIFTING, HealthTypes.segment("Cable Fly", "strength"))
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_STRETCHING, HealthTypes.segment("90 90 Get-Up", "mobility"))
        // Entered by hand (never ticked): no segments.
        assertEquals(emptyList<HealthWorkout.Segment>(), HealthWorkouts.of(entity(), sets.map { it.copy(checked = null) }, lookup) { types[it] }!!.segments)
    }

    @Test fun `timed live or entered by hand - from the stored session, else from the ticks`() {
        fun structure(mode: dev.johboh.workouttracker.domain.model.SessionMode) = dev.johboh.workouttracker.domain.format.DomainJson.local.encodeToString(
            dev.johboh.workouttracker.domain.model.Session.serializer(),
            dev.johboh.workouttracker.domain.model.Session(clientId = "app-1", name = "Day A", startedAt = 1_000_000, mode = mode, bodyweight = 72.0),
        )
        val sets = listOf(set("Squat", 60.0, 8))
        val ticked = sets.map { it.copy(checked = 1_100_000) }
        assertTrue(HealthWorkouts.live(entity().copy(structure = structure(dev.johboh.workouttracker.domain.model.SessionMode.Live)), sets))
        assertTrue(HealthWorkouts.live(entity().copy(structure = structure(dev.johboh.workouttracker.domain.model.SessionMode.Edit(1, 2))), sets))
        assertFalse(HealthWorkouts.live(entity().copy(structure = structure(dev.johboh.workouttracker.domain.model.SessionMode.Edit(1, 2, asNew = true))), ticked))
        assertTrue("pulled, ticked in the app", HealthWorkouts.live(entity(), ticked))
        assertFalse("pulled, never ticked (made by the chat)", HealthWorkouts.live(entity(), sets))
    }

    @Test fun `distance and calories only when turned on`() {
        val t = 1_000_000L
        val sets = listOf(
            set("Rowing (Machine)", distanceM = 2000.0, time = "00:08:00").copy(checked = t + 600_000),
            set("Squat", 60.0, 8).copy(checked = t + 700_000),
            set("Squat", 60.0, 8).copy(checked = t + 800_000),
        )
        val off = HealthWorkouts.of(entity(), sets, lookup) { types[it] }!!
        assertEquals(emptyList<HealthWorkout.Distance>(), off.distances)
        assertNull(off.calories)
        val on = HealthWorkouts.of(entity(), sets, lookup, HealthWorkouts.Options(distance = true, calories = true, bodyweight = 80.0)) { types[it] }!!
        assertEquals(listOf(HealthWorkout.Distance(t + 120_000, t + 600_000, 2000.0)), on.distances)
        // Strength training, an hour, 80 kg: (3.5 − 1) × 80 × 1.
        assertEquals(200.0, on.calories!!, 1e-9)
        assertTrue("written again when turned on", off.fingerprint != on.fingerprint)
        // Entered by hand: the distance has no time of its own, so it spans the workout.
        val hand = HealthWorkouts.of(entity(), sets.map { it.copy(checked = null) }, lookup, HealthWorkouts.Options(distance = true)) { types[it] }!!
        assertEquals(listOf(HealthWorkout.Distance(t, t + 3_600_000, 2000.0)), hand.distances)
    }

    @Test fun `imported, unfinished or empty workouts are not written`() {
        val sets = listOf(set("Squat", 60.0, 8))
        assertNull(HealthWorkouts.of(entity(source = WorkoutSource.External), sets, lookup) { types[it] })
        assertNull(HealthWorkouts.of(entity(source = WorkoutSource.External), sets, lookup) { types[it] })
        assertNull(HealthWorkouts.of(entity(end = null), sets, lookup) { types[it] })
        assertNull(HealthWorkouts.of(entity(), emptyList(), lookup) { types[it] })
    }

    @Test fun `the fingerprint follows what Health Connect shows`() {
        assertEquals(hw("a").fingerprint, hw("a").fingerprint)
        assertTrue(hw("a").fingerprint != hw("a", title = "Other").fingerprint)
        assertTrue(hw("a").fingerprint != hw("a", end = 3_000).fingerprint)
    }
}
