package dev.johboh.workouttracker.ui

import dev.johboh.workouttracker.data.db.ExerciseEntity
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.ui.blocks.PadOrder
import dev.johboh.workouttracker.ui.blocks.PickFor
import dev.johboh.workouttracker.ui.blocks.PickerArgs
import dev.johboh.workouttracker.ui.blocks.PadTarget
import dev.johboh.workouttracker.ui.blocks.parseDuration
import dev.johboh.workouttracker.ui.common.PadBuffer
import dev.johboh.workouttracker.ui.common.PadKey
import dev.johboh.workouttracker.ui.common.Values
import dev.johboh.workouttracker.ui.picker.ExerciseSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorLogicTest {
    private fun PadBuffer.keys(vararg k: PadKey) = k.fold(this) { b, key -> b.press(key) }
    private fun d(n: Int) = PadKey.Digit(n)

    @Test fun `the first key replaces the value and then digits append`() {
        val b = PadBuffer.of(Field.Weight, 60.0).keys(d(7), d(2), PadKey.Dot, d(5))
        assertEquals(72.5, b.value)
    }

    @Test fun `decimals allow one dot and two places, none for reps`() {
        assertEquals(1.25, PadBuffer.of(Field.Weight, null).keys(d(1), PadKey.Dot, PadKey.Dot, d(2), d(5), d(9)).value)
        assertEquals(0.5, PadBuffer.of(Field.DistanceKM, 2.0).keys(PadKey.Dot, d(5)).value)
        assertEquals(12.0, PadBuffer.of(Field.Reps, 8.0).keys(d(1), PadKey.Dot, d(2)).value)
    }

    @Test fun `time is typed from the right`() {
        val b = PadBuffer.of(Field.Time, 45.0).keys(d(1), d(3), d(0))
        assertEquals(90.0, b.value)
        assertEquals("1:30", PadBuffer.display(b))
        assertEquals(3600.0, PadBuffer.of(Field.Time, null).keys(d(1), d(0), d(0), d(0), d(0)).value)
        assertEquals("130", PadBuffer.secondsToDigits(90))
    }

    @Test fun `a time can be typed with colons between its parts`() {
        fun typed(vararg k: PadKey) = PadBuffer.of(Field.Time, 120.0).keys(*k)
        val colon = PadKey.Dot
        assertEquals(270.0, typed(d(4), colon, d(3), d(0)).value)
        assertEquals("4:30", PadBuffer.display(typed(d(4), colon, d(3), d(0))))
        assertEquals("45:00", PadBuffer.display(typed(d(4), d(5), colon)))
        assertEquals(3723.0, typed(d(1), colon, d(2), colon, d(3)).value)
        // A third colon, two in a row and a third digit after one are ignored.
        assertEquals(3723.0, typed(d(1), colon, colon, d(2), colon, d(3), colon).value)
        assertEquals(90.0, typed(d(1), colon, d(3), d(0), d(9)).value)
        // First key: a new time, as for the decimal point.
        assertEquals(45.0, typed(colon, d(4), d(5)).value)
        assertEquals("0:45", PadBuffer.display(typed(colon, d(4), d(5))))
        // Backspace takes the colon away again, and digits fill from the right.
        assertEquals(13.0, typed(d(1), colon, PadKey.Back, d(3)).value)
        // The key's label follows the field.
        assertEquals(":", Values.padSeparator(Field.Time))
        assertEquals(".", Values.padSeparator(Field.Weight))
        assertEquals("", Values.padSeparator(Field.Reps))
    }

    @Test fun `a pace is minutes and seconds, shown and typed`() {
        val f = Field.TimePer500
        assertEquals(listOf("2:06", "1:59.6", ""), listOf(126.0, 119.6, null).map { Values.format(f, it) })
        val empty = PadBuffer.of(f, null)
        assertEquals("", PadBuffer.display(empty))
        val typed = empty.keys(d(2), d(0), d(6))
        assertEquals(126.0, typed.value)
        assertEquals("2:06", PadBuffer.display(typed))
        assertEquals(126.0, empty.keys(d(2), PadKey.Dot, d(0), d(6)).value)
        assertEquals("2:05", PadBuffer.display(PadBuffer.of(f, 126.0).keys(PadKey.Minus)))
        // The tenths of an imported one stay, until something else is typed.
        val tenths = PadBuffer.of(f, 119.6)
        assertEquals(119.6, tenths.value!!, 1e-9)
        assertEquals("1:59.6", PadBuffer.display(tenths))
        assertEquals("2:00.6", PadBuffer.display(tenths.keys(PadKey.Plus)))
        assertEquals("2:00", PadBuffer.display(tenths.keys(PadKey.Plus, PadKey.Dot, d(9), PadKey.Back)))
        assertEquals(125.0, tenths.keys(d(2), d(0), d(5)).value)
        assertEquals(":", Values.padSeparator(f))
    }

    @Test fun `steppers, backspace and clear`() {
        assertEquals(62.5, PadBuffer.of(Field.Weight, 60.0).keys(PadKey.Plus).value)
        assertEquals(0.0, PadBuffer.of(Field.Reps, 0.0).keys(PadKey.Minus).value)
        assertEquals(50.0, PadBuffer.of(Field.Time, 45.0).keys(PadKey.Plus).value)
        assertNull(PadBuffer.of(Field.Weight, 60.0).keys(PadKey.Back).value)
        assertEquals(6.0, PadBuffer.of(Field.Weight, null).keys(d(6), d(5), PadKey.Back).value)
        assertNull(PadBuffer.of(Field.Weight, 60.0).keys(d(5), PadKey.Clear).value)
    }

    @Test fun `values format without noise`() {
        assertEquals("60", Values.number(60.0))
        assertEquals("62.5", Values.number(62.5))
        assertEquals("0.1", Values.number(0.1 + 0.0000000001))
        assertEquals("1:02:03", Values.duration(3723))
        assertEquals("60 kg × 8", Values.describe(SetValues(weight = 60.0, reps = 8), ExerciseKind.WeightReps.fields))
        assertEquals("+5 kg × 6", Values.describe(SetValues(extraWeight = 5.0, reps = 6), ExerciseKind.BodyweightReps.fields))
        assertEquals("8 reps", Values.describe(SetValues(extraWeight = 0.0, reps = 8), ExerciseKind.BodyweightReps.fields))
        assertEquals("0:45", Values.describe(SetValues(timeSec = 45), ExerciseKind.BodyweightTime.fields))
        val row = SetValues(distanceKM = 5.0, timeSec = 1196, rpm = 26.0, timePer500 = 119.6, calories = 260.0, heartRate = 158.0)
        assertEquals("5 km · 19:56 · 1:59.6 /500m · 26 rpm · 260 kcal · 158 bpm", Values.describe(row, ExerciseKind.CardioMachine.fields))
        assertEquals("only what was filled in", "5 km · 19:56", Values.describe(row.copy(rpm = 0.0, timePer500 = 0.0, calories = 0.0, heartRate = null), ExerciseKind.CardioMachine.fields))
        assertEquals(listOf("2:00", "2:03.4", "1:59.9"), listOf(119.96, 123.4, 119.9).map(Values::pace))
    }

    @Test fun `intervals parse as seconds or minutes and seconds`() {
        assertEquals(90, parseDuration("90"))
        assertEquals(90, parseDuration("1:30"))
        assertEquals(3600, parseDuration("1:00:00"))
        assertNull(parseDuration("0"))
        assertNull(parseDuration("1:x"))
        assertNull(parseDuration(""))
    }

    @Test fun `a short date has its year when it is about a year back or more`() {
        val utc = java.time.ZoneOffset.UTC
        val today = java.time.LocalDate.of(2026, 12, 23)
        fun short(date: String) = java.time.LocalDate.parse(date).atTime(8, 45).toInstant(utc).toEpochMilli().let {
            dev.johboh.workouttracker.ui.common.Formats.shortDay(it, today, utc) to dev.johboh.workouttracker.ui.common.Formats.whenShort(it, today, utc)
        }
        assertEquals("19 Jan 2022" to "19 Jan 2022", short("2022-01-19"))
        assertEquals("23 Jan 2026" to "23 Jan 2026", short("2026-01-23"))
        assertEquals("24 Jan" to "24 Jan", short("2026-01-24"))
        assertEquals("23 Dec" to "08:45", short("2026-12-23"))
    }

    @Test fun `rpm, 500m pace, kcal and bpm cells only once used or asked for`() {
        val rower = ExerciseRef("Rowing", ExerciseKind.CardioMachine.fields)
        val s = SessionOps.addExerciseBlock(SessionFactory.empty("c", "W", 0, 72.0), rower, List(2) { SetValues(rpm = 0.0) })
        fun ex(x: Session) = x.blocks[0].exercises[0]
        val set = ex(s).sets[0].id
        assertEquals(listOf(Field.DistanceKM, Field.Time), Values.inputFields(ex(s), live = true))
        assertEquals("rpm, /500m, kcal, bpm", Values.hiddenLabel(ex(s)))

        // A value (typed, or filled by the rower) shows its cell, in every set; clearing it keeps the cell.
        val used = SessionOps.setFields(s, set, listOf(Field.Rpm), SetValues(rpm = 24.0))
        assertEquals(listOf(Field.DistanceKM, Field.Rpm, Field.Time), Values.inputFields(ex(used), live = true))
        val cleared = SessionOps.setValue(used, set, Field.Rpm, null)
        assertTrue(Field.Rpm in Values.inputFields(ex(cleared), live = true))

        val all = SessionOps.showAllFields(s, ex(s).id)
        assertEquals(rower.fields, Values.inputFields(ex(all), live = true))
        assertNull(Values.hiddenLabel(ex(all)))
        // Planning (the editor) never has them.
        assertEquals(listOf(Field.DistanceKM, Field.Time), Values.inputFields(ex(all), live = false))
    }

    @Test fun `Next walks the sets of an exercise, and the round of a circuit`() {
        val bench = ExerciseRef("Bench Press", ExerciseKind.WeightReps.fields)
        val plank = ExerciseRef("Plank", ExerciseKind.BodyweightTime.fields)
        var s = SessionFactory.empty("c", "W", 0, 72.0)
        s = SessionOps.addExerciseBlock(s, bench, List(2) { SetValues() })
        s = SessionOps.addRoundBlock(s, BlockType.Circuit, listOf(bench, plank), rounds = 2)
        val ex = s.blocks[0].exercises[0]
        val first = PadTarget(ex.sets[0].id, Field.Weight)
        assertEquals(PadTarget(ex.sets[0].id, Field.Reps), PadOrder.next(s, first, live = false))
        assertEquals(PadTarget(ex.sets[1].id, Field.Weight), PadOrder.next(s, PadTarget(ex.sets[0].id, Field.Reps), live = false))
        assertNull(PadOrder.next(s, PadTarget(ex.sets[1].id, Field.Reps), live = false))

        val c = s.blocks[1]
        val r2 = PadOrder.cells(s, PadTarget(c.exercises[0].sets[1].id, Field.Weight), live = false)
        // Round 2: bench weight, reps, then plank extra weight and time (no bodyweight input).
        assertEquals(
            listOf(
                PadTarget(c.exercises[0].sets[1].id, Field.Weight), PadTarget(c.exercises[0].sets[1].id, Field.Reps),
                PadTarget(c.exercises[1].sets[1].id, Field.ExtraWeight), PadTarget(c.exercises[1].sets[1].id, Field.Time),
            ),
            r2,
        )
    }

    private fun ex(name: String, type: String = "strength", equipment: String? = null, logged: Int = 0, deprecated: Boolean = false) =
        ExerciseEntity(
            name = name, type = type, categories = listOf("Chest"), muscles = emptyList(), fields = listOf("weight", "reps"),
            volumeFactor = 1, loggedWorkouts = logged, present = true, deprecated = deprecated, equipment = equipment,
        )

    @Test fun `search matches the name, accents and punctuation ignored, deprecated hidden`() {
        val lib = listOf(
            ex("Pull-Up", equipment = "bodyweight"),
            ex("Hip Thrust", equipment = "barbell"),
            ex("Wall Ball (Deprecated, not in use)", deprecated = true),
            ex("Rowing (Machine)", type = "cardio"),
        )
        fun names(f: ExerciseSearch.Filter) = ExerciseSearch.apply(lib, emptyMap(), f).map { it.name }
        assertEquals(emptyList<String>(), names(ExerciseSearch.Filter(query = "hoftlyft")))
        assertEquals(listOf("Hip Thrust"), names(ExerciseSearch.Filter(query = "thrüst hip")))
        assertEquals(listOf("Pull-Up"), names(ExerciseSearch.Filter(query = "pull up")))
        assertEquals(emptyList<String>(), names(ExerciseSearch.Filter(query = "wall ball")))
        assertEquals(listOf("Rowing (Machine)"), names(ExerciseSearch.Filter(type = "cardio")))
        assertEquals(listOf("Hip Thrust"), names(ExerciseSearch.Filter(equipment = "barbell")))
    }

    @Test fun `search finds an exercise by another name, and apostrophes do not matter`() {
        val lib = listOf(ex("Farmer's Walk").copy(aliases = listOf("Farmer's Carry", "Heavy Walk")), ex("Suitcase Carry"))
        fun names(q: String) = ExerciseSearch.apply(lib, emptyMap(), ExerciseSearch.Filter(query = q)).map { it.name }
        for (q in listOf("farmers walk", "farmer’s", "farmers carry", "heavy")) assertEquals(q, listOf("Farmer's Walk"), names(q))
        assertEquals(emptyList<String>(), names("heavy carry"))      // words of two names
        assertEquals(2, names("carry").size)
    }

    @Test fun `most used puts this app's history first, then the library's own count`() {
        val lib = listOf(ex("A", logged = 50), ex("B", logged = 1), ex("C", logged = 0))
        val order = ExerciseSearch.apply(lib, mapOf("C" to 3), ExerciseSearch.Filter()).map { it.name }
        assertEquals(listOf("C", "A", "B"), order)
        assertEquals(listOf("A", "B", "C"), ExerciseSearch.apply(lib, mapOf("C" to 3), ExerciseSearch.Filter(order = ExerciseSearch.Order.Name)).map { it.name })
    }

    @Test fun `Similar lists exercises that work the same main muscles, most alike first`() {
        val lib = listOf(ex("Bench Press"), ex("Push-Up"), ex("Dumbbell Press"), ex("Squat"), ex("Chest Machine Run", type = "cardio"))
        val m = mapOf(
            "Bench Press" to ExerciseSearch.Muscles("strength", listOf("Chest", "Triceps", "Front Deltoids"), similar = listOf("Dumbbell Press")),
            "Dumbbell Press" to ExerciseSearch.Muscles("strength", listOf("Chest", "Triceps", "Front Deltoids")),
            "Push-Up" to ExerciseSearch.Muscles("strength", listOf("Triceps", "Chest"), listOf("Abs")),
            "Squat" to ExerciseSearch.Muscles("strength", listOf("Quads", "Glutes")),
            "Chest Machine Run" to ExerciseSearch.Muscles("cardio", listOf("Chest")),
        )
        val alike = ExerciseSearch.similarTo("Bench Press", lib) { m.getValue(it.name) }
        // Not itself, not other muscles, not another type.
        assertEquals(setOf("Dumbbell Press", "Push-Up"), alike.keys)
        fun names(f: ExerciseSearch.Filter) = ExerciseSearch.apply(lib, mapOf("Push-Up" to 9), f, alike).map { it.name }
        // The same muscles and named similar beats a partial match, even one used more.
        assertEquals(listOf("Dumbbell Press", "Push-Up"), names(ExerciseSearch.Filter(similar = true)))
        assertEquals(listOf("Push-Up"), names(ExerciseSearch.Filter(similar = true, query = "push")))
        // Off: the whole library as usual.
        assertEquals(5, names(ExerciseSearch.Filter()).size)
        assertEquals(emptyMap<String, Double>(), ExerciseSearch.similarTo("Not There", lib) { m.getValue(it.name) })
    }

    @Test fun `the picker is told which exercise Change exercise changes`() {
        val bench = ExerciseRef("Bench Press", ExerciseKind.WeightReps.fields)
        val s = SessionOps.addExerciseBlock(SessionFactory.empty("c", "W", 0, 72.0), bench, List(2) { SetValues() })
        val id = s.blocks[0].exercises[0].id
        assertEquals("Bench Press", PickerArgs.of(PickFor.Change(id), s).similarTo)
        assertEquals(false, PickerArgs.of(PickFor.Change(id), s).multi)
        // Adding: what the workout has, for Smart shuffle.
        assertEquals(
            PickerArgs("Add exercises", true, null, listOf("Bench Press"), "t9", skipRecent = false),
            PickerArgs.of(PickFor.Exercises, s.copy(templateId = "t9"), skipRecent = false),
        )
    }
}
