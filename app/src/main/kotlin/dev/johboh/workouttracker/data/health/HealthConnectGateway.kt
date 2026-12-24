package dev.johboh.workouttracker.data.health

import android.content.Context
import android.os.Build
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import java.time.Instant
import java.time.ZoneId

/**
 * [HealthGateway] on the real Health Connect. Each workout is an exercise session; with those
 * turned on, also distance records (one per cardio set) and an active-calories estimate.
 */
class HealthConnectGateway(context: Context) : HealthGateway {
    private val appContext = context.applicationContext
    private val client by lazy { HealthConnectClient.getOrCreate(appContext) }

    override suspend fun available(): Boolean =
        HealthConnectClient.getSdkStatus(appContext) == HealthConnectClient.SDK_AVAILABLE

    override suspend fun canWrite(): Boolean = WRITE in client.permissionController.getGrantedPermissions()

    /** Allowed [permission] (one of [WRITE_DISTANCE], [WRITE_CALORIES], [READ_WEIGHT], …). */
    suspend fun allowed(permission: String): Boolean = permission in client.permissionController.getGrantedPermissions()

    override suspend fun upsert(workouts: List<HealthWorkout>, version: Long) {
        // Same clientRecordId with a higher version replaces the record written before.
        val granted = client.permissionController.getGrantedPermissions()
        val records = mutableListOf<Record>()
        val staleDistances = mutableListOf<String>()
        val staleCalories = mutableListOf<String>()
        for (w in workouts) {
            records += record(w, version)
            w.distances.forEachIndexed { i, d -> records += distance(w, i, d, version) }
            w.calories?.let { records += calories(w, it, version) }
            // Written before and not now (turned off, or a cardio set removed): taken away.
            if (WRITE_DISTANCE in granted) staleDistances += (w.distances.size until MAX_DISTANCES).map { distanceId(w.id, it) }
            if (WRITE_CALORIES in granted && w.calories == null) staleCalories += caloriesId(w.id)
        }
        client.insertRecords(records)
        staleDistances.chunked(DELETE_BATCH).forEach { client.deleteRecords(DistanceRecord::class, emptyList(), it) }
        staleCalories.chunked(DELETE_BATCH).forEach { client.deleteRecords(ActiveCaloriesBurnedRecord::class, emptyList(), it) }
    }

    override suspend fun delete(ids: List<String>) {
        client.deleteRecords(ExerciseSessionRecord::class, recordIdsList = emptyList(), clientRecordIdsList = ids.map(::recordId))
        val granted = client.permissionController.getGrantedPermissions()
        if (WRITE_DISTANCE in granted) {
            ids.flatMap { id -> (0 until MAX_DISTANCES).map { distanceId(id, it) } }.chunked(DELETE_BATCH)
                .forEach { client.deleteRecords(DistanceRecord::class, emptyList(), it) }
        }
        if (WRITE_CALORIES in granted) client.deleteRecords(ActiveCaloriesBurnedRecord::class, emptyList(), ids.map(::caloriesId))
    }

    /** The latest weight since [since]: kg, and when it was measured. */
    suspend fun latestWeight(since: Instant): Pair<Double, Instant>? =
        client.readRecords(ReadRecordsRequest(WeightRecord::class, TimeRangeFilter.after(since), ascendingOrder = false, pageSize = 1))
            .records.firstOrNull()?.let { it.weight.inKilograms to it.time }

    /** Other apps' exercise sessions since [since], newest first (at most [MAX_ACTIVITIES]). */
    suspend fun otherSessions(since: Instant): List<HealthActivity> {
        val out = mutableListOf<HealthActivity>()
        var token: String? = null
        do {
            val page = client.readRecords(
                ReadRecordsRequest(ExerciseSessionRecord::class, TimeRangeFilter.after(since), ascendingOrder = false, pageSize = 500, pageToken = token),
            )
            for (r in page.records) {
                val pkg = r.metadata.dataOrigin.packageName
                // This app's own (release or debug) are its workouts, already in the history.
                if (pkg.startsWith(OWN_PACKAGE)) continue
                out += HealthActivity(
                    id = r.metadata.id,
                    start = r.startTime.toEpochMilli(),
                    end = r.endTime.toEpochMilli(),
                    type = r.exerciseType,
                    title = r.title,
                    app = HealthTypes.appLabel(pkg, ::appName),
                )
            }
            token = page.pageToken
        } while (token != null && out.size < MAX_ACTIVITIES)
        return out.take(MAX_ACTIVITIES)
    }

