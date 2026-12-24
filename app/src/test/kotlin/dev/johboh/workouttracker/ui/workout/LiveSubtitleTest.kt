package dev.johboh.workouttracker.ui.workout

import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.ui.common.Formats
import dev.johboh.workouttracker.ui.common.Values
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveSubtitleTest {
    private val start = 1_000_000_000L
    private val min = 60_000L

    @Test fun `elapsed, sets done, and the estimated end`() {
        var s = Session(clientId = "c", name = "W", startedAt = start, bodyweight = 72.0)
        s = SessionOps.addExerciseBlock(s, ExerciseRef("A", ExerciseKind.WeightReps.fields), List(4) { SetValues() })
        s = SessionOps.tick(s, s.sets.first().id, start + 5 * min)
        val now = start + 6 * min
        val end = now + 3 * 150_000L
        assertEquals("${Values.elapsed(6 * min)} · 1 / 4 sets · ≈ ${Formats.time(end)}", liveSubtitle(s, now))
    }

    @Test fun `with nothing left there is no estimate, with no sets no count`() {
        val empty = Session(clientId = "c", name = "W", startedAt = start, bodyweight = 72.0)
        assertEquals(Values.elapsed(min), liveSubtitle(empty, start + min))
    }
}
