package dev.johboh.workouttracker.data.sync

import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.LiveServer
import dev.johboh.workouttracker.domain.format.EntryBuilder
import dev.johboh.workouttracker.domain.format.FinishInfo
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.session.ExerciseLookup
import dev.johboh.workouttracker.domain.session.SessionFactory
import java.util.UUID
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Workout uploads on the live server, end to end. It uploads copies of the two golden workouts
 * named "TEST …", at a start in the past checked to be free, built through the app's own path
 * (session → EntryBuilder), and deletes them at the end whatever happens. Opt-in: -Plive=true.
 */
class LiveWorkoutTest {
    private val api = ApiClient({ LiveServer.url })

    @Before fun optIn() = assumeTrue("live tests are opt-in: -Plive=true", System.getProperty("live") == "true")

    /** The golden workout moved to [start] and renamed, rebuilt as the app would log it. */
    private fun copy(name: String, start: Long): List<Entry> {
        val golden = TestData.golden(name)
        val shift = start - golden.first().start
        val moved = golden.map { it.copy(start = it.start + shift, end = it.end?.plus(shift), checked = it.checked?.plus(shift)) }
        val session = SessionFactory.fromEntries(moved, "live", keepTicks = true, now = 0, fallbackBodyweight = 72.0, lookup = ExerciseLookup { ExerciseRef(it, emptyList()) })
        val first = moved.first()
        return EntryBuilder.build(session, FinishInfo("TEST ${first.workout}", first.start, first.end!!, first.workoutComment))
    }

    @Test fun uploadCompareAndDelete() = runBlocking {
        val taken = (api.call { workouts(1000) } as ApiResult.Ok).value.workouts.map { it.start }.toSet()
        // A day long ago, at a random second, that no workout uses.
        var base = 1_577_836_800_000L + (System.currentTimeMillis() % 86_400) * 1000
        while (base in taken || base + 3_600_000 in taken) base += 1000
        val uploads = listOf(
            UUID.randomUUID().toString() to copy("hybrid-circuit", base),
            UUID.randomUUID().toString() to copy("power-emom", base + 3_600_000),
        )
        try {
            for ((id, entries) in uploads) {
                val put = api.call { putWorkout(id, ApiClient.workoutBody(entries)) } as ApiResult.Ok
                assertEquals(201, put.code)
                assertTrue(put.value.created)

                // Stored exactly as sent, column by column.
                val read = api.call { workout(id) } as ApiResult.Ok
                assertEquals("app", read.value.source)
                assertEquals(entries, read.value.entries)

                // A retry changes nothing.
                val again = api.call { putWorkout(id, ApiClient.workoutBody(entries)) } as ApiResult.Ok
                assertFalse(again.value.changed)
            }

            // Editing an uploaded workout: the same client_id with a new start replaces it.
            val (editId, original) = uploads.first()
            val moved = original.map { it.copy(start = it.start - 60_000) }
            val edit = api.call { putWorkout(editId, ApiClient.workoutBody(moved)) } as ApiResult.Ok
            assertTrue(edit.value.changed)
            assertEquals(moved.first().start, (api.call { workout(editId) } as ApiResult.Ok).value.start)
            val starts = (api.call { workouts(1000) } as ApiResult.Ok).value.workouts.map { it.start }
            assertTrue(moved.first().start in starts)
            assertFalse(original.first().start in starts)
            api.call { putWorkout(editId, ApiClient.workoutBody(original)) } as ApiResult.Ok

            // The CSV export has a row per set, in the order logged.
            val csv = ApiClient.defaultOkHttp().newCall(
                Request.Builder().url("${LiveServer.url}/export.csv?source=app&start_date=2019-12-31&end_date=2020-01-03").build(),
            ).execute().use { it.body.string() }
            for ((_, entries) in uploads) {
                val rows = csv.lines().filter { it.contains(entries.first().workout) }
                assertEquals(entries.size, rows.size)
                entries.zip(rows).forEach { (e, row) -> assertTrue("${e.exercise} in $row", row.contains(e.exercise)) }
            }
        } finally {
            for ((id, _) in uploads) api.call { deleteWorkout(id) }
        }
        for ((id, _) in uploads) {
            val gone = api.call { workout(id) }
            assertTrue(gone is ApiResult.HttpError && gone.code == 404)
        }
    }

    /** One Romanian Deadlift set of [weight] × 5 at [start], logged the app's way. */
    private fun rdl(start: Long, weight: Double): List<Entry> {
        val ref = ExerciseRef("Romanian Deadlift", ExerciseKind.WeightReps.fields)
        var s = SessionOps.addExerciseBlock(SessionFactory.empty("live", "TEST Carry-over", start, 72.0), ref, listOf(SetValues(weight = weight, reps = 5)))
        s = SessionOps.tick(s, s.blocks.single().exercises.single().sets.single().id, start + 60_000)
        return EntryBuilder.build(s, FinishInfo("TEST Carry-over", start, start + 600_000))
    }

    private suspend fun templateWeight(id: String): Double? =
        (api.call { template(id) } as ApiResult.Ok).value.template()!!.blocks.single().exercises.single().sets.single().weight

