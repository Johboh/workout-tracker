package dev.johboh.workouttracker.domain.stats

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.stats.Muscles.Info
import dev.johboh.workouttracker.domain.stats.Muscles.SetFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusclesTest {
    private val library = mapOf(
        "Romanian Deadlift" to Info("strength", listOf("Glutes", "Hamstrings", "Lower Back"), listOf("Adductors", "Trapezius")),
        "Dumbbell Row" to Info("strength", listOf("Lats", "Trapezius"), listOf("Biceps", "Rear Deltoids"), volumeFactor = 2),
        "Dead Bug With Dumbbell" to Info("strength", listOf("Abs"), listOf("Hip Flexors")),
        "Rowing (Machine)" to Info("cardio", listOf("Lats", "Quads"), listOf("Glutes", "Biceps")),
        "Cat Cow" to Info("mobility", listOf("Lower Back"), emptyList()),
    )

    private fun of(vararg sets: SetFacts) = Muscles.of(sets.toList()) { library[it] }

    @Test fun `numbers count only strength working sets, volume factor and extra weight included`() {
        val w = of(
            SetFacts("Romanian Deadlift", warmup = true, weight = 40.0, reps = 10),
            SetFacts("Romanian Deadlift", warmup = false, weight = 80.0, reps = 8),
            SetFacts("Romanian Deadlift", warmup = false, weight = 80.0, reps = 8),
            SetFacts("Dumbbell Row", warmup = false, weight = 30.0, reps = 10),
            SetFacts("Dead Bug With Dumbbell", warmup = false, weight = null, reps = 10, extraWeight = 20.0),
            SetFacts("Rowing (Machine)", warmup = false, weight = null, reps = null),
            SetFacts("Cat Cow", warmup = false, weight = null, reps = 10),
        )
        // 2×80×8 + 30×10×2 + 20×10 = 1280 + 600 + 200
        assertEquals(Muscles.Totals(exercises = 5, sets = 4, reps = 36, volumeKg = 2080.0, heaviestKg = 80.0, averageKg = 2080.0 / 36), w.totals)
    }

    @Test fun `a muscle worked as primary is never also secondary, per kind`() {
        val w = of(
            SetFacts("Romanian Deadlift", false, 80.0, 8),
            SetFacts("Dumbbell Row", false, 30.0, 10),
            SetFacts("Rowing (Machine)", false, null, null),
        )
        assertEquals(listOf("Glutes", "Hamstrings", "Lower Back", "Lats", "Trapezius"), w.strength.primary)
        assertEquals(listOf("Adductors", "Biceps", "Rear Deltoids"), w.strength.secondary)
        // Cardio is its own figure: Glutes is secondary there even though strength works it as primary.
        assertEquals(Muscles.Group(listOf("Lats", "Quads"), listOf("Glutes", "Biceps")), w.cardio)
    }

    @Test fun `no cardio means no cardio figure, mobility is not drawn, unknown exercises are listed`() {
        val w = of(SetFacts("Cat Cow", false, null, 10), SetFacts("Mystery Lift", false, 50.0, 5))
        assertNull(w.cardio)
        assertEquals(Muscles.Group(emptyList(), emptyList()), w.strength)
        assertEquals(listOf("Mystery Lift"), w.notInLibrary)
        assertEquals(2, w.totals.exercises)
        assertEquals(0, w.totals.sets)
    }

    @Test fun `bodyweight only - no heaviest or average`() {
        val w = of(SetFacts("Dead Bug With Dumbbell", false, null, 10))
        assertEquals(10, w.totals.reps)
        assertNull(w.totals.heaviestKg)
        assertNull(w.totals.averageKg)
    }

    @Test fun `a template's planned sets`() {
        val t = Template(
            name = "T",
            blocks = listOf(
                TBlock(BlockType.Exercise, exercises = listOf(TExercise("Romanian Deadlift", sets = listOf(TSet(weight = 40.0, reps = 10, warmup = true), TSet(weight = 80.0, reps = 8))))),
            ),
        )
        assertEquals(
            listOf(SetFacts("Romanian Deadlift", true, 40.0, 10), SetFacts("Romanian Deadlift", false, 80.0, 8)),
            Muscles.facts(t),
        )
    }

    @Test fun `a workout in progress - the sets done, or every set`() {
        val t = Template(
            name = "T",
            blocks = listOf(
                TBlock(BlockType.Exercise, exercises = listOf(TExercise("Romanian Deadlift", sets = listOf(TSet(weight = 60.0, reps = 10), TSet(weight = 80.0, reps = 8))))),
            ),
        )
        val lookup = dev.johboh.workouttracker.domain.session.ExerciseLookup { dev.johboh.workouttracker.domain.model.ExerciseRef(it, emptyList()) }
        val fresh = dev.johboh.workouttracker.domain.session.SessionFactory.fromTemplate(t, null, "c", 0, 72.0, lookup)
        val first = fresh.blocks[0].exercises[0].sets[0].id
        val s = dev.johboh.workouttracker.domain.session.SessionOps.tick(fresh, first, 1_000)
        assertEquals(emptyList<SetFacts>(), Muscles.facts(fresh))
        assertEquals(listOf(SetFacts("Romanian Deadlift", false, 60.0, 10)), Muscles.facts(s))
        assertEquals(
            listOf(SetFacts("Romanian Deadlift", false, 60.0, 10), SetFacts("Romanian Deadlift", false, 80.0, 8)),
            Muscles.facts(s, all = true),
        )
    }
}
