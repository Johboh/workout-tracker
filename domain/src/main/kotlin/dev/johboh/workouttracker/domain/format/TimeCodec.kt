package dev.johboh.workouttracker.domain.format

import java.util.Locale

/** The format's `time` column: "HH:MM:SS". */
object TimeCodec {
    private val PATTERN = Regex("""^(\d{2}):([0-5]\d):([0-5]\d)$""")
    const val MAX_SECONDS = 99 * 3600 + 59 * 60 + 59

    fun isValid(text: String): Boolean = PATTERN.matches(text)

    /** Seconds, or null when [text] is not "HH:MM:SS". */
    fun parse(text: String?): Int? {
        val m = text?.let(PATTERN::matchEntire) ?: return null
        val (h, min, s) = m.destructured
        return h.toInt() * 3600 + min.toInt() * 60 + s.toInt()
    }

    fun format(seconds: Int): String {
        val total = seconds.coerceIn(0, MAX_SECONDS)
        return String.format(Locale.ROOT, "%02d:%02d:%02d", total / 3600, total % 3600 / 60, total % 60)
    }
}
