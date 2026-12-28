package dev.johboh.workouttracker.ui.common

import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.SBlock
import dev.johboh.workouttracker.domain.model.SExercise
import dev.johboh.workouttracker.domain.model.SSet
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.time.EmomMath
import java.math.BigDecimal
import java.math.RoundingMode

/** How set values are shown and stepped in the UI. */
object Values {
    /** "60", "62.5", "0.25"; null as "". */
    fun number(v: Double?): String {
        if (v == null) return ""
        if (v % 1.0 == 0.0 && kotlin.math.abs(v) < 1e15) return v.toLong().toString()
        return BigDecimal(v).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }

    /** A large total in whole numbers, by thousands: "5 631" (the spaces do not break). */
    fun total(v: Double): String = "%,d".format(java.util.Locale.ROOT, Math.round(v)).replace(',', '\u00A0')

    /** Seconds as "0:45", "12:30" or "1:02:03". */
    fun duration(sec: Int?): String {
        if (sec == null) return ""
        val h = sec / 3600
        val m = sec % 3600 / 60
        val s = sec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    /** Seconds per 500 m as a rower shows it: "1:59.6", "2:03". */
    fun pace(sec: Double): String {
        val tenths = Math.round(sec * 10)
        return duration((tenths / 10).toInt()) + if (tenths % 10 == 0L) "" else ".${tenths % 10}"
    }

    /** A countdown, rounded up to whole seconds so it reaches 0:00 only at the end: "1:05". */
    fun clock(ms: Long): String = duration(((ms.coerceAtLeast(0) + 999) / 1000).toInt())

    /** Elapsed time, rounded down: "0:42", "1:05:09". */
    fun elapsed(ms: Long): String = duration((ms.coerceAtLeast(0) / 1000).toInt())

    fun format(field: Field, v: Double?): String = when (field) {
        Field.Time -> duration(v?.toInt())
        Field.TimePer500 -> v?.let(::pace).orEmpty()
        else -> number(v)
    }

    /** The column header. */
    fun label(field: Field): String = when (field) {
        Field.Weight -> "kg"
        Field.Bodyweight -> "bw"
        Field.ExtraWeight -> "+kg"
        Field.DistanceKM -> "km"
        Field.DistanceM -> "m"
        Field.Reps -> "reps"
        Field.Rpm -> "rpm"
        Field.TimePer500 -> "/500m"
        Field.Calories -> "kcal"
        Field.HeartRate -> "bpm"
        Field.Time -> "time"
    }

    /** The +/− step on the number pad. */
    fun step(field: Field): Double = when (field) {
        Field.Weight, Field.ExtraWeight -> 2.5
        Field.DistanceKM -> 0.1
        Field.DistanceM -> 5.0
        Field.Time -> 5.0
        else -> 1.0
    }

    /** Minutes and seconds, in the cells and on the number pad: a time, and the time per 500 m. */
    fun isClock(field: Field): Boolean = field == Field.Time || field == Field.TimePer500

    fun allowsDecimal(field: Field): Boolean = when (field) {
        Field.Reps, Field.Time, Field.TimePer500, Field.Rpm, Field.Calories, Field.HeartRate -> false
        else -> true
    }

    /** The number pad's bottom-left key: ":" for a time, "." for a number with decimals, else none. */
    fun padSeparator(field: Field): String = when {
        isClock(field) -> ":"
        allowsDecimal(field) -> "."
        else -> ""
    }

    /**
     * The fields shown as inputs: templates plan only the planned ones; bodyweight is never per
     * set; rpm, /500m, kcal and bpm only once one has a value, or when asked for.
     */
    fun inputFields(ex: SExercise, live: Boolean): List<Field> =
        (ex.fields - ex.hiddenFields.toSet()).filter { it != Field.Bodyweight && (live || it.planned) }

    /** "rpm, /500m, kcal, bpm": the fields a workout can also fill for [ex]; null when none is hidden. */
    fun hiddenLabel(ex: SExercise): String? = ex.hiddenFields.takeIf { it.isNotEmpty() }?.joinToString(", ", transform = ::label)

    /** EMOM wording: "minute" when the interval is a minute, else "interval". */
    fun intervalWord(b: SBlock): String = if (EmomMath.intervalMs(b) == 60_000L) "minute" else "interval"

    /** "minutes" (or "intervals") in an EMOM, "rounds" in a circuit; singular for 1. */
    fun roundWord(b: SBlock, n: Int): String {
        val w = if (b.type == dev.johboh.workouttracker.domain.model.BlockType.Emom) intervalWord(b) else "round"
        return if (n == 1) w else "${w}s"
    }

    /** The length of [intervals] intervals of an EMOM: "10 min", or "7:30" when not whole minutes. */
    fun emomLength(b: SBlock, intervals: Int): String {
        val sec = (EmomMath.intervalMs(b) / 1000 * intervals).toInt()
        return if (sec % 60 == 0) "${sec / 60} min" else duration(sec)
    }

    /** The intervals of EMOM round [round] in words: "minute 3", "minutes 3–4". */
    fun emomRound(b: SBlock, round: Int): String {
        val n = b.exercises.size.coerceAtLeast(1)
        val first = round * n + 1
        return if (n == 1) "${intervalWord(b)} $first" else "${intervalWord(b)}s $first–${first + n - 1}"
    }

    /** The EMOM interval of [exerciseIndex]'s set [round], 1-based in words: "minute 3". */
    fun emomInterval(b: SBlock, exerciseIndex: Int, round: Int): String =
        "${intervalWord(b)} ${round * b.exercises.size + exerciseIndex + 1}"

    /** Where a set is, in words: "Bench Press · set 2", "Ski-Erg · round 1", "Plank · minute 4". */
    fun place(loc: SessionOps.SetLocation): String = when (loc.block.type) {
        BlockType.Exercise -> "${loc.exercise.name} · set ${loc.index + 1}"
        BlockType.Circuit -> "${loc.exercise.name} · round ${loc.index + 1}"
        BlockType.Emom -> "${loc.exercise.name} · ${emomInterval(loc.block, loc.block.exercises.indexOfFirst { it.id == loc.exercise.id }, loc.index)}"
    }

    fun blockLabel(type: BlockType): String = when (type) {
        BlockType.Exercise -> "Exercise"
        BlockType.Circuit -> "Circuit"
        BlockType.Emom -> "EMOM"
    }

    /**
     * One set in words: "60 kg × 8", "+5 kg × 6", "24 kg · 32 m", "0:45",
     * "2 km · 8:00 · 2:00 /500m · 28 rpm · 134 kcal · 152 bpm".
     */
    fun describe(values: SetValues, fields: List<Field>): String {
        val parts = mutableListOf<String>()
        val has = fields.toSet()
        fun v(f: Field) = values[f]
        if (Field.Weight in has && v(Field.Weight) != null) parts += "${number(v(Field.Weight))} kg"
        if (Field.ExtraWeight in has && (v(Field.ExtraWeight) ?: 0.0) != 0.0) parts += "+${number(v(Field.ExtraWeight))} kg"
        val load = parts.joinToString(" ")
        val rest = mutableListOf<String>()
        if (Field.Reps in has && v(Field.Reps) != null) rest += "${number(v(Field.Reps))}"
        if (Field.DistanceKM in has && v(Field.DistanceKM) != null) rest += "${number(v(Field.DistanceKM))} km"
        if (Field.DistanceM in has && v(Field.DistanceM) != null) rest += "${number(v(Field.DistanceM))} m"
        if (Field.Time in has && v(Field.Time) != null) rest += duration(v(Field.Time)?.toInt())
        // The results: only those there are (0 stands for not filled in).
        fun result(f: Field) = v(f)?.takeIf { f in has && it > 0 }
        result(Field.TimePer500)?.let { rest += "${pace(it)} /500m" }
        result(Field.Rpm)?.let { rest += "${number(it)} rpm" }
        result(Field.Calories)?.let { rest += "${number(it)} kcal" }
        result(Field.HeartRate)?.let { rest += "${number(it)} bpm" }
        return when {
            load.isNotEmpty() && rest.isNotEmpty() && Field.Reps in has && v(Field.Reps) != null && rest.size == 1 -> "$load × ${rest[0]}"
            load.isNotEmpty() && rest.isNotEmpty() -> "$load · ${rest.joinToString(" · ")}"
            load.isNotEmpty() -> load
            rest.isNotEmpty() -> if (Field.Reps in has && rest.size == 1 && v(Field.Reps) != null) "${rest[0]} reps" else rest.joinToString(" · ")
            else -> "–"
        }
    }

    fun flags(set: SSet): String = listOfNotNull(
        "warm-up".takeIf { set.warmup },
        "max".takeIf { set.max },
        "to failure".takeIf { set.fail },
    ).joinToString(", ")
}

/** A key of the number pad. */
sealed interface PadKey {
    data class Digit(val d: Int) : PadKey
    data object Dot : PadKey
    data object Back : PadKey
    data object Clear : PadKey
    data object Plus : PadKey
    data object Minus : PadKey
}

/**
 * The number pad's text buffer for one cell. The first key typed after opening replaces the value
 * ([fresh]); time is typed as digits filling from the right, so "1", "3", "0" is 1:30, or with
 * ":" between the parts, so "1", ":", "3", "0" is 1:30 too, and "4", "5", ":" is 45:00. A pace is
 * typed the same way; the tenths of one that came from elsewhere ("1:59.6") stay until it is changed.
 */
data class PadBuffer(val field: Field, val text: String, val fresh: Boolean = true) {

