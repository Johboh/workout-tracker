package dev.johboh.workouttracker.domain.session

/**
 * "Up next": templates trained in turn. Templates whose names share a prefix form a rotation ("Four
 * day split: Day A" … "Day D", "Full body A" / "Full body B"), in name order, and the one after the
 * last one done is next; other workouts in between do not move it. With no rotation, the regular
 * template (done at least twice in the last six weeks) done longest ago.
 */
object Rotation {
    data class Template(val id: String, val name: String)

    /** A workout done: its template if known, else matched by name. */
    data class Done(val templateId: String?, val name: String, val at: Long)

    data class Next(
        val templateId: String,
        val name: String,
        /** The name without the rotation's prefix: "Day A". */
        val short: String,
        val lastDoneAt: Long?,
        /** Part of a rotation, not just a regular. */
        val inRotation: Boolean,
    )

    private val SEPARATORS = listOf(":", " - ", " – ", " — ", " | ")
    private const val REGULAR_DAYS = 42
    private const val DAY_MS = 86_400_000L

    /**
     * The prefix a template's name shares with the rest of its rotation, lower case, or null: the
     * part before the last ":" or " - ", or before a last word of one letter or a number.
     */
    fun group(name: String): String? {
        val n = name.trim()
        for (sep in SEPARATORS) {
            val i = n.lastIndexOf(sep)
            if (i > 0 && i + sep.length < n.length) return n.substring(0, i).trim().lowercase()
        }
        val sp = n.lastIndexOf(' ')
        if (sp <= 0) return null
        val last = n.substring(sp + 1)
        val marker = (last.length == 1 && last[0].isLetterOrDigit()) || (last.length <= 2 && last.all(Char::isDigit))
        return if (marker) n.substring(0, sp).trim().lowercase() else null
    }

    /** "Day A" from "Four day split: Day A". */
    fun short(name: String): String {
        val g = group(name) ?: return name.trim()
        val n = name.trim()
        return n.substring(g.length).trimStart(' ', ':', '-', '–', '—', '|').ifBlank { n }
    }

    fun next(templates: List<Template>, done: List<Done>, now: Long): Next? {
        if (templates.isEmpty()) return null
        val byName = templates.associateBy { key(it.name) }
        val ids = templates.map { it.id }.toSet()
        // Each workout to its template, newest first.
        val history = done.mapNotNull { d ->
            val id = d.templateId?.takeIf { it in ids } ?: byName[key(d.name)]?.id ?: return@mapNotNull null
            id to d.at
        }.sortedByDescending { it.second }
        val lastDone = HashMap<String, Long>()
        for ((id, at) in history) lastDone.merge(id, at, ::maxOf)

        val rotations = templates.groupBy { group(it.name) }
            .filterKeys { it != null }
            .filterValues { it.size >= 2 }
            .mapValues { (_, list) -> list.sortedWith(compareBy(NATURAL) { it.name }) }
        if (rotations.isNotEmpty()) {
            val member = rotations.values.flatten().associateBy { it.id }
            val latest = history.firstOrNull { it.first in member }
            val pick = if (latest == null) {
                rotations.entries.minBy { it.key!! }.value.first()
            } else {
                val list = rotations.getValue(group(member.getValue(latest.first).name))
                list[(list.indexOfFirst { it.id == latest.first } + 1) % list.size]
            }
            return Next(pick.id, pick.name, short(pick.name), lastDone[pick.id], inRotation = true)
        }

        val since = now - REGULAR_DAYS * DAY_MS
        val regular = history.filter { it.second >= since }.groupingBy { it.first }.eachCount().filterValues { it >= 2 }.keys
        val pick = templates.filter { it.id in regular }.minByOrNull { lastDone[it.id] ?: 0L } ?: return null
        return Next(pick.id, pick.name, pick.name.trim(), lastDone[pick.id], inRotation = false)
    }

    private fun key(name: String) = name.trim().lowercase()

    /** "Day 2" before "Day 10"; otherwise by letters, case ignored. */
    val NATURAL: Comparator<String> = Comparator { a, b ->
        val ta = tokens(a)
        val tb = tokens(b)
        for (i in 0 until minOf(ta.size, tb.size)) {
            val x = ta[i]
            val y = tb[i]
            val c = if (x[0].isDigit() && y[0].isDigit()) {
                x.trimStart('0').length.compareTo(y.trimStart('0').length).takeIf { it != 0 } ?: x.trimStart('0').compareTo(y.trimStart('0'))
            } else {
                x.compareTo(y, ignoreCase = true)
            }
            if (c != 0) return@Comparator c
        }
        ta.size.compareTo(tb.size)
    }

    private fun tokens(s: String): List<String> = Regex("\\d+|\\D+").findAll(s.trim()).map { it.value }.toList().ifEmpty { listOf("") }
}
