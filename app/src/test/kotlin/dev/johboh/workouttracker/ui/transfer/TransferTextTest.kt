package dev.johboh.workouttracker.ui.transfer

import dev.johboh.workouttracker.data.transfer.ImportPlanDto
import dev.johboh.workouttracker.data.transfer.PastImportDto
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class TransferTextTest {
    private val today = LocalDate.of(2026, 12, 23)
    private val zone = ZoneId.of("Europe/Stockholm")

    private fun file(workouts: Int, sets: Int, from: String?, to: String?) = TransferText.file(ImportPlanDto(workouts = workouts, sets = sets, from = from, to = to), today, zone)

    @Test fun `what is in a file`() {
        assertEquals("155 workouts, 2,141 sets · Mon 3 Mar 2025 – Wed 9 Dec", file(155, 2141, "2025-03-03T06:00:00+01:00", "2026-12-09T06:00:00+01:00"))
        assertEquals("1 workout, 1 set · Wed 9 Dec", file(1, 1, "2026-12-09T06:00:00+01:00", "2026-12-09T06:00:00+01:00"))
        assertEquals("1 workout, 0 sets", file(1, 0, null, null))
        assertEquals("There are no workouts in this file.", file(0, 0, null, null))
    }

    @Test fun `what an undo deletes and what it leaves`() {
        fun ask(left: Int, all: Int) = TransferText.undoQuestion(PastImportDto(1, createdAt = "", left = left, workouts = all))
        assertEquals("The 3 workouts of this import will be deleted. You can import the file again.", ask(3, 3))
        assertEquals("The 2 workouts of this import will be deleted. 1 workout you have changed or deleted since is left alone. You can import the file again.", ask(2, 3))
        assertEquals("The 1 workout of this import will be deleted. 2 workouts you have changed or deleted since are left alone. You can import the file again.", ask(1, 3))
    }
}