    /** The value the buffer stands for; time in seconds. */
    val value: Double?
        get() = when {
            text.isEmpty() -> null
            Values.isClock(this.field) -> timeToSeconds(text)
            else -> text.toDoubleOrNull()
        }

    fun press(key: PadKey): PadBuffer = when (key) {
        is PadKey.Digit -> typed((if (fresh) "" else text) + key.d)
        PadKey.Dot -> when {
            // ":" for a time: what comes next is the next part (seconds after minutes). At most
            // h:m:s, and not two in a row.
            Values.isClock(field) -> when {
                fresh || text.isEmpty() -> copy(text = "0:", fresh = false)
                text.count { it == ':' } >= 2 || text.endsWith(':') || '.' in text -> this
                else -> copy(text = "$text:", fresh = false)
            }
            !Values.allowsDecimal(field) -> this
            fresh -> copy(text = "0.", fresh = false)
            '.' in text -> this
            text.isEmpty() -> copy(text = "0.", fresh = false)
            else -> copy(text = "$text.", fresh = false)
        }
        PadKey.Back -> if (fresh) copy(text = "", fresh = false) else copy(text = text.dropLast(1), fresh = false)
        PadKey.Clear -> copy(text = "", fresh = false)
        PadKey.Plus -> stepped(+1)
        PadKey.Minus -> stepped(-1)
    }

