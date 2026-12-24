package dev.johboh.workouttracker.domain.time

import dev.johboh.workouttracker.domain.format.BlockInference
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.EmomRun
import dev.johboh.workouttracker.domain.model.RestTimer
import dev.johboh.workouttracker.domain.model.SBlock

/**
 * EMOM timing, always computed from timestamps so it is right after process death or days in the
 * background. Interval k (0-based) is exercise k mod n of round k / n, where n is the number of
 * exercises: 2 exercises × 5 rounds at 60 s is 10 intervals, 10 min.
 */
object EmomMath {

    data class Position(
        /** 0 until [count]; equal to [count] when the EMOM is over. */
        val index: Int,
        val count: Int,
        val round: Int,
        val exerciseIndex: Int,
        /** Time left in the current interval. */
        val remainingMs: Long,
        val finished: Boolean,
        val paused: Boolean = false,
        /** Before the first interval: the get-ready time left ([remainingMs] counts it too). */
        val getReadyMs: Long = 0,
    )

    enum class CueKind {
        /** An interval starts: 1 beep. */
        Start,

        /** Half the interval is left: 1 beep. */
        Half,

        /** [WARNING_MS] before the interval ends: 2 beeps. */
        Warning,

        /** The last interval has ended: 1 long tone. */
        End,
    }

    data class Cue(val at: Long, val kind: CueKind, val blockId: Long)

    const val WARNING_MS = 5_000L

    fun intervalMs(block: SBlock): Long =
        (block.intervalSec ?: BlockInference.DEFAULT_EMOM_INTERVAL_SEC) * 1000L

    fun intervalCount(block: SBlock): Int = block.rounds * block.exercises.size

    /** The exercise index and the set index (the round) of interval [k]. */
    fun slot(block: SBlock, k: Int): Pair<Int, Int> {
        val n = block.exercises.size.coerceAtLeast(1)
        return k % n to k / n
    }

    /**
     * How long the EMOM has run at [now]: pauses left out, frozen while paused and once stopped.
     * Frozen means exactly the pause or stop time, even if [now] lags it (the screen's clock ticks
     * once a second), so a paused countdown never moves.
     */
    fun activeMs(run: EmomRun, now: Long): Long =
        ((run.pausedAt ?: run.stoppedAt ?: now) - run.startedAt - run.pausedMs).coerceAtLeast(0)

    /** Where the EMOM is at [now]; null if it has not been started. A stopped EMOM stays where it stopped. */
    fun position(block: SBlock, now: Long): Position? {
        val run = block.emom ?: return null
        val count = intervalCount(block)
        val interval = intervalMs(block)
        // Started with a get-ready: the first interval starts at startedAt, still to come.
        val ready = run.startedAt + run.pausedMs - (run.pausedAt ?: now)
        if (ready > 0 && run.stoppedAt == null && count > 0) {
            return Position(0, count, 0, 0, interval + ready, finished = false, paused = run.paused, getReadyMs = ready)
        }
        val t = activeMs(run, now)
        val k = (t / interval).toInt()
        if (k >= count) return Position(count, count, block.rounds, 0, 0, finished = true)
        val n = block.exercises.size
        return Position(k, count, k / n, k % n, interval - t % interval, finished = run.stoppedAt != null, paused = run.paused)
    }

    /** Started and not over: running or paused, not stopped, intervals still to go. */
    fun isOn(block: SBlock, now: Long): Boolean {
        val run = block.emom ?: return false
        return block.type == BlockType.Emom && run.stoppedAt == null && elapsedIntervals(block, now) < intervalCount(block)
    }

    /** How many intervals have fully elapsed at [now]. */
    fun elapsedIntervals(block: SBlock, now: Long): Int {
        val run = block.emom ?: return 0
        return (activeMs(run, now) / intervalMs(block)).toInt().coerceAtMost(intervalCount(block))
    }

    /**
     * The automatic tick of interval [k]: the end of that interval, exactly. Right for intervals
     * ending after the last pause; those that ended before it were ticked when it paused.
     */
    fun tickTime(block: SBlock, k: Int): Long = block.emom!!.let { it.startedAt + it.pausedMs } + (k + 1) * intervalMs(block)

    /** All sound cues of [block] at or after [from], in time order. None while paused. */
    fun cues(block: SBlock, from: Long, warningMs: Long = WARNING_MS): List<Cue> {
        if (block.type != BlockType.Emom) return emptyList()
        val run = block.emom ?: return emptyList()
        if (run.pausedAt != null) return emptyList()
        val interval = intervalMs(block)
        val count = intervalCount(block)
        val until = run.stoppedAt ?: Long.MAX_VALUE
        val base = run.startedAt + run.pausedMs
        val out = mutableListOf<Cue>()
        for (k in 0 until count) {
            val s = base + k * interval
            out += Cue(s, CueKind.Start, block.id)
            out += Cue(s + interval / 2, CueKind.Half, block.id)
            // The warning only makes sense when it comes after the half-way beep.
            if (interval - warningMs > interval / 2) out += Cue(s + interval - warningMs, CueKind.Warning, block.id)
        }
        out += Cue(base + count * interval, CueKind.End, block.id)
        return out.filter { it.at >= from && it.at < until }
    }
}

object RestTimers {
    const val DEFAULT_MS = 120_000L

    fun remainingMs(rest: RestTimer, now: Long): Long = when (rest) {
        is RestTimer.Running -> (rest.endsAt - now).coerceAtLeast(0)
        is RestTimer.Paused -> rest.remainingMs
    }

    fun isFinished(rest: RestTimer, now: Long): Boolean = rest is RestTimer.Running && now >= rest.endsAt

    /** How long ago the rest ended (0 while it runs or is paused): the bar counts up from there. */
    fun overMs(rest: RestTimer, now: Long): Long =
        if (rest is RestTimer.Running) (now - rest.endsAt).coerceAtLeast(0) else 0

    /** After this long over, the rest bar closes by itself, so an old "Rest over" does not linger. */
    const val STALE_MS = 5 * 60_000L

    fun isStale(rest: RestTimer?, now: Long): Boolean = rest != null && overMs(rest, now) > STALE_MS
}

/**
 * When the screen's clock should tick next. Each timer counts in whole seconds from its own
 * start (the workout's elapsed time from its start, an EMOM's countdown from its start, rest
 * from its end, a hold from its start), and the sounds play exactly on those seconds. Ticking
 * on the wall clock's seconds instead showed each number up to a second late: the half-way beep
 * came while the EMOM still showed 0:31. So the screen ticks on every timer's seconds.
 */
object ScreenTicks {
    /** Just after the second, so the time read then is past it. */
    const val MARGIN_MS = 2L

    /** The milliseconds to wait from [now] until the next second of any timer of [s]. */
    fun delayMs(s: dev.johboh.workouttracker.domain.model.Session?, now: Long): Long {
        val phases = mutableListOf<Long>()
        if (s != null) {
            phases += s.startedAt
            for (b in s.blocks) {
                val run = b.emom ?: continue
                if (run.pausedAt == null && run.stoppedAt == null) phases += run.startedAt + run.pausedMs
            }
            (s.rest as? RestTimer.Running)?.let { phases += it.endsAt }
            s.hold?.let { phases += it.startsAt }
        }
        if (phases.isEmpty()) phases += 0L
        return phases.minOf { p -> Math.floorMod(p - now, 1000L).let { if (it == 0L) 1000L else it } } + MARGIN_MS
    }
}
