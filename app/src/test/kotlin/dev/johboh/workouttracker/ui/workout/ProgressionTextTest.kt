package dev.johboh.workouttracker.ui.workout

import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.session.Progression.Suggestion
import org.junit.Assert.assertEquals
import org.junit.Test

class ProgressionTextTest {
    private fun text(field: Field, step: Double?, vararg to: Double) =
        progressionText(Suggestion(1, field, to.withIndex().associate { (i, v) -> i.toLong() to v }, times = 4, step = step))

    @Test fun `says why, and what to try`() {
        assertEquals("Same weight 4 times: try 33.5 kg", text(Field.Weight, 2.5, 33.5, 33.5, 33.5))
        assertEquals("Same weight 4 times: add 2.5 kg to each set", text(Field.Weight, 2.5, 22.5, 26.5))
        assertEquals("Same weight 4 times: try 11 · 23.5 kg", text(Field.Weight, null, 11.0, 23.5))
        assertEquals("Same weight 4 times: try 7.5 kg", text(Field.ExtraWeight, 2.5, 7.5))
        assertEquals("Same reps 4 times: try 11 reps", text(Field.Reps, 1.0, 11.0, 11.0))
        assertEquals("Same reps 4 times: add 1 rep to each set", text(Field.Reps, 1.0, 11.0, 9.0))
        assertEquals("Same time 4 times: try 0:50", text(Field.Time, 5.0, 50.0))
    }
}