    private fun typed(t: String): PadBuffer {
        val clean = when {
            // After a ":" the part being typed holds two digits; more are ignored.
            Values.isClock(field) -> if (':' in t) t.takeIf { it.substringAfterLast(':').length <= 2 } ?: text else t.trimStart('0').take(6)
            else -> {
                val dot = t.indexOf('.')
                val limited = if (dot >= 0) t.take(dot + 3) else t
                limited.trimStart('0').let { if (it.isEmpty() || it.startsWith('.')) "0$it" else it }.take(8)
            }
        }
        return copy(text = if (Values.isClock(field) && clean.isEmpty()) "" else clean, fresh = false)
    }

    private fun stepped(dir: Int): PadBuffer {
        val next = ((value ?: 0.0) + dir * Values.step(field)).coerceAtLeast(0.0)
        val rounded = BigDecimal(next).setScale(3, RoundingMode.HALF_UP).toDouble()
        return of(field, rounded).copy(fresh = false)
    }

    companion object {
        fun of(field: Field, value: Double?): PadBuffer = PadBuffer(
            field = field,
            text = when {
                value == null -> ""
                field == Field.TimePer500 && Math.round(value * 10) % 10 != 0L -> Values.pace(value)
                Values.isClock(field) -> secondsToDigits(Math.round(value).toInt())
                else -> Values.number(value)
            },
        )

        /**
         * A time as typed: digits alone fill from the right ([digitsToSeconds]); with ":" the parts
         * are h:m:s from the right, an empty part 0. "1:30" → 90 s, "45:" → 45 min, "1:2:3" → 3723 s,
         * "1:59.6" → 119.6 s.
         */
        fun timeToSeconds(t: String): Double {
            if (':' !in t) return digitsToSeconds(t).toDouble()
            val parts = t.split(':').map { it.toDoubleOrNull() ?: 0.0 }.reversed()
            return parts.getOrElse(0) { 0.0 } + parts.getOrElse(1) { 0.0 } * 60 + parts.getOrElse(2) { 0.0 } * 3600
        }

        /** "130" → 90 s; "10000" → 1 h. Each pair of digits from the right is s, m, h. */
        fun digitsToSeconds(d: String): Int {
            val p = d.padStart(6, '0').takeLast(6)
            return p.substring(0, 2).toInt() * 3600 + p.substring(2, 4).toInt() * 60 + p.substring(4, 6).toInt()
        }

        fun secondsToDigits(sec: Int): String {
            val h = sec / 3600
            val m = sec % 3600 / 60
            val s = sec % 60
            return "%02d%02d%02d".format(h, m, s).trimStart('0')
        }

        /** How the buffer reads on the pad, e.g. "1:30" while typing a time. */
        fun display(b: PadBuffer): String = when {
            Values.isClock(b.field) -> Values.format(b.field, b.value)
            else -> b.text
        }
    }
}
