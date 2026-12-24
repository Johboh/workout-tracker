package dev.johboh.workouttracker.domain.time

/** The current time in epoch ms. Injected everywhere, so tests control time. */
fun interface Clock {
    fun now(): Long

    companion object {
        val System = Clock { java.lang.System.currentTimeMillis() }
    }
}
