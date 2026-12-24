package dev.johboh.workouttracker.domain.rower

/**
 * What the first message after connecting says about the piece on the monitor, next to what was
 * known of it before the connection was lost. The monitor goes on rowing without the phone, and
 * shows a finished piece until a button is pressed: what was missed can be taken from there.
 */
enum class FirstLook {
    /** Nothing to carry on with: whatever is rowed from now on. */
    New,

    /** The piece from before the connection was lost, still being rowed. */
    GoesOn,

    /** The piece from before the connection was lost, finished meanwhile. */
    Finished,

    /** Another piece than the one before, started and finished meanwhile. */
    RowedMeanwhile,

    /** The piece that went into a set already. */
    AlreadyIn,

    /** A finished piece on a monitor not followed before: perhaps rowed just now, perhaps by someone else. */
    Found;

    companion object {
        /**
         * [before]: the piece followed on this same monitor, empty when there was none; [sent]: it
         * was filled into a set (or offered) already; [now]: the monitor's first message.
         */
        fun of(before: RowerPiece, sent: Boolean, now: Pm5.General): FirstLook {
            val ended = Pm5.State.ended(now.workoutState)
            val b = before.general ?: return if (ended && (now.elapsedSec > 0 || now.distanceM > 0)) Found else New
            val further = now.elapsedSec >= b.elapsedSec - SAME_SEC && now.distanceM >= b.distanceM - SAME_M
            val same = further && now.elapsedSec <= b.elapsedSec + SAME_SEC && now.distanceM <= b.distanceM + SAME_M
            return when {
                // Filled in while it was still being rowed: the rest of it is not another set.
                sent && (same || (further && !Pm5.State.ended(b.workoutState) && b.elapsedSec > 0)) -> AlreadyIn
                sent -> if (ended) RowedMeanwhile else New
                further -> if (ended) Finished else GoesOn
                else -> if (ended) RowedMeanwhile else New
            }
        }

        /** The monitor rounds a finished piece: up to a tenth of a second and a metre. */
        private const val SAME_SEC = 0.11
        private const val SAME_M = 1.0
    }
}