    /**
     * Carry-over: a workout from a template updates it, undo and delete take it back, a fixed
     * template is left alone. Everything is a "TEST" template and "TEST" workouts, deleted at the end
     * whatever happens.
     */
    @Test fun carryOverUndoAndRevert() = runBlocking {
        val taken = (api.call { workouts(1000) } as ApiResult.Ok).value.workouts.map { it.start }.toSet()
        var base = 1_577_836_800_000L + 2 * 86_400_000L + (System.currentTimeMillis() % 86_400) * 1000
        while (base in taken || base + 3_600_000 in taken) base += 1000
        val templateId = UUID.randomUUID().toString()
        val first = UUID.randomUUID().toString()
        val second = UUID.randomUUID().toString()
        val template = Template(
            name = "TEST Carry-over",
            blocks = listOf(TBlock(BlockType.Exercise, exercises = listOf(TExercise("Romanian Deadlift", sets = listOf(TSet(weight = 50.0, reps = 5)))))),
        )
        try {
            val created = (api.call { putTemplate(templateId, ApiClient.templateBody(template, null)) } as ApiResult.Ok).value
            assertFalse(created.fixed)
            assertFalse(created.canUndo)

            // Done at 55 kg: the template takes it.
            val put = (api.call { putWorkout(first, ApiClient.workoutBody(rdl(base, 55.0), templateId, "values")) } as ApiResult.Ok).value
            assertEquals(templateId, put.template?.id)
            assertTrue("updated: ${put.template}", put.template!!.updated)
            assertEquals(55.0, templateWeight(templateId))
            val after = (api.call { template(templateId) } as ApiResult.Ok).value
            assertTrue(after.canUndo)
            assertTrue(after.lastDone != null)
            assertEquals(templateId, (api.call { workout(first) } as ApiResult.Ok).value.templateId)

            // A template as GET returns it can be PUT back unchanged.
            api.call { putTemplate(templateId, ApiClient.templateBody(after.template()!!, after.rev)) } as ApiResult.Ok

            // Undo goes back to 50; a second undo has nothing to take back.
            val undoBase = (api.call { putWorkout(first, ApiClient.workoutBody(rdl(base, 57.5), templateId, "values")) } as ApiResult.Ok).value
            assertTrue("re-uploading an edited workout applies it again: ${undoBase.template}", undoBase.template!!.updated)
            assertEquals(57.5, templateWeight(templateId))
            api.call { undoTemplate(templateId) } as ApiResult.Ok
            assertEquals(55.0, templateWeight(templateId))

            // A fixed template is never changed by a workout.
            val fixed = (api.call { template(templateId) } as ApiResult.Ok).value
            api.call { putTemplate(templateId, ApiClient.templateBody(fixed.template()!!.copy(fixed = true), fixed.rev)) } as ApiResult.Ok
            val skipped = (api.call { putWorkout(second, ApiClient.workoutBody(rdl(base + 3_600_000, 70.0), templateId, "values")) } as ApiResult.Ok).value
            assertFalse("fixed: ${skipped.template}", skipped.template!!.updated)
            assertEquals(55.0, templateWeight(templateId))
        } finally {
            for (id in listOf(first, second)) api.call { deleteWorkout(id) }
            api.call { deleteTemplate(templateId) }
        }
        for (id in listOf(first, second)) {
            val gone = api.call { workout(id) }
            assertTrue(gone is ApiResult.HttpError && gone.code == 404)
        }
        val tombstone = api.call { template(templateId) }
        assertTrue(tombstone !is ApiResult.Ok || tombstone.value.deleted)
    }

    /** Deleting the workout that updated a template takes the update back (template_reverted). */
    @Test fun deleteRevertsTheCarryOver() = runBlocking {
        val taken = (api.call { workouts(1000) } as ApiResult.Ok).value.workouts.map { it.start }.toSet()
        var base = 1_577_836_800_000L + 4 * 86_400_000L + (System.currentTimeMillis() % 86_400) * 1000
        while (base in taken) base += 1000
        val templateId = UUID.randomUUID().toString()
        val workout = UUID.randomUUID().toString()
        val template = Template(
            name = "TEST Revert",
            blocks = listOf(TBlock(BlockType.Exercise, exercises = listOf(TExercise("Romanian Deadlift", sets = listOf(TSet(weight = 50.0, reps = 5)))))),
        )
        try {
            api.call { putTemplate(templateId, ApiClient.templateBody(template, null)) } as ApiResult.Ok
            api.call { putWorkout(workout, ApiClient.workoutBody(rdl(base, 45.0), templateId, "values")) } as ApiResult.Ok
            assertEquals("lower values carry over too", 45.0, templateWeight(templateId))
            val deleted = (api.call { deleteWorkout(workout) } as ApiResult.Ok).value
            assertEquals(templateId, deleted.templateReverted)
            assertEquals(50.0, templateWeight(templateId))
        } finally {
            api.call { deleteWorkout(workout) }
            api.call { deleteTemplate(templateId) }
        }
    }
}

