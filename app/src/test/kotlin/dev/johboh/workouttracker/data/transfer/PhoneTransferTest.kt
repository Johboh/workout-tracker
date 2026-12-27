package dev.johboh.workouttracker.data.transfer

import android.app.Application
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.db.EntryEntity
import dev.johboh.workouttracker.data.db.OutboxKind
import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.data.repo.HistoryRepo
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Import and export without a server. That a file is read as the server reads it: TransferLikeServerTest. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PhoneTransferTest {
    private val db = TestData.memDb()
    private val clock = TestData.FakeClock().apply { now = T0 + 90 * DAY }
    private val exercises = ExerciseRepo(db, clock)
    private val history = HistoryRepo(db, hasServer = flowOf(false))
    private val phone = PhoneTransfer(db, exercises, clock, { ZoneId.of("Europe/Stockholm") })

    @After fun close() = db.close()

    private fun <T> Transferred<T>.ok(): T = (this as? Transferred.Ok)?.value ?: error("$this")

    private suspend fun library() = exercises.replaceBuiltIn(
        listOf("Squat", "Bench Press").map { ExerciseDto(name = it, id = it.lowercase(), type = "strength", categories = emptyList(), muscles = listOf("Quads"), fields = listOf("weight", "reps"), volumeFactor = 1, present = true) },
    )

    private fun file(vararg lines: String) = ImportFile("log.csv", (listOf("workout,start,end,exercise,weight,reps") + lines).joinToString("\r\n", postfix = "\r\n").toByteArray())

    private val two = file("Legs,$T0,${T0 + 1000},squat,60,5", "Legs,$T0,${T0 + 1000},One-Arm Thing,20,8", "Push,${T0 + DAY},${T0 + DAY + 1000},Bench Press,50,5")

    private suspend fun importTwo(): ImportDoneDto {
        val plan = phone.preview(two).ok()
        return phone.import(two, plan.unknown.associate { it.name to it.default.choice() }, false).ok()
    }

    @Test fun `a file is imported once, with its new exercise`() = runTest {
        library()
        val plan = phone.preview(two).ok()
        assertEquals(ImportPlanDto.Counts(new = 2, newSets = 3), plan.counts)
        assertEquals(listOf(ImportPlanDto.Match("squat", "Squat")), plan.matched)
        assertEquals(T0, Instant.from(java.time.OffsetDateTime.parse(plan.from)).toEpochMilli())
        assertEquals(0, db.workouts().all().size)

        val done = importTwo()
        assertEquals(ImportDoneDto(1, 2, 3, 0, listOf("One-Arm Thing")), done)
        val w = db.workouts().all().first { it.start == T0 }
        assertEquals(WorkoutSource.External to SyncState.Queued, w.source to w.syncState)
        assertEquals(listOf("Squat", "One-Arm Thing"), w.exercises)
        val made = exercises.get("One-Arm Thing")!!
        assertTrue(made.custom && made.onlyHere && made.perSide)
        assertEquals("for a server that is connected later", 2, db.outbox().all().count { it.kind == OutboxKind.PutWorkout })
        assertTrue("all workouts are here, so records can be told", history.pulled())

        val again = phone.preview(two).ok()
        assertEquals(ImportPlanDto.Counts(same = 2), again.counts)
        assertTrue(phone.import(two, emptyMap(), false) is Transferred.Failed)
    }

    @Test fun `an import is undone, but not what was changed since`() = runTest {
        library()
        val id = importTwo().id
        val push = db.workouts().all().first { it.name == "Push" }
        db.workouts().put(push.copy(importId = null), db.workouts().entries(push.key))
        assertEquals(1, phone.imports().single().left)
        assertEquals(ImportUndoneDto(1, 1), phone.undo(id).ok())
        assertEquals(listOf("Push"), db.workouts().all().map { it.name })
        assertNull("nothing uses it", exercises.get("One-Arm Thing"))
        val past = phone.imports().single()
        assertEquals(0 to 2, past.left to past.workouts)
        assertTrue(past.undoneAt != null)
        assertTrue(phone.undo(id) is Transferred.Failed)
    }

    @Test fun `an exercise that is used by now stays`() = runTest {
        library()
        val id = importTwo().id
        val e = TestData.workout("Mine", T0 + 5 * DAY, exercise = "One-Arm Thing")
        val w = db.workouts().all().first()
        db.workouts().put(w.copy(key = "mine", clientId = "mine", start = T0 + 5 * DAY, importId = null), e.mapIndexed { i, x -> EntryEntity.of("mine", i, x) })
        phone.undo(id).ok()
        assertTrue(exercises.get("One-Arm Thing") != null)
    }

    @Test fun `what is exported can be imported`() = runTest {
        library()
        importTwo()
        val csv = phone.export(null, null, plain = false)!!
        assertEquals(ImportPlanDto.Counts(same = 2), phone.preview(ImportFile(null, csv)).ok().counts)
        val day = Instant.ofEpochMilli(T0).atZone(ZoneId.of("Europe/Stockholm")).toLocalDate()
        val legs = phone.export(day, day, plain = true)!!.decodeToString()
        assertEquals(3, legs.trim().lines().size)
        assertFalse("heartRate" in legs)
        assertNull(phone.export(LocalDate.of(2020, 1, 1), LocalDate.of(2020, 1, 2), plain = false))
    }

    @Test fun `a file that is none says why`() = runTest {
        assertEquals("The file is empty.", (phone.preview(ImportFile("a", ByteArray(0))) as Transferred.Failed).message)
    }

    private companion object {
        const val T0 = 1_790_000_000_000
        const val DAY = 86_400_000L
    }
}
