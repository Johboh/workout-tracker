package dev.johboh.workouttracker.domain

import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.format.TimeCodec
import dev.johboh.workouttracker.domain.kinds.KindGuesser
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.stats.Effort
import dev.johboh.workouttracker.domain.stats.PrIndex
import dev.johboh.workouttracker.domain.stats.Stats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiscTest {

    @Test fun `time codec`() {
        assertEquals(480, TimeCodec.parse("00:08:00"))
        assertEquals(45, TimeCodec.parse("00:00:45"))
        assertNull(TimeCodec.parse("8:00"))
        assertNull(TimeCodec.parse("00:60:00"))
        assertEquals("00:02:08", TimeCodec.format(128))
        assertEquals("01:00:00", TimeCodec.format(3600))
        assertEquals("00:00:00", TimeCodec.format(-5))
    }

    @Test fun `numbers - whole as integers, others as decimals, missing columns as null`() {
        val e = Entry(workout = "W", start = 1, exercise = "X", weight = 23.5, distanceKM = 2.0, calories = 0.0)
        val json = DomainJson.entries.encodeToString(Entry.serializer(), e)
        assertTrue(json, json.contains(""""weight":23.5""") && json.contains(""""distanceKM":2,""") && json.contains(""""calories":0,"""))
        val parsed = DomainJson.entries.decodeFromString(Entry.serializer(), """{"workout":"W","start":1,"exercise":"X","weight":24}""")
        assertEquals(24.0, parsed.weight!!, 0.0)
        assertNull(parsed.reps)
        assertFalse(parsed.warmup)
    }

    @Test fun `kind guesses from the type and the name`() {
        fun g(name: String, type: String = "strength") = KindGuesser.guess(name, type)
        assertEquals(ExerciseKind.Cardio, g("Cycling", "cardio"))
        assertEquals(ExerciseKind.WeightDistance, g("Farmers Walk"))
        assertEquals(ExerciseKind.WeightDistance, g("Sandbag Lunge (distance)"))
        assertEquals(ExerciseKind.BodyweightTime, g("Side Plank"))
        assertEquals(ExerciseKind.BodyweightTime, g("Dead Hang"))
        assertEquals(ExerciseKind.BodyweightReps, g("Hanging Leg Raise"))
        assertEquals(ExerciseKind.BodyweightReps, g("Ring Dip"))
        assertEquals(ExerciseKind.BodyweightReps, g("Chin-Up"))
        assertEquals(ExerciseKind.BodyweightReps, g("Air Squat (Bodyweight)"))
        assertEquals(ExerciseKind.WeightReps, g("Goblet Squat"))
    }

    @Test fun `server fields win over an override, an override over a guess`() {
        assertEquals(listOf(Field.Bodyweight, Field.Reps), KindGuesser.fields("Dead Bug", "strength", listOf("reps", "bodyweight"), null))
        assertEquals(listOf(Field.Weight, Field.DistanceM), KindGuesser.fields("Air Squat", "strength", null, listOf(Field.DistanceM, Field.Weight)))
        assertEquals(ExerciseKind.WeightReps.fields, KindGuesser.fields("Air Squat", "strength", null, null))
        assertEquals(
            listOf(Field.DistanceKM, Field.Rpm, Field.TimePer500, Field.Calories, Field.Time),
            KindGuesser.fields("Rowing (Machine)", "cardio", listOf("distanceKM", "rpm", "time-per-500", "calories", "time"), null),
        )
    }

    @Test fun `volume uses the factor - Dumbbell Row 31 kg x 8 x 3 is 1488 kg`() {
        val set = Entry(workout = "W", start = 1_000, end = 61_000, exercise = "Dumbbell Row", weight = 31.0, reps = 8)
        val row = dev.johboh.workouttracker.domain.stats.Muscles.Info("strength", listOf("Lats"), emptyList(), volumeFactor = 2)
        val summary = Stats.summary(List(3) { set }) { if (it == "Dumbbell Row") row else null }
        assertEquals(1488.0, summary.volume, 0.0)
        assertEquals(24, summary.reps)
        assertEquals(31.0, summary.heaviest!!, 0.0)
        assertEquals(60_000L, summary.durationMs)
    }

    @Test fun `sets count every set, as the history card does - reps and volume only strength working sets`() {
        val strength = dev.johboh.workouttracker.domain.stats.Muscles.Info("strength", listOf("Chest"), emptyList())
        val cardio = dev.johboh.workouttracker.domain.stats.Muscles.Info("cardio", listOf("Quads"), emptyList())
        val es = listOf(
            Entry(workout = "W", start = 1_000, end = 61_000, exercise = "Rowing", distanceKM = 2.0, time = "00:08:00"),
            Entry(workout = "W", start = 1_000, exercise = "Bench Press", weight = 40.0, reps = 10, warmup = true),
            Entry(workout = "W", start = 1_000, exercise = "Bench Press", weight = 60.0, reps = 8),
            Entry(workout = "W", start = 1_000, exercise = "Bench Press", weight = 60.0, reps = 8),
        )
        val s = Stats.summary(es) { if (it == "Rowing") cardio else strength }
        assertEquals(2, s.exercises)
        assertEquals(4, s.sets)
        assertEquals(16, s.reps)
        assertEquals(960.0, s.volume, 0.0)
        assertEquals(60.0, s.heaviest!!, 0.0)
    }

    @Test fun `PR - heavier ever, or more reps at that weight or above, but never warm-ups or without history`() {
        val history = listOf(31.0 to 8, 31.0 to 8, 25.0 to 10).map { (w, r) ->
            Entry(workout = "W", start = 1, exercise = "Dumbbell Row", weight = w, reps = r)
        }
        val pr = PrIndex.of(history)
        assertTrue("20 x 10 after 31 x 8", PrIndex.of(history.take(2)).isPr(20.0, 10))
        assertTrue(pr.isPr(32.0, 1))
        assertTrue(pr.isPr(31.0, 9))
        assertFalse(pr.isPr(31.0, 8))
        assertFalse(pr.isPr(25.0, 10))
        assertTrue(pr.isPr(25.0, 11))
        assertFalse(pr.isPr(40.0, 5, warmup = true))
        assertTrue("never done before: a first is a record", PrIndex.of(emptyList()).isPr(100.0, 1))
        assertFalse(PrIndex.of(emptyList()).isPr(100.0, 1, warmup = true))
    }

    @Test fun `no history because it was never pulled - no records at all, not even against the workout's own sets`() {
        val unknown = PrIndex.of(emptyList(), historyKnown = false)
        assertFalse(unknown.isPr(100.0, 1))
        val first = Effort(60.0, 8.0)
        assertFalse(unknown.isPr(Effort(70.0, 8.0), earlier = listOf(first)))
        // With history, the flag changes nothing.
        val known = PrIndex.of(listOf(Entry(workout = "W", start = 1, exercise = "X", weight = 50.0, reps = 5)), historyKnown = false)
        assertTrue(known.isPr(60.0, 5))
    }

    @Test fun `records by time and by distance at a load, none for cardio, and not twice in one workout`() {
        fun entry(name: String, weight: Double? = null, extra: Double? = null, reps: Int? = null, time: String? = null, distanceM: Double? = null) =
            Entry(workout = "w", start = 1, exercise = name, weight = weight, extraWeight = extra, reps = reps, time = time, distanceM = distanceM)
        val plankFields = ExerciseKind.BodyweightTime.fields
        val plank = PrIndex.of(listOf(entry("Plank", extra = 0.0, time = "00:01:00"), entry("Plank", extra = 10.0, time = "00:00:30")), plankFields)
        fun plankSet(extra: Double?, sec: Double) = PrIndex.effort(plankFields) { f -> when (f) { Field.ExtraWeight -> extra; Field.Time -> sec; else -> null } }
        assertTrue("held longer", plank.isPr(plankSet(0.0, 61.0)))
        assertTrue("no extra weight counts as 0", plank.isPr(plankSet(null, 61.0)))
        assertFalse(plank.isPr(plankSet(0.0, 60.0)))
        assertTrue("heavier than ever", plank.isPr(plankSet(12.0, 5.0)))
        assertFalse("not again, after the same hold earlier today", plank.isPr(plankSet(0.0, 61.0), earlier = listOf(plankSet(0.0, 61.0)!!)))

        val carryFields = ExerciseKind.WeightDistance.fields
        val carry = PrIndex.of(listOf(entry("Carry", weight = 24.0, distanceM = 32.0)), carryFields)
        assertTrue(carry.isPr(PrIndex.effort(carryFields) { f -> mapOf(Field.Weight to 24.0, Field.DistanceM to 40.0)[f] }))
        assertFalse(carry.isPr(PrIndex.effort(carryFields) { f -> mapOf(Field.Weight to 20.0, Field.DistanceM to 32.0)[f] }))

        assertNull("rowing longer is not a record", PrIndex.amountField(listOf(Field.DistanceKM, Field.Time)))
    }

    @Test fun `the record sets of a workout, for the history and the workout screen`() {
        val fields = listOf(Field.Weight, Field.Reps)
        val before = (1..3).map { Entry(workout = "W", start = 1, exercise = "Lat Pulldown", weight = 57.0, reps = 8) }
        fun set(id: Long, reps: Int, at: Long?, warmup: Boolean = false) =
            dev.johboh.workouttracker.domain.model.SSet(id, dev.johboh.workouttracker.domain.model.SetValues(weight = 57.0, reps = reps), warmup = warmup, checkedAt = at)
        fun session(vararg sets: dev.johboh.workouttracker.domain.model.SSet) = dev.johboh.workouttracker.domain.model.Session(
            clientId = "c", name = "Day C", startedAt = 2, bodyweight = 80.0,
            blocks = listOf(dev.johboh.workouttracker.domain.model.SBlock(1, dev.johboh.workouttracker.domain.model.BlockType.Exercise,
                exercises = listOf(dev.johboh.workouttracker.domain.model.SExercise(2, "Lat Pulldown", fields, sets = sets.toList())))),
        )
        val indexes = mapOf("Lat Pulldown" to PrIndex.of(before, fields))
        // 57 x 10 three times after 57 x 8: the first is the record, the others only equal it.
        assertEquals(setOf(3L), PrIndex.recordSets(session(set(3, 10, 100), set(4, 10, 200), set(5, 10, 300)), indexes, ticked = false))
        // Ticked out of order: the first one done is the record.
        assertEquals(setOf(5L), PrIndex.recordSets(session(set(3, 10, 300), set(4, 9, 200), set(5, 10, 100)), indexes, ticked = false))
        // A logged workout without tick times: in order. Warm-ups never count.
        assertEquals(setOf(4L), PrIndex.recordSets(session(set(3, 12, null, warmup = true), set(4, 9, null), set(5, 9, null)), indexes, ticked = false))
        // In progress: only what is ticked off.
        assertEquals(setOf(4L), PrIndex.recordSets(session(set(3, 12, null), set(4, 9, 100)), indexes, ticked = true))
        // History not loaded (no index): no records.
        assertEquals(emptySet<Long>(), PrIndex.recordSets(session(set(3, 12, 100)), emptyMap(), ticked = false))
        // Never done before: the first set done is a record, then only what beats it.
        val first = mapOf("Lat Pulldown" to PrIndex.of(emptyList(), fields))
        assertEquals(setOf(4L, 3L), PrIndex.recordSets(session(set(3, 12, 200), set(4, 10, 100), set(5, 12, 300)), first, ticked = true))
    }
}
