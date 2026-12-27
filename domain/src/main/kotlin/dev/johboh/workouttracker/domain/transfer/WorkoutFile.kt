package dev.johboh.workouttracker.domain.transfer

import dev.johboh.workouttracker.domain.format.TimeCodec
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Setup
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The file as a whole cannot be read; the message is for the user. */
class UnreadableWorkouts(message: String) : Exception(message)

/**
 * A CSV file with workouts, read by the rules of the server's transfer.py: a workout with a line that cannot be
 * read is left out whole, so that none is half imported.
 */
class WorkoutFile private constructor(now: Long) {
    data class BadLine(val line: Int, val message: String)

    /** The sets of each workout that is whole, by its start, in the order of the file. */
    val workouts = LinkedHashMap<Long, List<Entry>>()
    val unreadable = mutableListOf<BadLine>()
    val notes = mutableListOf<String>()

    /** Lines with a set, and workouts left out because one of theirs cannot be read. */
    var sets = 0
        private set
    var leftOut = 0
        private set

    /** The columns it has that are used; the setup ones are one: [Columns.SETUP]. */
    var columns: Set<String> = emptySet()
        private set
    private val latest = now + 2 * 86_400_000L

    private class Line(val values: MutableMap<String, Any?>)

    private fun read(text: String) {
        val head = text.substringBefore('\n')
        val separator = ",;\t".maxBy { c -> head.count { it == c } }
        val rows = Csv.read(text, separator).iterator()
        try {
            read(rows, separator)
        } catch (e: Csv.Broken) {
            throw UnreadableWorkouts("Line ${e.line} cannot be read as CSV: ${e.message}.")
        }
    }

    private fun read(rows: Iterator<Csv.Row>, separator: Char) {
        val comma = separator != ',' // then a comma can be a decimal comma
        val first = if (rows.hasNext()) rows.next() else null
        val header = first?.values.orEmpty().map { it.trim() }
        val names = mutableListOf<String?>()
        for (h in header) {
            val name = if (h == "calories" && "calories" in names) Columns.EATEN else h
            names += name.takeIf { (it in Columns.SHARED || it in Columns.OWN) && it !in names }
        }
        val missing = Columns.REQUIRED.filter { it !in names }
        if (missing.isNotEmpty()) {
            throw UnreadableWorkouts(
                "This is not a workout file that can be read here: it has no column ${missing.joinToString(" or ")}. " +
                    "Its first line must name the columns, as in a file exported from here.",
            )
        }
        val ignored = header.filterIndexed { i, h -> names[i] == null && h.isNotEmpty() }

        val found = LinkedHashMap<Long, MutableList<Line>>()
        val firstLine = HashMap<Long, Int>()
        val specials = LinkedHashMap<String, Int>()
        val broken = HashSet<Long>()
        // After a line whose workout is unknown: the name on it, or any.
        var lost: Lost? = null
        var beforeName: String? = null
        var beforeStart: Long? = null
        var endOfLast = first?.lastLine ?: 0
        for (row in rows) {
            val line = endOfLast + 1
            endOfLast = row.lastLine
            if (row.values.all { it.isBlank() }) continue
            sets++
            val e = HashMap<String, Any?>()
            val problems = mutableListOf<String>()
            names.zip(row.values).forEach { (c, v) ->
                if (c != null) try { e[c] = value(c, v, comma) } catch (x: NotReadable) { problems += x.message!! }
            }
            if (row.values.size != header.size) problems += "${row.values.size} values where the first line has ${header.size}"
            val start = e["start"] as Long?
            val name = e["workout"] as String?
            if (start != null && start !in 1_000_000_000_000..latest) problems += "the start time is " + if (start > latest) "in the future" else "before 2001"
            if (e["exercise"] == null && problems.none { it.startsWith("exercise") }) problems += "no exercise"
            if (start == null && problems.none { it.startsWith("start") }) problems += "no start time"
            // A line that cannot be placed belongs, by its name, to the workout before or after it. One that runs
            // over several lines (a quote too many) may have swallowed sets of both.
            val several = endOfLast > line
            if (several && names.zip(row.values).any { (c, v) -> '\n' in v && (c == "workout" || c == "exercise" || v.count { it == separator } >= header.size / 2) }) {
                problems += "a text with whole lines in it"
            }
            val swallowed = problems.isNotEmpty() && several
            if (swallowed) problems += "it runs on to line $endOfLast: a quote is missing or one too many"
            if (start != null && beforeStart != start && start in found) {
                problems += "its workout has other sets further up: the sets of a workout have to be together"
            }
            if (start != null && lost?.let { it.any || it.name == name } == true) broken += start
            if (swallowed || start == null) {
                beforeStart?.takeIf { swallowed || beforeName == name }?.let { broken += it }
                lost = Lost(name, any = swallowed)
            } else {
                lost = null
            }
            if (start != null) {
                found.getOrPut(start) { mutableListOf() } += Line(e)
                firstLine.putIfAbsent(start, line)
                beforeName = name
                beforeStart = start
            }
            if (problems.isNotEmpty()) {
                unreadable += BadLine(line, problems.joinToString("; "))
                if (start != null) broken += start
                continue
            }
            e["workout"] = name.orEmpty().trim().ifEmpty { "Workout" }
            val special = (e["specialset"] as String?).orEmpty().lowercase()
            if (special !in SPECIALS) specials.merge(special, 1, Int::plus)
            e["specialset"] = special.takeIf { it in SPECIALS && it.isNotEmpty() }
        }
        specials.forEach { (special, n) -> notes += "$n set${if (n > 1) "s" else ""} marked “$special” become ordinary sets." }
        if (ignored.isNotEmpty()) notes += "Columns not used: ${ignored.take(20).joinToString(", ")}."
        for ((start, lines) in found) {
            if (start !in broken) {
                try {
                    workouts[start] = lines.mapIndexed { i, l -> entry(i + 1, l.values, lines.first().values) }
                    continue
                } catch (x: NotReadable) {
                    unreadable += BadLine(firstLine.getValue(start), "the workout that starts here: ${x.message}")
                }
            }
            leftOut++
        }
        columns = names.filterNotNull().mapTo(HashSet()) { if (it in Columns.SETUPS) Columns.SETUP else it }
    }

