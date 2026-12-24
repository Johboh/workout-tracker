package dev.johboh.workouttracker.domain.time

import dev.johboh.workouttracker.domain.format.BlockInference
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.stats.Estimate
import java.util.Locale

/** The start and end on the Finish screen. */
object FinishTimes {
    const val STALE_AFTER_MS = 3 * 60 * 60 * 1000L
    const val PAD_AFTER_LAST_TICK_MS = 5 * 60 * 1000L

    data class Defaults(
        val start: Long,
        val end: Long,
        /** True when the end is the last tick + 5 min instead of now: the workout was left open. */
        val endFromLastTick: Boolean,
    )

    enum class Problem(val message: String) {
        EndNotAfterStart("The end must be after the start"),
        StartInFuture("The start cannot be in the future"),
        EndInFuture("The end cannot be in the future"),
    }

    fun defaults(session: Session, now: Long): Defaults {
        val mode = session.mode
        if (mode is SessionMode.Edit) return Defaults(session.startedAt, mode.originalEnd, false)
        val lastTick = session.sets.mapNotNull { it.checkedAt }.maxOrNull()
        if (lastTick != null && now - lastTick > STALE_AFTER_MS) {
            val end = maxOf(lastTick + PAD_AFTER_LAST_TICK_MS, session.startedAt + 1)
            return Defaults(session.startedAt, minOf(end, now), endFromLastTick = true)
        }
        return Defaults(session.startedAt, maxOf(now, session.startedAt + 1), false)
    }

    fun validate(start: Long, end: Long, now: Long): List<Problem> = buildList {
        if (end <= start) add(Problem.EndNotAfterStart)
        if (start > now) add(Problem.StartInFuture)
        if (end > now) add(Problem.EndInFuture)
    }

    private const val MIN_SET_MS = 45_000L
    private const val MAX_SET_MS = 6 * 60_000L

    /**
     * When the workout should be done at this pace, or null when nothing is left (or not live).
     * The pace is the time from the start to the last tick over the sets done (from 3 done; until
     * then [Estimate.SET_MS]), kept between 45 s and 6 min; an EMOM's sets take their interval.
     */
    fun estimatedEnd(session: Session, now: Long): Long? {
        if (session.mode != SessionMode.Live) return null
        val done = session.sets.mapNotNull { it.checkedAt }.toList()
        val pace = if (done.size >= 3) ((done.max() - session.startedAt) / done.size).coerceIn(MIN_SET_MS, MAX_SET_MS) else Estimate.SET_MS
        var left = 0L
        var any = false
        for (b in session.blocks) for (e in b.exercises) for (set in e.sets) {
            if (set.done) continue
            any = true
            left += if (b.type == BlockType.Emom) (b.intervalSec ?: BlockInference.DEFAULT_EMOM_INTERVAL_SEC) * 1000L else pace
        }
        return if (any) now + left else null
    }

    /** "31 min", "1 h 05 min". */
    fun formatDuration(ms: Long): String {
        val minutes = ms.coerceAtLeast(0) / 60_000
        return if (minutes < 60) "$minutes min" else String.format(Locale.ROOT, "%d h %02d min", minutes / 60, minutes % 60)
    }
}
