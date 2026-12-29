package dev.johboh.workouttracker.domain.rower

import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionOps
import kotlin.math.roundToInt

/**
 * The Concept2 PM5's Bluetooth messages (its "Bluetooth Smart Interface Definition"): a rowing
 * service with notifying characteristics, every number little-endian. Only what fills a set is
 * read. The layouts follow the definition as implemented by ergarcade/pm5-base and the workout
 * states as listed by raralabs/pm5-emulator; the same monitor runs the SkiErg and the BikeErg.
 */
object Pm5 {
    private const val BASE = "-43e5-11e4-916c-0800200c9a66"
    private fun uuid(short: String) = "ce06$short$BASE"

    /** Advertised by a PM5 (also its name, "PM5 430123456"). */
    val DISCOVERY_SERVICE = uuid("0000")
    val ROWING_SERVICE = uuid("0030")
    val GENERAL_STATUS = uuid("0031")
    val ADDITIONAL_STATUS = uuid("0032")
    val ADDITIONAL_STATUS_2 = uuid("0033")
    val SUMMARY = uuid("0039")
    val SUMMARY_2 = uuid("003a")
    const val CCCD = "00002902-0000-1000-8000-00805f9b34fb"

    /** The characteristics to subscribe to, in order. */
    val NOTIFY = listOf(GENERAL_STATUS, ADDITIONAL_STATUS, ADDITIONAL_STATUS_2, SUMMARY, SUMMARY_2)

    fun isPm5Name(name: String?): Boolean = name != null && name.startsWith("PM5")

    /** Workout states (0x0031 byte 8). */
    object State {
        const val WAIT_TO_BEGIN = 0
        const val ROW = 1
        const val WORKOUT_END = 10
        const val TERMINATE = 11
        const val LOGGED = 12
        const val REARM = 13

        fun ended(state: Int) = state == WORKOUT_END || state == TERMINATE || state == LOGGED
    }

    data class General(
        val elapsedSec: Double,
        val distanceM: Double,
        val workoutType: Int,
        val workoutState: Int,
        /** 1 while strokes are coming. */
        val rowing: Boolean,
        val dragFactor: Int,
    )

    data class Additional(
        val elapsedSec: Double,
        /** Strokes a minute; on a BikeErg the turns of the pedals. */
        val strokeRate: Int,
        /** Beats per minute; 0 without a heart rate belt. */
        val heartRate: Int,
        /** Seconds per 500 m. */
        val currentPaceSec: Double,
        val averagePaceSec: Double,
        /** Metres a second. */
        val speed: Double = 0.0,
    )

    data class Additional2(val elapsedSec: Double, val averageWatts: Int, val calories: Int)

    data class Summary(
        val elapsedSec: Double,
        val distanceM: Double,
        val averageStrokeRate: Int,
        val dragFactor: Int,
        val workoutType: Int,
        /** Seconds per 500 m; 0 when the message was too short to have it. */
        val averagePaceSec: Double,
        /** Beats per minute; 0 without a heart rate belt. */
        val averageHeartRate: Int = 0,
    )

    data class Summary2(val calories: Int, val watts: Int)

