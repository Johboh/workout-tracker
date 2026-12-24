package dev.johboh.workouttracker.domain

import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.format.EntryBuilder
import dev.johboh.workouttracker.domain.format.EntryValidator
import dev.johboh.workouttracker.domain.format.FinishInfo
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The golden tests. Each one replays a finished workout in the app's model and requires the exact
 * entries the server stores for it, column by column, nulls included:
 * 1. start a session from the server's template suggestion for that workout;
 * 2. enter what was performed beyond the plan (the rowing pace);
 * 3. tick every set at its logged `checked` time;
 * 4. finish with the logged start and end, and bodyweight 75.
 */
class GoldenEntriesTest {

    @Test fun `Power & EMOM - normal sets, max reps, bodyweight and an EMOM`() =
        golden("power-emom") { it.withValue("Rowing (Machine)", 0, Field.TimePer500, 130.0) }

    @Test fun `Hybrid circuit - a normal set, then a 5-exercise circuit interleaved by round`() =
        golden("hybrid-circuit") { it.withValue("Rowing (Machine)", 0, Field.TimePer500, 130.0) }

    private fun golden(fixture: String, perform: (Session) -> Session) {
        val workout = Fixtures.workout(fixture)
        var session = SessionFactory.fromTemplate(
            template = Fixtures.template(fixture),
            templateId = "template-id",
            clientId = "client-id",
            now = workout.start,
            bodyweight = 75.0,
            lookup = Fixtures.lookup,
        )
        session = perform(session)
        session = tickAsLogged(session, workout.entries)

        val entries = EntryBuilder.build(session, FinishInfo(workout.name, workout.start, workout.end, comment = null))

        assertEquals(emptyList<String>(), EntryValidator.validate(entries))
        assertEquals("number of entries", workout.entriesJson.size, entries.size)
        entries.forEachIndexed { i, entry ->
            assertEquals("entry $i (${entry.exercise})", workout.entriesJson[i], DomainJson.entries.encodeToJsonElement(Entry.serializer(), entry))
        }
    }

    /**
     * Ticks the k-th logged set of each exercise as the k-th set of that exercise in the session,
     * at its logged time. This does not depend on the builder's order, so a wrong interleaving
     * still shows up as a mismatch.
     */
    private fun tickAsLogged(session: Session, logged: List<Entry>): Session {
        val setsByExercise = session.blocks.flatMap { it.exercises }.groupBy { it.name }
            .mapValues { (_, list) -> list.flatMap { it.sets } }
        val seen = mutableMapOf<String, Int>()
        var s = session
        for (e in logged) {
            val k = seen.merge(e.exercise, 1, Int::plus)!! - 1
            val set = setsByExercise.getValue(e.exercise)[k]
            s = SessionOps.tick(s, set.id, e.checked!!)
        }
        assertTrue("every set is ticked", s.sets.all { it.done })
        return s
    }

    private fun Session.withValue(exercise: String, setIndex: Int, field: Field, value: Double): Session {
        val set = blocks.flatMap { it.exercises }.first { it.name == exercise }.sets[setIndex]
        return SessionOps.setValue(this, set.id, field, value)
    }
}
