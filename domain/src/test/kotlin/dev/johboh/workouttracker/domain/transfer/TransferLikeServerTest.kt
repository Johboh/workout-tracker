package dev.johboh.workouttracker.domain.transfer

import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.Entry
import java.io.File
import java.util.Base64
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * transfer.json: random files, with what the server's own code (transfer.py) made of them. The phone does the same.
 * -Ptransfer=<file> runs another set.
 */
class TransferLikeServerTest {
    @Serializable private class Cases(val library: Known, val cases: List<Case>)
    @Serializable private class Known(val fields: Map<String, Set<String>>, val others: Map<String, String>)

    @Serializable
    private class Case(
        val here: List<List<Entry>>,
        val own: Map<String, Set<String>>,
        val file: String,
        val preview: Preview? = null,
        val error: String? = null,
        val overlapping: Boolean = false,
        val choices: Map<String, Decision> = emptyMap(),
        val importError: String? = null,
        val skipped: Int = 0,
        val created: List<String> = emptyList(),
        val after: List<List<Entry>> = emptyList(),
        val csv: List<String> = emptyList(),
    )

    @Serializable data class Decision(val to: String? = null, val create: Boolean = false, val skip: Boolean = false)
    @Serializable data class Workout(val start: Long, val name: String, val sets: Int, val other: Other? = null)
    @Serializable data class Other(val start: Long, val name: String)
    @Serializable data class Match(val name: String, val to: String)
    @Serializable data class Bad(val line: Int, val message: String)

    @Serializable
    data class Unknown(
        val name: String, val sets: Int, val workouts: Int, val fields: List<String>, val suggestions: List<String>,
        @SerialName("can_create") val canCreate: Boolean, @SerialName("only_in_overlapping") val onlyInOverlapping: Boolean, val default: Decision,
    )

    @Serializable
    data class Counts(val new: Int, @SerialName("new_sets") val newSets: Int, val same: Int, val different: Int, val overlap: Int, val unreadable: Int, @SerialName("unreadable_lines") val lines: Int)

    @Serializable
    data class Preview(
        val workouts: Int, val sets: Int, val counts: Counts, val new: List<Workout>, val different: List<Workout>, val overlap: List<Workout>,
        val unreadable: List<Bad>, val notes: List<String>, val matched: List<Match>, val unknown: List<Unknown>,
    )

    private fun ImportPlan.Choice.decision() = when (this) {
        is ImportPlan.Choice.As -> Decision(to = name)
        ImportPlan.Choice.Create -> Decision(create = true)
        ImportPlan.Choice.LeaveOut -> Decision(skip = true)
    }

    private fun Decision.choice() = to?.let { ImportPlan.Choice.As(it) } ?: if (create) ImportPlan.Choice.Create else ImportPlan.Choice.LeaveOut

    private fun ImportPlan.preview(): Preview {
        fun List<ImportPlan.Planned>.shown() = asReversed().take(100).map { w -> Workout(w.start, w.name, w.entries.size, w.other?.let { Other(it.start, it.name) }) }
        return Preview(
            workouts = file.workouts.size + file.leftOut, sets = file.sets,
            counts = Counts(new.size, new.sumOf { it.entries.size }, same.size, different.size, overlap.size, file.leftOut, file.unreadable.size),
            new = new.shown(), different = different.shown(), overlap = overlap.shown(),
            unreadable = file.unreadable.sortedBy { it.line }.map { Bad(it.line, it.message) }.take(100), notes = file.notes,
            matched = matched.map { Match(it.key, it.value) },
            unknown = unknown.map { Unknown(it.name, it.sets, it.workouts, it.fields, it.suggestions, it.canCreate, it.onlyInOverlapping, it.default.decision()) },
        )
    }

    @Test fun `the phone does what the server does`() {
        val text = System.getProperty("transfer")?.let { File(it).readText() } ?: checkNotNull(javaClass.getResource("/transfer.json")).readText()
        val all = DomainJson.entries.decodeFromString(Cases.serializer(), text)
        assertTrue(all.cases.size >= 50)
        all.cases.forEachIndexed { i, c ->
            val exercises = KnownExercises(all.library.fields + c.own, all.library.others)
            val plan = try {
                val file = WorkoutFile.read(Base64.getDecoder().decode(c.file), now = System.currentTimeMillis())
                val here = c.here.map { es -> WorkoutHere(es.first().start, es.first().end, es.first().workout) }
                ImportPlan.of(file, exercises, here, c.here.associateBy { it.first().start })
            } catch (e: UnreadableWorkouts) {
                assertEquals("case $i", c.error, e.message)
                return@forEachIndexed
            }
            assertNotNull("case $i: ${c.error}", c.preview)
            assertEquals("case $i", c.preview.toString().replace("), ", "),\n"), plan.preview().toString().replace("), ", "),\n"))

            val after = try {
                val r = plan.result(c.choices.mapValues { it.value.choice() }, c.overlapping)
                assertEquals("case $i", null, c.importError)
                assertEquals("case $i", c.skipped, r.skippedSets)
                assertEquals("case $i", c.created, r.created.keys.toList())
                c.here + r.workouts
            } catch (e: UnreadableWorkouts) {
                assertEquals("case $i", c.importError, e.message)
                c.here
            }
            assertEquals("case $i", c.after, after.sortedBy { it.first().start })
            assertEquals("case $i", c.csv[0], WorkoutsCsv.write(after, own = true))
            assertEquals("case $i", c.csv[1], WorkoutsCsv.write(after, own = false))
        }
    }
}
