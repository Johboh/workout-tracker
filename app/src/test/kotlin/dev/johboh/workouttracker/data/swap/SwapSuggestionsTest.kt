package dev.johboh.workouttracker.data.swap

import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.session.ExerciseLookup
import dev.johboh.workouttracker.domain.session.SessionFactory
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SwapSuggestionsTest {
    private val lookup = ExerciseLookup { ExerciseRef(it, emptyList()) }

    @Test fun `the request names the exercise, the template and every other exercise once`() {
        val t = Template(
            name = "Day A",
            blocks = listOf(
                TBlock(BlockType.Exercise, exercises = listOf(TExercise("Rowing (Machine)", sets = listOf(TSet(distanceKM = 2.0))))),
                TBlock(BlockType.Exercise, exercises = listOf(TExercise("Romanian Deadlift", sets = listOf(TSet(reps = 8))))),
                TBlock(BlockType.Circuit, rounds = 1, exercises = listOf(TExercise("Squat", sets = listOf(TSet(reps = 5))), TExercise("Rowing (Machine)", sets = listOf(TSet(distanceKM = 1.0))))),
            ),
        )
        val s = SessionFactory.fromTemplate(t, "t1", "c", 0, 72.0, lookup)
        val rdl = s.blocks[1].exercises[0].id
        val r = SwapSuggestions.request(s, rdl, shown = listOf("Kettlebell Swing"))!!
        assertEquals(SwapRequest("Romanian Deadlift", "t1", listOf("Rowing (Machine)", "Squat"), listOf("Kettlebell Swing"), 3), r)
        assertEquals(
            """{"exercise":"Romanian Deadlift","template_id":"t1","workout":["Rowing (Machine)","Squat"],"exclude":["Kettlebell Swing"],"count":3}""",
            r.json().toString(),
        )
        // Not from a template: no template_id.
        assertEquals(false, "template_id" in SwapSuggestions.request(s.copy(templateId = null), rdl)!!.json())
        assertNull(SwapSuggestions.request(s, 999))
        // The workout editor: what was done today or yesterday may be offered too.
        val editing = SwapSuggestions.request(s, rdl, skipRecent = false)!!
        assertEquals(false, editing.skipRecent)
        assertEquals(JsonPrimitive(false), editing.json()["skip_recent"])
    }

    @Test fun `the server's answer is read, sets in the template format`() {
        val json = """{"exercise": "Romanian Deadlift", "options": [{"exercise": "Kettlebell Swing", "reason": "Glutes and lower back",
            "plan": "Heavier, 10 reps", "sets": [{"weight": 26, "reps": 10}, {"weight": 26.5, "reps": 10}], "familiar": "regular",
            "last_done": "2026-12-09T05:38:05+01:00", "also_in": "Day C", "primary_muscles": ["Glutes"], "secondary_muscles": ["Trapezius"]}],
            "avoided": {"workouts": ["Day B"], "recent": []}, "params": {"count": 3}}"""
        val dto = ApiClient.responseJson.decodeFromString(SwapDto.serializer(), json)
        val o = dto.options.single()
        assertEquals("Kettlebell Swing", o.exercise)
        assertEquals(listOf(TSet(weight = 26.0, reps = 10), TSet(weight = 26.5, reps = 10)), o.sets)
        assertEquals("Day C", o.alsoIn)
        assertEquals(listOf("Glutes"), o.primaryMuscles)
        assertNull(dto.short)
    }

    @Test fun `planned sets in a line`() {
        val kb = TSet(weight = 26.0, reps = 10)
        assertEquals("4 sets of 26 kg × 10", SwapSuggestions.setsSummary(List(4) { kb }))
        assertEquals(
            "1 warm-up, 2 sets of 60 kg × 10, 1 set of 67.5 kg × 8",
            SwapSuggestions.setsSummary(listOf(TSet(weight = 40.0, reps = 10, warmup = true), TSet(weight = 60.0, reps = 10), TSet(weight = 60.0, reps = 10), TSet(weight = 67.5, reps = 8))),
        )
        assertEquals("3 sets of 12 reps", SwapSuggestions.setsSummary(List(3) { TSet(reps = 12) }))
        assertEquals("1 set of +10 kg × 8", SwapSuggestions.setsSummary(listOf(TSet(extraWeight = 10.0, reps = 8))))
        assertEquals("1 set of 2 km · 8:00", SwapSuggestions.setsSummary(listOf(TSet(distanceKM = 2.0, time = "00:08:00"))))
        assertEquals("2 sets of 0:45", SwapSuggestions.setsSummary(List(2) { TSet(time = "00:00:45") }))
        assertEquals("3 sets", SwapSuggestions.setsSummary(List(3) { TSet() }))
        assertEquals("No sets planned", SwapSuggestions.setsSummary(emptyList()))
    }

    @Test fun `short is the server's sentence, or says how many fit`() {
        assertNull(SwapSuggestions.shortText(null, 3))
        assertNull(SwapSuggestions.shortText(JsonNull, 3))
        assertEquals("Only 2 fit", SwapSuggestions.shortText(JsonPrimitive("Only 2 fit"), 2))
        assertEquals("Only 1 option fits.", SwapSuggestions.shortText(buildJsonObject { put("asked", JsonPrimitive(3)) }, 1))
        assertEquals("Nothing else fits.", SwapSuggestions.shortText(JsonPrimitive(true), 0))
    }
}
