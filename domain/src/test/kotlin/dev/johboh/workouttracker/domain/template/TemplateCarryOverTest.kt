package dev.johboh.workouttracker.domain.template

import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.session.Swap
import kotlinx.serialization.Serializable
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class TemplateCarryOverTest {
    @Serializable
    private data class Case(val template: Template, val layout: List<TBlock>, val update: String, val swaps: List<Swap>, val blocks: List<TBlock>?)

    /** carry-over.json: random workouts, with what the server's own code makes of the template. */
    @Test fun `the same as the server does`() {
        val text = checkNotNull(javaClass.getResource("/carry-over.json")).readText()
        val cases = DomainJson.template.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Case.serializer()), text)
        assertTrue(cases.size >= 100)
        cases.forEachIndexed { i, c ->
            assertEquals("case $i: $c", c.blocks, TemplateCarryOver.apply(c.template, c.layout, TemplateUpdate.of(c.update), c.swaps))
        }
    }

    private fun squat(vararg sets: TSet) = listOf(TBlock(BlockType.Exercise, exercises = listOf(TExercise("Squat", sets = sets.toList()))))

    @Test fun `done sets take their values, skipped ones keep the plan`() {
        val t = Template("Legs", blocks = squat(TSet(weight = 60.0, reps = 5), TSet(weight = 60.0, reps = 5)))
        val done = squat(TSet(weight = 62.5, reps = 4, done = true), TSet(weight = 70.0, reps = 5, done = false))
        assertEquals(squat(TSet(weight = 62.5, reps = 4), TSet(weight = 60.0, reps = 5)), TemplateCarryOver.apply(t, done, TemplateUpdate.Values))
        assertNull(TemplateCarryOver.apply(t, done, TemplateUpdate.None))
        assertNull(TemplateCarryOver.apply(t.copy(fixed = true), done, TemplateUpdate.Values))
    }
}
