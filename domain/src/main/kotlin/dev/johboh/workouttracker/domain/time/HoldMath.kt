package dev.johboh.workouttracker.domain.time

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.HoldTimer

/** Where a [HoldTimer] is at a given time: all from its timestamps. */
object HoldMath {
    const val GET_READY_MS = 2_000L
    const val SWITCH_MS = 5_000L
    const val ADJUST_MS = 15_000L
    const val MIN_TARGET_MS = 5_000L

    /** A shorter hold has no half-way beep: it would come right after the one at the start. */
    const val MIN_HALF_MS = 10_000L

    enum class Phase { GetReady, Hold, Switch }

    /**
     * [side]: 1 or 2 (the switch pause counts as side 2's). [elapsedMs]: time into this phase.
     * [remainingMs]: time left in it; null when it ends by hand (a stopwatch).
     */
    data class Position(val phase: Phase, val side: Int, val elapsedMs: Long, val remainingMs: Long?)

    /**
     * Sets of an exercise logged by time and no distance (a plank, a hang, a stretch; not a run or
     * the rower, where the time is the result) can be held, outside an EMOM (it has its own clock).
     */
    fun canHold(blockType: BlockType, fields: List<Field>): Boolean =
        blockType != BlockType.Emom && Field.Time in fields && Field.DistanceKM !in fields && Field.DistanceM !in fields

    /** Where [h] is at [now]; null once a countdown's last side has ended. */
    fun position(h: HoldTimer, now: Long): Position? {
        if (now < h.startsAt) return Position(Phase.GetReady, 1, now - (h.startsAt - GET_READY_MS), h.startsAt - now)
        val t = now - h.startsAt
        val target = h.targetMs
        if (target != null) {
            if (t < target) return Position(Phase.Hold, 1, t, target - t)
            if (h.sides < 2) return null
            val s = t - target
            if (s < SWITCH_MS) return Position(Phase.Switch, 2, s, SWITCH_MS - s)
            val t2 = s - SWITCH_MS
            return if (t2 < target) Position(Phase.Hold, 2, t2, target - t2) else null
        }
        val ended = h.side1EndedAt
        if (h.sides < 2 || ended == null) return Position(Phase.Hold, 1, t, null)
        val s = now - ended
        if (s < SWITCH_MS) return Position(Phase.Switch, 2, s, SWITCH_MS - s)
        return Position(Phase.Hold, 2, s - SWITCH_MS, null)
    }

    /** When a countdown ends by itself; null for a stopwatch. */
    fun endsAt(h: HoldTimer): Long? = h.targetMs?.let { h.startsAt + it * h.sides + (h.sides - 1) * SWITCH_MS }

    /** When the first of two sides ends (the switch pause starts), once known. */
    fun side1EndsAt(h: HoldTimer): Long? = if (h.sides < 2) null else h.targetMs?.let { h.startsAt + it } ?: h.side1EndedAt

    /** When the second side starts, once known. */
    fun side2StartsAt(h: HoldTimer): Long? = side1EndsAt(h)?.plus(SWITCH_MS)

    /** When half of a countdown is left, on each side; none for a short one or a stopwatch. */
    fun halvesAt(h: HoldTimer): List<Long> {
        val target = h.targetMs?.takeIf { it >= MIN_HALF_MS } ?: return emptyList()
        return listOfNotNull(h.startsAt, side2StartsAt(h)).map { it + target / 2 }
    }

    /**
     * The time to log when the hold is stopped at [now]: the time held, or for two sides the
     * shorter of them (stopped during the switch: the first side's). 0 during the get-ready.
     */
    fun heldMs(h: HoldTimer, now: Long): Long {
        val p = position(h, now) ?: return h.targetMs ?: 0
        val side1 = h.targetMs ?: ((h.side1EndedAt ?: now) - h.startsAt)
        return when (p.phase) {
            Phase.GetReady -> 0
            Phase.Hold -> if (p.side == 1) p.elapsedMs else minOf(side1, p.elapsedMs)
            Phase.Switch -> side1
        }
    }
}
