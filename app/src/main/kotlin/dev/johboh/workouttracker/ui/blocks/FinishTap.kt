package dev.johboh.workouttracker.ui.blocks

/**
 * Two quick taps on the workout's last unticked set: the first ticks it as usual, the second
 * (within [timeoutMs]) finishes the workout instead of unticking it. Any other tap is a plain
 * tick or untick.
 */
internal class FinishTap(private val timeoutMs: Long) {
    enum class Action { Tick, Finish }

    private var armedAt: Long? = null

    /** A tap at [now]; [last]: the set is the workout's only one not done yet. */
    fun tap(now: Long, last: Boolean): Action {
        val armed = armedAt
        armedAt = null
        if (armed != null && now - armed <= timeoutMs) return Action.Finish
        if (last) armedAt = now
        return Action.Tick
    }
}
