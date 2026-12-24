package dev.johboh.workouttracker.data.muscles

import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.LiveServer
import dev.johboh.workouttracker.domain.stats.Muscles
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * The app's own "Muscles worked" numbers (for workouts not uploaded yet) must match the server's.
 * Read-only: recent workouts are computed both ways and compared. Opt-in: -Plive=true.
 */
class LiveMusclesTest {
    private val api = ApiClient({ LiveServer.url })

    @Before fun optIn() = assumeTrue("live tests are opt-in: -Plive=true", System.getProperty("live") == "true")

    private fun <T> ok(r: ApiResult<T>): T = (r as? ApiResult.Ok)?.value ?: error("expected Ok, got $r")

    @Test fun localNumbersMatchTheServer() = runBlocking {
        val library = ok(api.call { exercises() }).exercises.associateBy { it.name }
        val info = { name: String ->
            library[name]?.let { Muscles.Info(it.type, it.primaryMuscles, it.secondaryMuscles, it.volumeFactor) }
        }
        val recent = ok(api.call { workouts(limit = 25) }).workouts
        for (w in recent) {
            val entries = ok(api.call { workout(w.start.toString()) }).entries
            val server = ok(api.call { workoutMuscles(w.start.toString()) })
            val local = Muscles.of(Muscles.facts(entries), info)
            val what = "${w.name} ${w.start}"
            val s = server.summary
            assertEquals(what, s.exercises, local.totals.exercises)
            assertEquals(what, s.sets, local.totals.sets)
            assertEquals(what, s.reps, local.totals.reps)
            assertEquals(what, s.volumeKg, local.totals.volumeKg, 0.05)
            assertEquals(what, s.heaviestKg, local.totals.heaviestKg)
            assertEquals(what, s.averageKg ?: -1.0, local.totals.averageKg ?: -1.0, 0.05)
            assertEquals(what, server.strength?.primary.orEmpty().toSet(), local.strength.primary.toSet())
            assertEquals(what, server.strength?.secondary.orEmpty().toSet(), local.strength.secondary.toSet())
            assertEquals(what, server.cardio?.primary?.toSet(), local.cardio?.primary?.toSet())
            assertEquals(what, server.cardio?.secondary?.toSet(), local.cardio?.secondary?.toSet())
            assertEquals(what, server.body.cardio != null, local.cardio != null)
        }
        println("compared ${recent.size} workouts")
    }
}
