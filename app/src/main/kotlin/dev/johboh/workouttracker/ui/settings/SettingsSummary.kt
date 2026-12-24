package dev.johboh.workouttracker.ui.settings

import dev.johboh.workouttracker.data.sync.SyncResult
import dev.johboh.workouttracker.data.sync.SyncStatus
import dev.johboh.workouttracker.ui.common.Formats
import dev.johboh.workouttracker.ui.common.Values
import java.time.LocalDate
import java.time.ZoneId

/** The lines under the settings' top rows: what each is set to now. */
object SettingsSummary {
    private fun List<String>.line() = joinToString(" · ").replaceFirstChar { it.uppercase() }

    fun workout(reminder: Int, autoAdvance: Boolean): String = listOf(
        if (reminder == 0) "weight reminder off" else "weight reminder after $reminder times",
        if (autoAdvance) "next round automatic" else "next round by hand",
    ).line()

    fun timers(restSec: Int, getReadySec: Int, sound: String): String = listOf(
        if (restSec == 0) "no rest timer" else "rest ${Values.duration(restSec)}",
        if (getReadySec == 0) "no get-ready" else "get-ready $getReadySec s",
        sound,
    ).line()

    fun celebrations(records: Boolean, finish: Boolean): String = when {
        records && finish -> "Personal records and finished workouts"
        records -> "Personal records"
        finish -> "Finished workouts"
        else -> "Off"
    }

    fun bodyweight(kg: Double?, date: LocalDate?, today: LocalDate = LocalDate.now()): String {
        if (kg == null) return ""
        val day = date?.atStartOfDay(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
        return "${SettingsViewModel.formatKg(kg)} kg" + if (day != null) " · set ${if (date == today) "today" else Formats.shortDay(day, today)}" else ""
    }

    fun health(writes: Boolean, weight: Boolean, activities: Boolean): String {
        val reads = listOfNotNull("body weight".takeIf { weight }, "activities".takeIf { activities })
        return listOfNotNull(
            "writes workouts".takeIf { writes },
            reads.takeIf { it.isNotEmpty() }?.joinToString(" and ", prefix = "reads "),
        ).line().ifEmpty { "Off" }
    }

    fun sync(s: SyncStatus, waiting: Int, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String {
        val last = s.lastSyncAt?.let { "synced ${Formats.whenShort(it, today, zone)}" } ?: "never synced"
        return listOfNotNull(
            when {
                s.running -> "syncing…"
                s.lastResult is SyncResult.Failed -> "the last sync failed"
                s.lastResult == SyncResult.Offline -> "server not reached, $last"
                else -> last
            },
            waiting(waiting),
        ).line()
    }

    /** "2 changes waiting", or null when everything is on the server. */
    fun waiting(n: Int): String? = when (n) {
        0 -> null
        1 -> "1 change waiting"
        else -> "$n changes waiting"
    }

    fun app(current: String, available: String?): String = when {
        available != null -> "Version $available is available"
        current.isEmpty() -> "Version, updates and licences"
        else -> "Version $current"
    }
}
