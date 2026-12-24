package dev.johboh.workouttracker.ui.lucky

import dev.johboh.workouttracker.data.lucky.Lucky
import dev.johboh.workouttracker.data.lucky.LuckyDto
import dev.johboh.workouttracker.data.lucky.LuckyPickDto
import dev.johboh.workouttracker.data.lucky.LuckyRequest
import dev.johboh.workouttracker.data.lucky.LuckyRowingDto
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LuckyControllerTest {

    /** A fake POST /lucky: the row (unless avoided) and the kept names, then fresh ones not excluded. */
    private class FakeServer {
        val requests = mutableListOf<LuckyRequest>()
        var offline = false
        private val pool = listOf("Barbell Curl", "Step-Up", "Plank", "Lat Pulldown", "Arnold Press", "Squat", "Dead Bug", "Ring Dip")
        private val rows = listOf(5.0, 3.0, 4.0, 2.0, 6.0)

        suspend fun generate(r: LuckyRequest): ApiResult<LuckyDto> {
            requests += r
            if (offline) return ApiResult.Offline(java.io.IOException("off"))
            val km = r.rowingKm ?: rows.firstOrNull { it !in r.avoidRowingKm } ?: 5.0
            val seedShift = (r.seed ?: 0) % 3
            val fresh = pool.drop(seedShift).filter { it !in r.keep && it !in r.exclude && it !in r.avoid }
            val names = r.keep + fresh.take(r.count - r.keep.size)
            return ApiResult.Ok(dto(km, names, r.rowingKm != null), 200)
        }

        fun dto(km: Double, names: List<String>, kept: Boolean) = LuckyDto(
            note = "Generated",
            blocks = listOf(block("Rowing (Machine)", TSet(distanceKM = km, comment = "Last time"))) +
                names.map { block(it, TSet(weight = 10.0, reps = 10)) },
            rowing = LuckyRowingDto("Rowing (Machine)", km, if (kept) "Kept" else "$km km steady"),
            picks = names.map { LuckyPickDto(it, reason = "why $it", plan = "plan $it", familiar = if (it == "Plank") Lucky.NEW else Lucky.REGULAR) },
        )

        private fun block(name: String, set: TSet) = TBlock(BlockType.Exercise, exercises = listOf(TExercise(name, sets = listOf(set, set))))
    }

    private val server = FakeServer()
    private var seeds = 0

    private fun kotlinx.coroutines.test.TestScope.controller() =
        LuckyController(server::generate, CoroutineScope(StandardTestDispatcher(testScheduler)), seed = { ++seeds })

    @Test fun `opening asks for the best combination, with familiarity and count only`() = runTest {
        val c = controller()
        c.open(); advanceUntilIdle()
        assertEquals(LuckyRequest(70, 4), server.requests.single())
        val w = c.state.value.workout!!
        assertEquals(5.0, w.row!!.distanceKm, 0.0)
        assertEquals(listOf("Barbell Curl", "Step-Up", "Plank", "Lat Pulldown"), w.names)
        assertEquals("why Step-Up", w.picks[1].reason)
        assertEquals(listOf("Rowing (Machine)", "Barbell Curl", "Step-Up", "Plank", "Lat Pulldown"), w.template().blocks.map { it.exercises.single().exercise })
        assertTrue(w.template().fixed)
        assertNull(c.state.value.working)
    }

    @Test fun `replacing keeps the others in place and remembers every replaced one`() = runTest {
        val c = controller()
        c.open(); advanceUntilIdle()
        c.replace(1); advanceUntilIdle()
        assertEquals(
            LuckyRequest(70, 4, keep = listOf("Barbell Curl", "Plank", "Lat Pulldown"), exclude = listOf("Step-Up"), rowingKm = 5.0, seed = 1),
            server.requests.last(),
        )
        // The server put the new one last; on screen it takes Step-Up's place.
        assertEquals(listOf("Barbell Curl", "Arnold Press", "Plank", "Lat Pulldown"), c.state.value.workout!!.names)
        // The kept row keeps its first reason, not "Kept".
        assertEquals("5.0 km steady", c.state.value.workout!!.row!!.reason)

        c.replace(3); advanceUntilIdle()
        assertEquals(listOf("Step-Up", "Lat Pulldown"), server.requests.last().exclude)
        assertEquals(listOf("Barbell Curl", "Arnold Press", "Plank"), server.requests.last().keep)
        assertEquals(listOf("Barbell Curl", "Arnold Press", "Plank", "Squat"), c.state.value.workout!!.names)
    }

    @Test fun `shuffle avoids the current exercises and forgets the replaced ones`() = runTest {
        val c = controller()
        c.open(); advanceUntilIdle()
        c.replace(0); advanceUntilIdle()
        c.shuffle(); advanceUntilIdle()
        val shuffle = server.requests.last()
        assertEquals(listOf("Arnold Press", "Step-Up", "Plank", "Lat Pulldown"), shuffle.avoid)
        assertTrue(shuffle.exclude.isEmpty() && shuffle.keep.isEmpty() && shuffle.seed != null)
        assertEquals(listOf("Squat", "Dead Bug", "Ring Dip"), c.state.value.workout!!.names)
        c.replace(0); advanceUntilIdle()
        assertEquals(listOf("Squat"), server.requests.last().exclude)
    }

    @Test fun `another distance keeps every exercise and avoids each distance had so far`() = runTest {
        val c = controller()
        c.open(); advanceUntilIdle()
        val names = c.state.value.workout!!.names
        c.anotherRow(); advanceUntilIdle()
        assertEquals(LuckyRequest(70, 4, keep = names, avoidRowingKm = listOf(5.0), seed = 1), server.requests.last())
        assertEquals(3.0, c.state.value.workout!!.row!!.distanceKm, 0.0)
        assertEquals(names, c.state.value.workout!!.names)
        c.anotherRow(); advanceUntilIdle()
        assertEquals(listOf(5.0, 3.0), server.requests.last().avoidRowingKm)
        assertEquals(4.0, c.state.value.workout!!.row!!.distanceKm, 0.0)
    }

    @Test fun `the slider and the count generate again from scratch`() = runTest {
        val c = controller()
        c.open(); advanceUntilIdle()
        c.replace(0); advanceUntilIdle()
        c.setFamiliarity(42)
        assertEquals(40, c.state.value.familiarity)
        assertEquals(2, server.requests.size) // not while dragging
        c.familiarityDone(); advanceUntilIdle()
        assertEquals(LuckyRequest(40, 4), server.requests.last())
        c.setCount(6); advanceUntilIdle()
        assertEquals(LuckyRequest(40, 6), server.requests.last())
        assertEquals(6, c.state.value.workout!!.picks.size)
        c.replace(0); advanceUntilIdle()
        assertEquals(1, server.requests.last().exclude.size) // the earlier replace was forgotten
    }

    @Test fun `offline gives an error without a workout, a notice with one, and a failed replace is not remembered`() = runTest {
        val c = controller()
        server.offline = true
        c.open(); advanceUntilIdle()
        assertTrue(c.state.value.error!!.contains("Can't reach the server"))
        server.offline = false
        c.retry(); advanceUntilIdle()
        assertNull(c.state.value.error)
        server.offline = true
        c.replace(2); advanceUntilIdle()
        assertTrue(c.state.value.message!!.contains("Can't reach the server"))
        assertEquals("Plank", c.state.value.workout!!.names[2])
        server.offline = false
        c.replace(1); advanceUntilIdle()
        assertEquals(listOf("Step-Up"), server.requests.last().exclude)
    }

    @Test fun `the request leaves out what is empty`() {
        assertEquals("""{"familiarity":70,"count":4}""", LuckyRequest(70, 4).json().toString())
        assertEquals(
            """{"familiarity":70,"count":4,"keep":["A"],"exclude":["B"],"rowing_km":5.0,"seed":7}""",
            LuckyRequest(70, 4, keep = listOf("A"), exclude = listOf("B"), rowingKm = 5.0, seed = 7).json().toString(),
        )
        assertEquals(
            """{"familiarity":70,"count":4,"avoid":["A"],"avoid_rowing_km":[5.0,3.0],"seed":1}""",
            LuckyRequest(70, 4, avoid = listOf("A"), avoidRowingKm = listOf(5.0, 3.0), seed = 1).json().toString(),
        )
    }

    @Test fun `the familiarity text rounds like the server (half to even)`() {
        assertEquals("1 of 4 new or not done for a while", Lucky.familiarityText(4, 70))
        assertEquals("2 of 5 new or not done for a while", Lucky.familiarityText(5, 50)) // 2.5 -> 2
        assertEquals("4 of 5 new or not done for a while", Lucky.familiarityText(5, 10)) // 4.5 -> 4
        assertEquals("Only exercises you do regularly", Lucky.familiarityText(5, 90)) // 0.5 -> 0
        assertEquals("Only exercises you do regularly", Lucky.familiarityText(4, 100))
        assertEquals("All new or not done for a while", Lucky.familiarityText(6, 0))
    }

    @Test fun `the server's answer parses, with its picks and the row matched to their blocks`() {
        val json = """{"name":"I feel lucky","note":"Generated","fixed":true,"extra":1,
            "blocks":[{"type":"exercise","exercises":[{"exercise":"Rowing (Machine)","sets":[{"distanceKM":5.0,"time":"00:21:10","comment":"Last time 21:10 at 5 km"}]}]},
                      {"type":"exercise","exercises":[{"exercise":"Barbell Curl","sets":[{"weight":37.5,"reps":10}]}]}],
            "rowing":{"exercise":"Rowing (Machine)","distance_km":5,"reason":"5 km steady"},
            "picks":[{"exercise":"Barbell Curl","kept":false,"reason":"Biceps","plan":"Heavier","familiar":"done_before","last_done":"2026-11-19T05:06:22+01:00","primary_muscles":["Biceps"],"secondary_muscles":[]}],
            "muscles":{"primary":["Biceps"],"secondary":[],"body":"/body.svg?primary=Biceps&kind=strength"},
            "params":{"count":4},"short":"Only 1 fits"}"""
        val dto = ApiClient.responseJson.decodeFromString(LuckyDto.serializer(), json)
        val w = Lucky.of(dto, 4)
        assertEquals("Last time 21:10 at 5 km", w.row!!.block.exercises.single().sets.single().comment)
        assertEquals(Lucky.DONE_BEFORE, w.picks.single().familiar)
        assertEquals("Heavier", w.picks.single().plan)
        assertEquals("/body.svg?primary=Biceps&kind=strength", w.body)
        assertEquals("Only 1 fits", w.short)
        // Save as my workout: a normal template, valid for PUT /templates.
        val saved = w.template(name = "I feel lucky 12 Dec", fixed = false)
        assertEquals("I feel lucky 12 Dec", saved.name)
        assertEquals(listOf("Rowing (Machine)", "Barbell Curl"), saved.blocks.map { it.exercises.single().exercise })
        assertEquals(emptyList<String>(), dev.johboh.workouttracker.domain.template.TemplateValidator.validate(saved))
    }
}
