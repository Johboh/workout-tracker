package dev.johboh.workouttracker.domain.time

import dev.johboh.workouttracker.domain.model.RestTimer
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode

/**
 * The sounds a session will make: the EMOM cues of every running EMOM, the end of a running rest
 * timer, and a held set's go, half way, switch sides and done. Played in-process while the app is visible and
 * by an exact alarm otherwise; both read this one schedule, so they always agree.
 */
object Alerts {
    enum class Kind {
        /** 1 beep: an interval or a hold starts, or half of it is left. */
        Beep,

        /** 2 beeps: 5 s before an interval ends. */
        DoubleBeep,

        /** The long tone after an EMOM's last interval. */
        LongTone,

        /** The rest timer has run out. */
        RestDone,
    }

    /** [hold]: a held set's cue, which has a sound setting of its own. */
    data class Alert(val at: Long, val kind: Kind, val hold: Boolean = false)

    /** All alerts at or after [from], in time order. Edit mode has no timers and no sounds. */
    fun upcoming(s: Session, from: Long): List<Alert> {
        if (s.mode != SessionMode.Live) return emptyList()
        val out = mutableListOf<Alert>()
        for (b in s.blocks) {
            for (c in EmomMath.cues(b, from)) {
                out += Alert(
                    c.at,
                    when (c.kind) {
                        EmomMath.CueKind.Start, EmomMath.CueKind.Half -> Kind.Beep
                        EmomMath.CueKind.Warning -> Kind.DoubleBeep
                        EmomMath.CueKind.End -> Kind.LongTone
                    },
                )
            }
        }
        val rest = s.rest
        if (rest is RestTimer.Running && rest.endsAt >= from) out += Alert(rest.endsAt, Kind.RestDone)
        // A held set: a beep when the hold starts (after the get-ready), when the second side does and
        // half way through each, two when it is time to switch sides, the long tone when a countdown is done.
        s.hold?.let { h ->
            val cues = listOfNotNull(
                h.startsAt to Kind.Beep,
                HoldMath.side1EndsAt(h)?.let { it to Kind.DoubleBeep },
                HoldMath.side2StartsAt(h)?.let { it to Kind.Beep },
                HoldMath.endsAt(h)?.let { it to Kind.LongTone },
            ) + HoldMath.halvesAt(h).map { it to Kind.Beep }
            for ((at, kind) in cues) if (at >= from) out += Alert(at, kind, hold = true)
        }
        // Two EMOMs can cue at the same moment: one sound is enough. Not a hold's instead: one of them can be muted.
        return out.sortedWith(compareBy<Alert> { it.at }.thenBy { it.kind.ordinal }).distinctBy { Triple(it.at, it.kind, it.hold) }
    }

    /** The alerts due at the earliest time at or after [from]: what the next alarm plays. */
    fun next(s: Session, from: Long): List<Alert> {
        val all = upcoming(s, from)
        val first = all.firstOrNull() ?: return emptyList()
        return all.takeWhile { it.at == first.at }
    }
}
