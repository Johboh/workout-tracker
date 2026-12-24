package dev.johboh.workouttracker.ui

import dev.johboh.workouttracker.data.sync.SyncResult
import dev.johboh.workouttracker.data.sync.SyncStatus
import dev.johboh.workouttracker.ui.settings.SettingsSummary
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsSummaryTest {
    private val today = LocalDate.of(2026, 12, 23)
    private val zone = ZoneId.of("Europe/Stockholm")
    private fun at(day: Int, hour: Int) = ZonedDateTime.of(2026, 12, day, hour, 5, 0, 0, zone).toInstant().toEpochMilli()

    @Test fun `training rows`() {
        assertEquals("Weight reminder after 4 times · next round automatic", SettingsSummary.workout(4, true))
        assertEquals("Weight reminder off · next round by hand", SettingsSummary.workout(0, false))
        assertEquals("Rest 2:00 · get-ready 10 s · Soft chime", SettingsSummary.timers(120, 10, "Soft chime"))
        assertEquals("No rest timer · no get-ready · Whisper", SettingsSummary.timers(0, 0, "Whisper"))
        assertEquals("Personal records and finished workouts", SettingsSummary.celebrations(true, true))
        assertEquals("Personal records", SettingsSummary.celebrations(true, false))
        assertEquals("Finished workouts", SettingsSummary.celebrations(false, true))
        assertEquals("Off", SettingsSummary.celebrations(false, false))
    }

    @Test fun `body and health rows`() {
        assertEquals("72 kg", SettingsSummary.bodyweight(72.0, null, today))
        assertEquals("72.5 kg · set 14 Dec", SettingsSummary.bodyweight(72.5, LocalDate.of(2026, 12, 14), today))
        assertEquals("72.5 kg · set today", SettingsSummary.bodyweight(72.5, today, today))
        assertEquals("Off", SettingsSummary.health(false, false, false))
        assertEquals("Writes workouts · reads body weight and activities", SettingsSummary.health(true, true, true))
        assertEquals("Reads activities", SettingsSummary.health(false, false, true))
    }

    @Test fun `server and app rows`() {
        fun sync(last: Long?, result: SyncResult?, waiting: Int = 0, running: Boolean = false) =
            SettingsSummary.sync(SyncStatus(running, last, result), waiting, today, zone)
        assertEquals("Never synced", sync(null, null))
        assertEquals("Synced 06:05", sync(at(23, 6), SyncResult.Ok))
        assertEquals("Synced 14 Dec · 1 change waiting", sync(at(14, 6), SyncResult.Ok, 1))
        assertEquals("Server not reached, synced 14 Dec · 3 changes waiting", sync(at(14, 6), SyncResult.Offline, 3))
        assertEquals("The last sync failed", sync(at(14, 6), SyncResult.Failed("HTTP 500", true)))
        assertEquals("Syncing…", sync(at(14, 6), SyncResult.Offline, running = true))
        assertNull(SettingsSummary.waiting(0))
        assertEquals("Version 0.2.124", SettingsSummary.app("0.2.124", null))
        assertEquals("Version 0.2.125 is available", SettingsSummary.app("0.2.124", "0.2.125"))
        assertEquals("Version, updates and licences", SettingsSummary.app("", null))
    }
}
