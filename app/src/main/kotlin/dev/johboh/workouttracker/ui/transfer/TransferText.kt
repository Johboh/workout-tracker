package dev.johboh.workouttracker.ui.transfer

import dev.johboh.workouttracker.data.transfer.ImportPlanDto
import dev.johboh.workouttracker.data.transfer.PastImportDto
import dev.johboh.workouttracker.ui.common.Formats
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** The words of import and export; the web page has the same. */
internal object TransferText {
    /** "1 workout", "2,141 sets". */
    fun n(count: Int, word: String): String = String.format(Locale.ENGLISH, "%,d %s%s", count, word, if (count == 1) "" else "s")

    /** "155 workouts, 2,141 sets · Mon 3 Mar 2025 – Wed 9 Dec". */
    fun file(p: ImportPlanDto, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String {
        if (p.workouts == 0) return "There are no workouts in this file."
        val from = Formats.isoMs(p.from)?.let { Formats.day(it, today, zone) }
        val to = Formats.isoMs(p.to)?.let { Formats.day(it, today, zone) }
        val days = if (from == null || to == null) null else if (from == to) from else "$from – $to"
        return listOfNotNull("${n(p.workouts, "workout")}, ${n(p.sets, "set")}", days).joinToString(" · ")
    }

    fun undoQuestion(i: PastImportDto): String {
        val kept = i.workouts - i.left
        return "The ${n(i.left, "workout")} of this import will be deleted." +
            (if (kept > 0) " ${n(kept, "workout")} you have changed or deleted since ${if (kept == 1) "is" else "are"} left alone." else "") +
            " You can import the file again."
    }
}
