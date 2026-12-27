package dev.johboh.workouttracker.domain.transfer

/** CSV as Python's csv module reads and writes it, which is what the server uses. */
internal object Csv {
    class Broken(val line: Int, message: String) : Exception(message)

    /** A row, and the line of the file it ends on. */
    class Row(val values: List<String>, val lastLine: Int)

    private const val FIELD_MAX = 131_072

    /** An empty line is a row without values. A quoted value may run over lines. */
    fun read(text: String, separator: Char): Sequence<Row> = sequence {
        var at = 0
        var line = 0
        var values = mutableListOf<String>()
        val value = StringBuilder()
        // Where the reader is: before a value, in one without quotes, in quotes, or after a closing quote.
        var state = START
        fun take(c: Char) {
            if (value.length >= FIELD_MAX) throw Broken(line, "field larger than field limit ($FIELD_MAX)")
            value.append(c)
        }
        fun close() {
            values += value.toString()
            value.clear()
            state = START
        }
        while (at < text.length) {
            line++
            // One line, with its line break.
            var end = at
            while (end < text.length && text[end] != '\n' && text[end] != '\r') end++
            val textEnd = end
            if (end < text.length) end += if (text[end] == '\r' && end + 1 < text.length && text[end + 1] == '\n') 2 else 1
            val empty = textEnd == at && state == START && values.isEmpty()
            var i = at
            while (i < textEnd) {
                val c = text[i++]
                when (state) {
                    START -> when (c) {
                        '"' -> state = QUOTED
                        separator -> close()
                        else -> { take(c); state = PLAIN }
                    }
                    PLAIN -> if (c == separator) close() else take(c)
                    QUOTED -> if (c == '"') state = CLOSED else take(c)
                    CLOSED -> when (c) {
                        '"' -> { take('"'); state = QUOTED }
                        separator -> close()
                        else -> throw Broken(line, "'$separator' expected after '\"'")
                    }
                }
            }
            if (state == QUOTED) {
                for (k in textEnd until end) take(text[k])
            } else {
                if (!empty) close()
                yield(Row(values, line))
                values = mutableListOf()
            }
            at = end
        }
        if (state == QUOTED) throw Broken(line, "unexpected end of data")
    }

    fun write(rows: Sequence<List<String>>): String = buildString {
        for (row in rows) {
            row.forEachIndexed { i, v ->
                if (i > 0) append(',')
                if (v.any { it == ',' || it == '"' || it == '\r' || it == '\n' }) append('"').append(v.replace("\"", "\"\"")).append('"') else append(v)
            }
            append("\r\n")
        }
    }

    private const val START = 0
    private const val PLAIN = 1
    private const val QUOTED = 2
    private const val CLOSED = 3
}
