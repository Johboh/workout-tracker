package dev.johboh.workouttracker.ui.templates

import dev.johboh.workouttracker.data.db.SyncState
import dev.johboh.workouttracker.data.db.WorkoutEntity
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.data.repo.TemplateItem
import dev.johboh.workouttracker.data.repo.Training
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.domain.model.Template
import dev.johboh.workouttracker.ui.common.Formats
import org.junit.Assert.assertEquals
import org.junit.Test

class TemplateSortTest {
    private fun t(id: String, name: String, lastUsedAt: Long? = null, lastDone: String? = null) =
        TemplateItem(id, Template(name = name, blocks = emptyList(), lastDone = lastDone), lastUsedAt, updatedAt = 0, pending = false)

    private fun w(name: String, start: Long, end: Long? = start + 10, templateId: String? = null, source: WorkoutSource = WorkoutSource.App) = WorkoutEntity(
        key = "$name$start", source = source, clientId = null, start = start, end = end, name = name, comment = null,
        syncState = SyncState.Uploaded, setCount = 1, exercises = emptyList(), structure = null, templateId = templateId,
    )

    private val day = 86_400_000L
    private val a = t("a", "Day A", lastUsedAt = 50 * day)
    private val b = t("b", "Day B", lastUsedAt = 10 * day)
    private val c = t("c", "Hybrid circuit")
    private val d = t("d", "Brand new")

    @Test fun `last completed comes from linked workouts, workouts with its name, and the server's last carry-over`() {
        val done = lastCompleted(
            listOf(a, b, c, d),
            listOf(
                w("Day A", 1 * day),
                w("Renamed run", 3 * day, templateId = "a"), // linked: counts though the name differs
                w("day b ", 20 * day, end = null, source = WorkoutSource.External), // by name only, no end: its start
                w("Hybrid circuit", 5 * day, source = WorkoutSource.External),
            ),
        )
        assertEquals(mapOf("a" to 3 * day + 10, "b" to 20 * day, "c" to 5 * day + 10), done)

        val withServer = lastCompleted(listOf(t("c", "Hybrid circuit", lastDone = "1970-01-31T00:00:00Z")), listOf(w("Hybrid circuit", 5 * day)))
        assertEquals(mapOf("c" to 30 * day), withServer)
    }

    @Test fun `recently completed is newest first, never-completed last by name`() {
        val done = mapOf("a" to 3 * day, "b" to 20 * day, "c" to 5 * day)
        assertEquals(listOf("b", "c", "a", "d"), sortTemplates(listOf(a, b, c, d), SettingsStore.SORT_COMPLETED, done).map { it.id })
        // The other sorts are unchanged.
        assertEquals(listOf("a", "b", "d", "c"), sortTemplates(listOf(d, c, b, a), SettingsStore.SORT_RECENT, done).map { it.id })
        assertEquals(listOf("d", "a", "b", "c"), sortTemplates(listOf(c, b, a, d), SettingsStore.SORT_NAME, done).map { it.id })
    }

    @Test fun `a row says about how long it takes and when it was last done, or started when sorted by that`() {
        val hour = 3_600_000L
        assertEquals("≈ 1 h · last done ${Formats.day(3 * day)}", rowLine(a, SettingsStore.SORT_NAME, 3 * day, hour))
        assertEquals("≈ 1 h · last started ${Formats.day(50 * day)}", rowLine(a, SettingsStore.SORT_RECENT, 3 * day, hour))
        assertEquals("≈ 1 h", rowLine(d, SettingsStore.SORT_NAME, null, hour))
        assertEquals("0 exercises · 0 sets", rowLine(d, SettingsStore.SORT_NAME, null, null))
    }

    @Test fun `the estimate is the median of the last five of its name that ended`() {
        val min = 60_000L
        // Newest first, as the history gives them.
        val workouts = listOf(50, null, 40, 60, 45, 55, 500).mapIndexed { i, m -> w("Day A", (100 - i) * day, end = m?.let { (100 - i) * day + it * min }) }
        assertEquals(50 * min, Training.estimates(listOf(a, b), workouts)["a"])
        assertEquals(null, Training.estimates(listOf(b), workouts)["b"]) // nothing planned, never done
    }
}
