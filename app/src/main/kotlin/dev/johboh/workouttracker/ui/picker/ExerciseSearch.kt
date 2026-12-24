package dev.johboh.workouttracker.ui.picker

import dev.johboh.workouttracker.data.db.ExerciseEntity
import java.text.Normalizer

/** The picker's filtering and order, kept pure for tests. */
object ExerciseSearch {
    enum class Order { MostUsed, Name }

    data class Filter(
        val query: String = "",
        val type: String? = null,
        val equipment: String? = null,
        val category: String? = null,
        val order: Order = Order.MostUsed,
        /** Only exercises like the one being changed, most alike first (Change exercise). */
        val similar: Boolean = false,
    )

    /** What [similarity] compares: the library's type, main and other muscles, and similar exercises. */
    data class Muscles(
        val type: String?,
        val primary: List<String>,
        val secondary: List<String> = emptyList(),
        val similar: List<String> = emptyList(),
    )

    /**
     * How alike [b] is to [a] by the muscles they work, as the server's Smart shuffle weighs it:
     * shared main muscles most, then all muscles, the same first main muscle, and the library
     * naming them similar. 0 for another type, or when [b] works none of [a]'s main muscles.
     */
    fun similarity(aName: String, a: Muscles, bName: String, b: Muscles): Double {
        if (a.type != b.type) return 0.0
        val pa = a.primary.toSet()
        val pb = b.primary.toSet()
        if (pa.isEmpty() || (pa intersect pb).isEmpty()) return 0.0
        val all = pa + a.secondary
        val allB = pb + b.secondary
        val close = bName in a.similar || aName in b.similar
        return 0.6 * (pa intersect pb).size / (pa union pb).size +
            0.25 * (all intersect allB).size / (all union allB).size +
            (if (a.primary.first() == b.primary.firstOrNull()) 0.2 else 0.0) +
            (if (close) 0.3 else 0.0)
    }

    /** Every exercise alike to [name] (above 0), by name. Empty when [name] is not in the library. */
    fun similarTo(name: String, library: List<ExerciseEntity>, muscles: (ExerciseEntity) -> Muscles): Map<String, Double> {
        val self = library.firstOrNull { it.name == name } ?: return emptyMap()
        val a = muscles(self)
        return library.asSequence()
            .filter { it.name != name }
            .map { it.name to similarity(name, a, it.name, muscles(it)) }
            .filter { it.second > 0.0 }
            .toMap()
    }

    /** Lower case, accents and punctuation removed: "Pull-Up" matches "pull up", "Farmer's" "farmers". */
    fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("['’]"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    /** Every word of the query must appear in the name, or in another name for it. */
    fun matches(e: ExerciseEntity, query: String): Boolean {
        val words = normalize(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        return (listOf(e.name) + e.aliases).any { n -> normalize(n).let { name -> words.all { it in name } } }
    }

    /**
     * The exercises to list: deprecated and removed ones hidden, filters applied. Most used: by the
     * number of local workouts, then the library's own count, then name. Exact name matches come
     * first.
     */
    fun apply(library: List<ExerciseEntity>, uses: Map<String, Int>, f: Filter, similar: Map<String, Double>? = null): List<ExerciseEntity> {
        val q = normalize(f.query)
        val alike = similar?.takeIf { f.similar }
        val filtered = library.filter { e ->
            !e.deprecated && e.present && (alike == null || e.name in alike) &&
                (f.type == null || e.type == f.type) &&
                (f.equipment == null || e.equipment == f.equipment) &&
                (f.category == null || f.category in e.categories) &&
                matches(e, f.query)
        }
        // Similar: the most alike first, whatever the order chip says.
        if (alike != null) {
            return filtered.sortedWith(
                compareByDescending<ExerciseEntity> { alike.getValue(it.name) }
                    .thenByDescending { uses[it.name] ?: 0 }
                    .thenBy { it.name.lowercase() },
            )
        }
        val byOrder = when (f.order) {
            Order.MostUsed -> filtered.sortedWith(
                compareByDescending<ExerciseEntity> { uses[it.name] ?: 0 }
                    .thenByDescending { it.loggedWorkouts ?: 0 }
                    .thenBy { it.name.lowercase() },
            )
            Order.Name -> filtered.sortedBy { it.name.lowercase() }
        }
        if (q.isEmpty()) return byOrder
        val (exact, rest) = byOrder.partition { normalize(it.name) == q }
        val (prefix, other) = rest.partition { normalize(it.name).startsWith(q) }
        return exact + prefix + other
    }
}
