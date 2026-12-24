package dev.johboh.workouttracker

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.johboh.workouttracker.data.db.AppDatabase
import dev.johboh.workouttracker.data.net.WorkoutSummaryDto
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.time.Clock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Shared helpers for the app's JVM tests. */
object TestData {
    fun memDb(): AppDatabase = Room
        .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
        .allowMainThreadQueries()
        .build()

    /** The entries of a golden workout (domain/src/test/resources/golden). */
    fun golden(name: String): List<Entry> {
        val text = requireNotNull(TestData::class.java.getResource("/golden/$name.workout.json")).readText()
        val entries = DomainJson.entries.parseToJsonElement(text).jsonObject["entries"]!!.jsonArray
        return DomainJson.entries.decodeFromJsonElement(ListSerializer(Entry.serializer()), entries)
    }

    /** A small workout: [sets] sets of Bench Press, ticked a minute apart. */
    fun workout(name: String, start: Long, sets: Int = 2, exercise: String = "Bench Press"): List<Entry> =
        (0 until sets).map { i ->
            Entry(
                workout = name, start = start, end = start + 3_600_000, exercise = exercise,
                weight = 60.0 + i * 5, reps = 5, checked = start + (i + 1) * 60_000L,
            )
        }

    fun summary(es: List<Entry>, source: String, clientId: String? = null) = WorkoutSummaryDto(
        start = es.first().start,
        end = es.first().end,
        name = es.first().workout,
        source = source,
        clientId = clientId,
        exercises = es.map { it.exercise }.distinct(),
        sets = es.size,
    )

    class FakeClock(var now: Long = 1_800_000_000_000L) : Clock {
        override fun now() = now
    }
}
