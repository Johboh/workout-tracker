package dev.johboh.workouttracker.ui.picker

import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.data.swap.SuggestRequest
import dev.johboh.workouttracker.data.swap.SwapDto
import dev.johboh.workouttracker.data.swap.SwapOptionDto
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SuggestControllerTest {
    /** A fake POST /suggest: the pool in order, without the workout and what is excluded. */
    private class FakeServer {
        val requests = mutableListOf<SuggestRequest>()
        var offline = false
        val pool = listOf("Hip Thrust", "Leg Curl", "Goblet Squat", "Leg Extension")

        suspend fun suggest(r: SuggestRequest): ApiResult<SwapDto> {
            requests += r
            if (offline) return ApiResult.Offline(java.io.IOException("off"))
            val names = pool.filter { it !in r.exclude && it !in r.workout }.take(r.count)
            return ApiResult.Ok(
                SwapDto(options = names.map { SwapOptionDto(it, reason = "why $it") }, short = if (names.size < r.count) JsonPrimitive("Only ${names.size} fit") else null),
                200,
            )
        }
    }

    private val request = SuggestRequest(listOf("Squat", "Romanian Deadlift"), "t1", skipRecent = false)

    @Test fun `opening asks for three, Show others for more without those shown, until none are left`() = runTest {
        val server = FakeServer()
        val c = SuggestController(server::suggest, this)
        c.open(request)
        assertTrue(c.state.value!!.loading)
        advanceUntilIdle()
        assertEquals(listOf("Hip Thrust", "Leg Curl", "Goblet Squat"), c.state.value!!.options.map { it.exercise })
        assertFalse(c.state.value!!.exhausted)

        c.showOthers()
        advanceUntilIdle()
        assertEquals(listOf("Hip Thrust", "Leg Curl", "Goblet Squat"), server.requests[1].exclude)
        assertEquals(request.workout, server.requests[1].workout)
        assertEquals(false, server.requests[1].skipRecent)
        assertEquals(listOf("Hip Thrust", "Leg Curl", "Goblet Squat", "Leg Extension"), c.state.value!!.options.map { it.exercise })
        assertTrue(c.state.value!!.exhausted)
        assertEquals("Only 1 fit", c.state.value!!.short)
        // Nothing more to find: Show others asks no more.
        c.showOthers()
        advanceUntilIdle()
        assertEquals(2, server.requests.size)
    }

    @Test fun `offline says so, and Try again asks again`() = runTest {
        val server = FakeServer().apply { offline = true }
        val c = SuggestController(server::suggest, this)
        c.open(request)
        advanceUntilIdle()
        assertTrue(c.state.value!!.error!!.startsWith("Can't reach the server"))
        assertTrue(c.state.value!!.options.isEmpty())
        server.offline = false
        c.retry()
        advanceUntilIdle()
        assertNull(c.state.value!!.error)
        assertEquals(3, c.state.value!!.options.size)
    }

    @Test fun `the request body`() {
        assertEquals(
            """{"workout":["Squat","Romanian Deadlift"],"template_id":"t1","exclude":[],"count":3,"skip_recent":false}""",
            request.json().toString(),
        )
        assertEquals("""{"workout":[],"exclude":[],"count":3}""", SuggestRequest(emptyList(), null).json().toString())
    }
}