    private class Lost(val name: String?, val any: Boolean)

    private class NotReadable(message: String) : Exception(message)

    private fun value(column: String, raw: String, comma: Boolean): Any? {
        val text = if (column in TEXTS) raw else raw.trim()
        fun quoted() = "“${text.take(40)}”"
        return when {
            text.isEmpty() -> null
            column in Columns.TIMES -> when {
                text == "0" && column != "start" -> null
                !text.matches(MILLISECONDS) -> throw NotReadable("$column ${quoted()} is not a time in milliseconds")
                else -> text.toLong()
            }
            column in Columns.FLAGS -> when (text.lowercase()) {
                "true", "1" -> true
                "false", "0" -> false
                else -> throw NotReadable("$column ${quoted()} is not true or false")
            }
            column == "time" -> text.padStart(8, '0').takeIf { text.length >= 7 && TimeCodec.isValid(it) }
                ?: throw NotReadable("time ${quoted()} is not hours:minutes:seconds")
            column in Columns.NUMBERS -> {
                val n = number(text, comma) ?: throw NotReadable("$column ${quoted()} is not a number")
                if (column == "reps" && (n % 1.0 != 0.0 || n !in 0.0..1e9)) throw NotReadable("reps ${quoted()} is not a whole number")
                n
            }
            column in Columns.SLIDERS -> number(text, comma) ?: text
            else -> text
        }
    }

    private fun number(text: String, comma: Boolean): Double? =
        (if (comma) text.replace(',', '.') else text).takeIf { it.matches(NUMBER) }?.toDouble()?.takeIf { it.isFinite() }

