package dev.johboh.workouttracker.ui

import dev.johboh.workouttracker.domain.stats.Readiness
import dev.johboh.workouttracker.ui.muscles.readinessSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadinessSummaryTest {
    @Test fun `what is recovering, and the three rested longest`() {
        val long = listOf("Calves" to 20, "Lats" to 12, "Biceps" to 9, "Chest" to 8)
        assertEquals(
            "Recovering: Glutes, Quads · Rested longest: Calves, Lats, Biceps",
            readinessSummary(Readiness.View(listOf("Glutes", "Quads"), listOf("Abs"), long)),
        )
        assertEquals("Rested longest: Calves, Lats, Biceps", readinessSummary(Readiness.View(emptyList(), emptyList(), long)))
        assertEquals("Nothing is recovering", readinessSummary(Readiness.View(emptyList(), listOf("Abs"), emptyList())))
    }
}
