package dev.johboh.workouttracker.domain.stats

import dev.johboh.workouttracker.domain.format.BlockInference
import dev.johboh.workouttracker.domain.format.TimeCodec
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Template

/**
 * How long a saved workout takes. From the user's own history of it when there is any (the median
 * of the last few times, so one long day does not count much), otherwise from its plan.
 */
object Estimate {
    const val SET_MS = 150_000L
    const val WARMUP_SET_MS = 90_000L
    const val CIRCUIT_SET_MS = 90_000L
    const val RECENT = 5

    data class Result(val ms: Long, val fromHistory: Int)

    fun of(t: Template, pastDurationsMs: List<Long>): Result {
        val past = pastDurationsMs.filter { it > 0 }.take(RECENT)
        if (past.isNotEmpty()) return Result(median(past), past.size)
        return Result(fromPlan(t), 0)
    }

    /** From the plan: a timed set takes its time; EMOMs take their intervals. */
    fun fromPlan(t: Template): Long = t.blocks.sumOf { b ->
        when (b.type) {
            BlockType.Exercise -> b.exercises.sumOf { e ->
                e.sets.sumOf { s ->
                    val timed = TimeCodec.parse(s.time)?.times(1000L)?.takeIf { it > 0 }
                    timed ?: if (s.warmup) WARMUP_SET_MS else SET_MS
                }
            }
            BlockType.Circuit -> b.exercises.sumOf { e -> e.sets.sumOf { s -> TimeCodec.parse(s.time)?.times(1000L)?.takeIf { it > 0 } ?: CIRCUIT_SET_MS } }
            BlockType.Emom -> (b.rounds ?: 1) * b.exercises.size * (b.intervalSeconds ?: BlockInference.DEFAULT_EMOM_INTERVAL_SEC) * 1000L
        }
    }

    private fun median(xs: List<Long>): Long {
        val s = xs.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    /** "About 45 min", "About 1 h 20 min", rounded to 5 minutes. */
    fun label(ms: Long): String = "About ${span(ms)}"

    /** "≈ 45 min", "≈ 1 h 20 min": the same, short. */
    fun short(ms: Long): String = "≈ ${span(ms)}"

    private fun span(ms: Long): String {
        val minutes = ((ms + 150_000) / 300_000 * 5).coerceAtLeast(5)
        return if (minutes < 60) "$minutes min" else "${minutes / 60} h${if (minutes % 60 > 0) " ${minutes % 60} min" else ""}"
    }
}