    /** Set [n] of a workout; [first]: its first set, as what is said of the whole workout is the same on each. */
    private fun entry(n: Int, v: Map<String, Any?>, first: Map<String, Any?>): Entry {
        fun bad(text: String): Nothing = throw NotReadable("entry $n: $text")
        val start = v["start"] as Long
        val end = v["end"] as Long?
        if (end != null && end < start) bad("end must be epoch milliseconds after start")
        val exercise = v["exercise"] as String
        if (exercise.isBlank()) bad("exercise is required")
        ONCE.firstOrNull { v[it] != first[it] }?.let { bad("$it differs from the first entry (one workout per upload)") }
        val setup = Setup.KINDS.mapNotNull { k ->
            val x = v[k.key] as Double? ?: return@mapNotNull null
            if (x % 1.0 != 0.0 || x < k.min || x > k.max) bad("setup ${k.key} must be a whole number from ${k.min} to ${k.max}")
            k.key to JsonPrimitive(x.toInt())
        }.toMap()
        if (v[Columns.EATEN] is String) bad("${Columns.EATEN} must be a number or null")
        val pulse = v[Columns.HEART_RATE] as Double?
        if (pulse != null && pulse !in 0.0..300.0) bad("${Columns.HEART_RATE} must be a number from 0 to 300, or null")
        fun num(column: String) = v[column] as Double?
        return Entry(
            workout = v["workout"] as String, start = start, end = end, exercise = exercise, specialset = v["specialset"] as String?,
            weight = num("weight"), bodyweight = num("bodyweight"), extraWeight = num("extraWeight"),
            distanceKM = num("distanceKM"), distanceM = num("distanceM"), reps = num("reps")?.toInt(), rpm = num("rpm"),
            timePer500 = num("time-per-500"), calories = num("calories"), time = v["time"] as String?,
            warmup = v["warmup"] == true, max = v["max"] == true, fail = v["fail"] == true, checked = v["checked"] as Long?,
            setComment = v["setComment"] as String?, workoutComment = v["workoutComment"] as String?,
            form = json(v["form"]), sleep = json(v["sleep"]), calories2 = json(v[Columns.EATEN]), stress = json(v["stress"]),
            setup = setup.takeIf { it.isNotEmpty() }?.let(::JsonObject), heartRate = pulse?.takeIf { it != 0.0 },
        )
    }

    private fun json(v: Any?): JsonElement? = when (v) {
        null -> null
        is Double -> if (v % 1.0 == 0.0 && kotlin.math.abs(v) < 1e15) JsonPrimitive(v.toLong()) else JsonPrimitive(v)
        else -> JsonPrimitive(v.toString())
    }

    companion object {
        const val MAX_BYTES = 30_000_000
        private val TEXTS = setOf("workout", "exercise", "setComment", "workoutComment")
        private val ONCE = listOf("workout", "start", "end", "workoutComment", "form", "sleep", "stress")
        private val SPECIALS = setOf("", "round", "emom")
        private val MILLISECONDS = Regex("[0-9]{13}")
        private val NUMBER = Regex("""-?[0-9]+(\.[0-9]+)?([eE]-?[0-9]+)?""")

        /** Reads a file; [now]: a workout can't be of a later day. Throws [UnreadableWorkouts]. */
        fun read(bytes: ByteArray, now: Long): WorkoutFile {
            if (bytes.all { it.toInt().toChar().isWhitespace() }) throw UnreadableWorkouts("The file is empty.")
            if (bytes.size > MAX_BYTES) throw UnreadableWorkouts("The file is too large (more than ${MAX_BYTES / 1_000_000} MB).")
            val text = text(bytes)
            if (text.trimStart().take(8).lowercase() == "concept2") {
                throw UnreadableWorkouts("This is the logbook of a Concept2 monitor. Only a Workout Tracker server can import that, on its web page.")
            }
            return WorkoutFile(now).apply { read(text) }
        }

        private fun text(b: ByteArray): String {
            fun starts(vararg x: Int) = b.size >= x.size && x.indices.all { b[it] == x[it].toByte() }
            if (starts(0xFF, 0xFE) || starts(0xFE, 0xFF)) return String(b, Charsets.UTF_16)
            if (b.any { it.toInt() == 0 }) throw UnreadableWorkouts("This is not a CSV file.")
            return try {
                val from = if (starts(0xEF, 0xBB, 0xBF)) 3 else 0
                Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(b, from, b.size - from)).toString()
            } catch (_: java.nio.charset.CharacterCodingException) { // saved by a spreadsheet on Windows
                String(b, Charset.forName("windows-1252"))
            }
        }
    }
}