    /** A heart rate as sent: 0 or 255 stand for none. */
    private fun heartRate(b: ByteArray, i: Int) = u8(b, i).takeIf { it != 255 } ?: 0

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xff
    private fun u16(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
    private fun u24(b: ByteArray, i: Int) = u16(b, i) or (u8(b, i + 2) shl 16)

    fun general(b: ByteArray): General? = if (b.size < 19) null else General(
        elapsedSec = u24(b, 0) * 0.01,
        distanceM = u24(b, 3) * 0.1,
        workoutType = u8(b, 6),
        workoutState = u8(b, 8),
        rowing = u8(b, 9) == 1,
        dragFactor = u8(b, 18),
    )

    fun additional(b: ByteArray): Additional? = if (b.size < 11) null else Additional(
        elapsedSec = u24(b, 0) * 0.01,
        strokeRate = u8(b, 5),
        heartRate = heartRate(b, 6),
        currentPaceSec = u16(b, 7) * 0.01,
        averagePaceSec = u16(b, 9) * 0.01,
        speed = u16(b, 3) * 0.001,
    )

    fun additional2(b: ByteArray): Additional2? = if (b.size < 8) null else Additional2(
        elapsedSec = u24(b, 0) * 0.01,
        averageWatts = u16(b, 4),
        calories = u16(b, 6),
    )

    fun summary(b: ByteArray): Summary? = if (b.size < 18) null else Summary(
        elapsedSec = u24(b, 4) * 0.01,
        distanceM = u24(b, 7) * 0.1,
        averageStrokeRate = u8(b, 10),
        dragFactor = u8(b, 15),
        workoutType = u8(b, 17),
        averagePaceSec = if (b.size >= 20) u16(b, 18) * 0.1 else 0.0,
        averageHeartRate = heartRate(b, 12),
    )

    fun summary2(b: ByteArray): Summary2? = if (b.size < 12) null else Summary2(calories = u16(b, 8), watts = u16(b, 10))
}

/**
 * One piece on the erg as it goes: the latest of each message, and the stroke and heart rates seen
 * while rowing (the live messages carry no average). [finished] once the monitor sent its summary or
 * said the workout ended.
 */
data class RowerPiece(
    val general: Pm5.General? = null,
    val additional: Pm5.Additional? = null,
    val additional2: Pm5.Additional2? = null,
    val summary: Pm5.Summary? = null,
    val summary2: Pm5.Summary2? = null,
    val strokeRates: List<Int> = emptyList(),
    val heartRates: List<Int> = emptyList(),
) {
    val elapsedSec: Double get() = summary?.elapsedSec ?: general?.elapsedSec ?: 0.0
    val distanceM: Double get() = summary?.distanceM ?: general?.distanceM ?: 0.0
    val started: Boolean get() = elapsedSec > 0 || distanceM > 0
    val finished: Boolean get() = summary != null || general?.workoutState?.let(Pm5.State::ended) == true

    /** [s] sums up this piece (the monitor rounds it). */
    fun isSamePiece(s: Pm5.Summary): Boolean = isSamePiece(s.elapsedSec, s.distanceM)

    fun isSamePiece(p: RowerPiece): Boolean = isSamePiece(p.elapsedSec, p.distanceM)

    private fun isSamePiece(sec: Double, m: Double) = Math.abs(sec - elapsedSec) <= 0.11 && Math.abs(m - distanceM) <= 1.0

    /**
     * [g] is about another piece than this one, which is over: the monitor is ready for the next, or rows and counts
     * from the start again. A finished piece is never another one, although its clock can be a little behind the
     * summary, which rounds the time.
     */
    fun isFollowedBy(g: Pm5.General): Boolean = when {
        g.workoutState == Pm5.State.WAIT_TO_BEGIN || g.workoutState == Pm5.State.REARM -> true
        Pm5.State.ended(g.workoutState) -> false
        else -> g.elapsedSec < elapsedSec
    }

    /** Seconds per 500 m over the piece: the monitor's average, else worked out. */
    val averagePaceSec: Double?
        get() = summary?.averagePaceSec?.takeIf { it > 0 }
            ?: additional?.averagePaceSec?.takeIf { it > 0 }
            ?: if (distanceM > 0) elapsedSec * 500 / distanceM else null

    /**
     * Seconds per [metres] right now, else over the piece. Per 500 m as the monitor says it; any other distance is
     * worked out from metres and seconds, because the monitor's own pace is per 500 m.
     */
    fun paceSec(metres: Int): Double? = if (metres == 500) {
        additional?.currentPaceSec?.takeIf { it > 0 } ?: averagePaceSec
    } else {
        additional?.speed?.takeIf { it > 0 && !finished }?.let { metres / it }
            ?: if (distanceM > 0) elapsedSec * metres / distanceM else null
    }

    val averageStrokeRate: Int?
        get() = summary?.averageStrokeRate?.takeIf { it > 0 }
            ?: average(strokeRates)

    /** From a heart rate belt paired with the monitor; null without one. */
    val averageHeartRate: Int?
        get() = summary?.averageHeartRate?.takeIf { it > 0 } ?: average(heartRates)

    private fun average(of: List<Int>): Int? = of.takeIf { it.isNotEmpty() }?.let { (it.sum().toDouble() / it.size).roundToInt() }

    val calories: Int? get() = (summary2?.calories ?: additional2?.calories)?.takeIf { it > 0 }

    fun with(g: Pm5.General) = copy(general = g)
    fun with(a: Pm5.Additional) = copy(
        additional = a,
        strokeRates = if (a.strokeRate > 0 && general?.rowing != false) strokeRates + a.strokeRate else strokeRates,
        heartRates = if (a.heartRate > 0 && general?.rowing != false) heartRates + a.heartRate else heartRates,
    )
    fun with(a: Pm5.Additional2) = copy(additional2 = a)
    fun with(s: Pm5.Summary) = copy(summary = s)
    fun with(s: Pm5.Summary2) = copy(summary2 = s)

    /**
     * The piece as a set of an exercise with [fields]: distance (km or m), time, pace per 500 m,
     * stroke rate, calories and heart rate, each only where the exercise has the column.
     */
    fun values(fields: List<Field>, base: SetValues = SetValues()): SetValues {
        var v = base
        if (Field.DistanceKM in fields) v = v.with(Field.DistanceKM, Math.round(distanceM) / 1000.0)
        if (Field.DistanceM in fields) v = v.with(Field.DistanceM, Math.round(distanceM).toDouble())
        if (Field.Time in fields) v = v.with(Field.Time, elapsedSec)
        if (Field.TimePer500 in fields) averagePaceSec?.let { v = v.with(Field.TimePer500, Math.round(it).toDouble()) }
        if (Field.Rpm in fields) averageStrokeRate?.let { v = v.with(Field.Rpm, it.toDouble()) }
        if (Field.Calories in fields) calories?.let { v = v.with(Field.Calories, it.toDouble()) }
        if (Field.HeartRate in fields) averageHeartRate?.let { v = v.with(Field.HeartRate, it.toDouble()) }
        return v
    }
}

/** A finished piece into the workout: it fills the exercise's next set and ticks it. */
object RowerFill {
    /** The set the next piece goes into: the exercise's first set not done yet. */
    fun target(s: Session, exerciseId: Long): Long? =
        s.blocks.flatMap { it.exercises }.firstOrNull { it.id == exerciseId }?.sets?.firstOrNull { !it.done }?.id

    /**
     * Fills the next set of [exerciseId] with [piece] (the columns the piece has; the set keeps its
     * others) and ticks it; with every set done, a set is added for it (in an exercise block).
     * Unchanged when nothing was rowed.
     */
    fun apply(s: Session, exerciseId: Long, piece: RowerPiece, now: Long, options: SessionOps.TickOptions = SessionOps.TickOptions()): Session {
        if (!piece.started) return s
        val base = if (target(s, exerciseId) == null) SessionOps.addSet(s, exerciseId) else s
        val setId = target(base, exerciseId) ?: return s
        val loc = SessionOps.locate(base, setId) ?: return s
        val filled = SessionOps.setFields(base, setId, loc.exercise.fields, piece.values(loc.exercise.fields, loc.exercise.sets[loc.index].values))
        return SessionOps.tick(filled, setId, now, options)
    }
}