    private fun appName(pkg: String): String? = runCatching {
        val pm = appContext.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()

    private fun metadata(w: HealthWorkout, id: String, version: Long) = if (w.live) {
        Metadata.activelyRecorded(
            device = Device(type = Device.TYPE_PHONE, manufacturer = Build.MANUFACTURER, model = Build.MODEL),
            clientRecordId = id,
            clientRecordVersion = version,
        )
    } else {
        Metadata.manualEntry(clientRecordId = id, clientRecordVersion = version)
    }

    private fun distance(w: HealthWorkout, i: Int, d: HealthWorkout.Distance, version: Long): DistanceRecord {
        val start = Instant.ofEpochMilli(d.start)
        val end = Instant.ofEpochMilli(d.end)
        val zone = ZoneId.systemDefault().rules
        return DistanceRecord(
            startTime = start, startZoneOffset = zone.getOffset(start), endTime = end, endZoneOffset = zone.getOffset(end),
            distance = Length.meters(d.meters),
            metadata = metadata(w, distanceId(w.id, i), version),
        )
    }

    private fun calories(w: HealthWorkout, kcal: Double, version: Long): ActiveCaloriesBurnedRecord {
        val start = Instant.ofEpochMilli(w.start)
        val end = Instant.ofEpochMilli(w.end)
        val zone = ZoneId.systemDefault().rules
        return ActiveCaloriesBurnedRecord(
            startTime = start, startZoneOffset = zone.getOffset(start), endTime = end, endZoneOffset = zone.getOffset(end),
            energy = Energy.kilocalories(kcal),
            // An estimate, not measured: always entered by hand.
            metadata = Metadata.manualEntry(clientRecordId = caloriesId(w.id), clientRecordVersion = version),
        )
    }

    private fun record(w: HealthWorkout, version: Long): ExerciseSessionRecord {
        val start = Instant.ofEpochMilli(w.start)
        val end = Instant.ofEpochMilli(w.end)
        val zone = ZoneId.systemDefault().rules
        return ExerciseSessionRecord(
            startTime = start,
            startZoneOffset = zone.getOffset(start),
            endTime = end,
            endZoneOffset = zone.getOffset(end),
            exerciseType = w.exerciseType,
            title = w.title,
            notes = w.notes,
            segments = w.segments.map { ExerciseSegment(Instant.ofEpochMilli(it.start), Instant.ofEpochMilli(it.end), it.type, it.reps) },
            // Timed live on this phone while the workout went on, or else entered by hand.
            metadata = metadata(w, recordId(w.id), version),
        )
    }

    companion object {
        /** The permission the app asks for: writing exercise sessions, nothing else. */
        val WRITE = HealthPermission.getWritePermission(ExerciseSessionRecord::class)
        val PERMISSIONS = setOf(WRITE)

        /** Asked for when its switch is turned on. */
        val WRITE_DISTANCE = HealthPermission.getWritePermission(DistanceRecord::class)
        val WRITE_CALORIES = HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class)
        val READ_WEIGHT = HealthPermission.getReadPermission(WeightRecord::class)
        val READ_EXERCISE = HealthPermission.getReadPermission(ExerciseSessionRecord::class)

        private const val OWN_PACKAGE = "dev.johboh.workouttracker"
        private const val MAX_ACTIVITIES = 1000

        private const val MAX_DISTANCES = HealthWorkouts.MAX_DISTANCES
        private const val DELETE_BATCH = 500

        private fun recordId(workoutId: String) = "workout:$workoutId"
        private fun distanceId(workoutId: String, i: Int) = "distance:$workoutId:$i"
        private fun caloriesId(workoutId: String) = "calories:$workoutId"
    }
}
