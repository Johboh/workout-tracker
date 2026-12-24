package dev.johboh.workouttracker.ui.workout

import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.data.swap.SwapDto
import dev.johboh.workouttracker.data.swap.SwapOptionDto
import dev.johboh.workouttracker.data.swap.SwapRequest
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.session.ExerciseLookup
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SwapControllerTest {

    /** A fake POST /swap: the pool in order, without what is excluded, [SwapRequest.count] at a time. */
    private class FakeServer {
        val requests = mutableListOf<SwapRequest>()
        var offline = false
        var code: Int? = null
        var pool = listOf("Kettlebell Swing", "Stiff-Legged Deadlift", "B-stance Romanian Deadlift", "Good Morning", "Hip Thrust")

        suspend fun suggest(r: SwapRequest): ApiResult<SwapDto> {
            requests += r
            if (offline) return ApiResult.Offline(java.io.IOException("off"))
            code?.let { return ApiResult.HttpError(it, "HTTP $it", null) }
            val names = pool.filter { it !in r.exclude && it !in r.workout }.take(r.count)
            return ApiResult.Ok(
                SwapDto(
                    exercise = r.exercise,
                    options = names.map { SwapOptionDto(it, reason = "why $it", sets = listOf(TSet(weight = 20.0, reps = 10))) },
                    short = if (names.size < r.count) JsonPrimitive("Only ${names.size} fit") else null,
                ),
                200,
            )
        }
    }

    private val server = FakeServer()
    private val lookup = ExerciseLookup { ExerciseRef(it, emptyList()) }
    private val session = SessionFactory.fromTemplate(
        Template(
            name = "Day A",
            blocks = listOf(
                TBlock(BlockType.Exercise, exercises = listOf(TExercise("Squat", sets = listOf(TSet(reps = 5))))),
                TBlock(BlockType.Exercise, exercises = listOf(TExercise("Romanian Deadlift", sets = listOf(TSet(reps = 8), TSet(reps = 8))))),
            ),
        ),
        "t1", "c", 0, 72.0, lookup,
    )
    private val rdl = session.blocks[1].exercises[0]

    private fun TestScope.controller() = SwapController(server::suggest, CoroutineScope(StandardTestDispatcher(testScheduler)))

    @Test fun `opening asks for three, with the template and the other exercises`() = runTest {
        val c = controller()
        c.open(session, rdl.id)
        assertTrue(c.state.value!!.loading)
        advanceUntilIdle()
        assertEquals(SwapRequest("Romanian Deadlift", "t1", listOf("Squat"), emptyList(), 3), server.requests.single())
        val st = c.state.value!!
        assertEquals(rdl.id, st.exerciseId)
        assertEquals(listOf("Kettlebell Swing", "Stiff-Legged Deadlift", "B-stance Romanian Deadlift"), st.options.map { it.exercise })
        assertFalse(st.loading)
        assertFalse(st.exhausted)
        assertNull(st.short)
        assertEquals(0, st.doneSets)
    }

    @Test fun `show others leaves out every option shown so far and adds the new ones`() = runTest {
        val c = controller()
        c.open(session, rdl.id); advanceUntilIdle()
        c.showOthers(); advanceUntilIdle()
        assertEquals(listOf("Kettlebell Swing", "Stiff-Legged Deadlift", "B-stance Romanian Deadlift"), server.requests[1].exclude)
        val st = c.state.value!!
        assertEquals(5, st.options.size)
        assertEquals("Only 2 fit", st.short)
        assertTrue("fewer than asked for: nothing more to show", st.exhausted)
        c.showOthers(); advanceUntilIdle()
        assertEquals(2, server.requests.size)
    }

    @Test fun `done sets are counted, since the swap replaces them`() = runTest {
        val c = controller()
        c.open(SessionOps.tick(session, rdl.sets[0].id, 1_000), rdl.id); advanceUntilIdle()
        assertEquals(1, c.state.value!!.doneSets)
    }

    @Test fun `offline says so and can try again with the same request`() = runTest {
        val c = controller()
        server.offline = true
        c.open(session, rdl.id); advanceUntilIdle()
        assertTrue(c.state.value!!.error!!.contains("Can't reach the server"))
        assertTrue(c.state.value!!.options.isEmpty())
        server.offline = false
        c.retry(); advanceUntilIdle()
        assertNull(c.state.value!!.error)
        assertEquals(3, c.state.value!!.options.size)
        assertEquals(server.requests[0], server.requests[1])
    }

    @Test fun `an unknown exercise is 404 and there is nothing more to ask`() = runTest {
        val c = controller()
        server.code = 404
        c.open(session, rdl.id); advanceUntilIdle()
        val st = c.state.value!!
        assertEquals("Romanian Deadlift is not in the exercise library, so there is nothing to suggest.", st.error)
        assertTrue(st.exhausted)
    }

    @Test fun `closing drops a late answer`() = runTest {
        val c = controller()
        c.open(session, rdl.id)
        c.close(); advanceUntilIdle()
        assertNull(c.state.value)
    }
}
