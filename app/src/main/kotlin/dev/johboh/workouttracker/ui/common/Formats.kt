package dev.johboh.workouttracker.ui.common

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Dates and times as the UI shows them, in the phone's time zone. */
object Formats {
    private val time = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    private val dayInYear = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val dayWithYear = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
    private val shortDay = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val shortDayWithYear = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    private fun zoned(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone)

    fun time(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String = zoned(ms, zone).format(time)

    /** "Thu 10 Dec", with the year when it is not this year. */
    fun day(ms: Long, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String {
        val d = zoned(ms, zone)
        return d.format(if (d.year == today.year) dayInYear else dayWithYear)
    }

    /** "05:21–06:01", or just the start when the end is unknown. */
    fun timeRange(start: Long, end: Long?, zone: ZoneId = ZoneId.systemDefault()): String =
        if (end == null) time(start, zone) else "${time(start, zone)}–${time(end, zone)}"

    /** "8 Dec", with the year ("19 Jan 2022") only when it could be taken for a later one: 11 months back or more. */
    fun shortDay(ms: Long, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String {
        val d = zoned(ms, zone)
        return d.format(if (d.toLocalDate() > today.minusMonths(11)) shortDay else shortDayWithYear)
    }

    /** An ISO time from the server (`last_done`) as epoch ms, or null if it does not parse. */
    fun isoMs(iso: String?): Long? = iso?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }

    /** "14:05" today, else "9 Dec" ([shortDay]). */
    fun whenShort(ms: Long, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String {
        val d = zoned(ms, zone)
        return if (d.toLocalDate() == today) d.format(time) else shortDay(ms, today, zone)
    }
}
