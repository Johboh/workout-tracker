package dev.johboh.workouttracker.domain

import dev.johboh.workouttracker.domain.format.BlockInference
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.format.EntryBuilder
import dev.johboh.workouttracker.domain.format.FinishInfo
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.session.ExerciseLookup
import dev.johboh.workouttracker.domain.session.SessionFactory
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test

/**
 * Checks the domain against the user's whole history on the live server. **Read-only**: only GET
 * requests; nothing is created, changed or deleted. Opt-in: `./gradlew :domain:test -Plive=true`.
 * The history is fetched at run time and never stored in the repo.
 */
class LiveHistoryTest {

    companion object {
        private val base = System.getProperty("serverUrl").orEmpty()  // -PserverUrl=<address>
        private lateinit var workouts: Map<Long, List<Entry>>

        @BeforeClass @JvmStatic fun fetch() {
            assumeTrue("live tests are opt-in: -Plive=true", System.getProperty("live") == "true")
            val data = get("/data?all=true")
            workouts = data["entries"]!!.jsonArray
                .map { DomainJson.entries.decodeFromJsonElement(Entry.serializer(), it) }
                .groupBy { it.start }
        }

        private fun get(path: String): JsonObject {
            val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()
            val req = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(30)).GET().build()
            val res = client.send(req, HttpResponse.BodyHandlers.ofString())
            check(res.statusCode() == 200) { "GET $path: HTTP ${res.statusCode()}" }
            return DomainJson.entries.parseToJsonElement(res.body()).jsonObject
        }
    }

    @Test fun `block inference equals the server's for every suggested template`() {
        val suggestions = get("/templates/from-history")["templates"]!!.jsonArray.map { it.jsonObject }
        for (s in suggestions) {
            val name = s["name"]!!.jsonPrimitive.content
            val entries = workouts.getValue(s["from_workout_start"]!!.jsonPrimitive.long)
            val ours = BlockInference.toTemplate(name, entries).blocks
            assertEquals(name, s["blocks"], DomainJson.template.encodeToJsonElement(ListSerializer(TBlock.serializer()), ours))
        }
        println("from-history: ${suggestions.size} suggestions match")
    }

    @Test fun `every logged workout survives edit and re-finish unchanged`() {
        // Fields come from the entries themselves; the lookup only supplies the volume factor.
        val lookup = ExerciseLookup { ExerciseRef(it, emptyList()) }
        var sets = 0
        for ((start, entries) in workouts) {
            val session = SessionFactory.fromEntries(entries, "c", keepTicks = true, now = 0, fallbackBodyweight = 0.0, lookup = lookup)
            val first = entries.first()
            val again = EntryBuilder.build(session, FinishInfo(first.workout, first.start, first.end!!, first.workoutComment))
            // Sets never ticked are left out by design.
            assertEquals("workout $start (${first.workout})", entries.filter { it.checked != null }, again)
            sets += again.size
        }
        println("round trip: ${workouts.size} workouts, $sets sets")
    }
}
