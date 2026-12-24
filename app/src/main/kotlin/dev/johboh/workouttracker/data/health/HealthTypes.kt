package dev.johboh.workouttracker.data.health

import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSegment.Companion as S
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.ExerciseSessionRecord.Companion as T
import androidx.health.connect.client.records.metadata.Metadata
import dev.johboh.workouttracker.domain.health.HealthPlan
import dev.johboh.workouttracker.domain.stats.Muscles
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap

/** Health Connect's session and segment types for the app's workouts and exercises. */
object HealthTypes {
    fun session(kind: HealthPlan.Kind): Int = when (kind) {
        HealthPlan.Kind.Strength -> T.EXERCISE_TYPE_STRENGTH_TRAINING
        HealthPlan.Kind.Hiit -> T.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING
        HealthPlan.Kind.BootCamp -> T.EXERCISE_TYPE_BOOT_CAMP
        HealthPlan.Kind.Rowing -> T.EXERCISE_TYPE_ROWING_MACHINE
        HealthPlan.Kind.Other -> T.EXERCISE_TYPE_OTHER_WORKOUT
    }

    /** "Run", "Ride", "Walk": an exercise session of another app, in the history. */
    fun label(type: Int): String = when (type) {
        T.EXERCISE_TYPE_RUNNING -> "Run"
        T.EXERCISE_TYPE_RUNNING_TREADMILL -> "Treadmill run"
        T.EXERCISE_TYPE_WALKING -> "Walk"
        T.EXERCISE_TYPE_HIKING -> "Hike"
        T.EXERCISE_TYPE_BIKING -> "Ride"
        T.EXERCISE_TYPE_BIKING_STATIONARY -> "Indoor ride"
        T.EXERCISE_TYPE_SWIMMING_POOL, T.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "Swim"
        T.EXERCISE_TYPE_ROWING -> "Rowing"
        T.EXERCISE_TYPE_ROWING_MACHINE -> "Rowing machine"
        T.EXERCISE_TYPE_YOGA -> "Yoga"
        T.EXERCISE_TYPE_PILATES -> "Pilates"
        T.EXERCISE_TYPE_STRENGTH_TRAINING, T.EXERCISE_TYPE_WEIGHTLIFTING -> "Strength training"
        T.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "Interval training"
        T.EXERCISE_TYPE_BOOT_CAMP -> "Boot camp"
        T.EXERCISE_TYPE_CALISTHENICS -> "Calisthenics"
        T.EXERCISE_TYPE_ELLIPTICAL -> "Elliptical"
        T.EXERCISE_TYPE_STAIR_CLIMBING, T.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE -> "Stairs"
        T.EXERCISE_TYPE_STRETCHING -> "Stretching"
        T.EXERCISE_TYPE_SKIING -> "Skiing"
        T.EXERCISE_TYPE_SNOWBOARDING -> "Snowboarding"
        T.EXERCISE_TYPE_SKATING, T.EXERCISE_TYPE_ICE_SKATING -> "Skating"
        T.EXERCISE_TYPE_DANCING -> "Dancing"
        T.EXERCISE_TYPE_MARTIAL_ARTS -> "Martial arts"
        T.EXERCISE_TYPE_BOXING -> "Boxing"
        T.EXERCISE_TYPE_ROCK_CLIMBING -> "Climbing"
        T.EXERCISE_TYPE_TENNIS -> "Tennis"
        T.EXERCISE_TYPE_TABLE_TENNIS -> "Table tennis"
        T.EXERCISE_TYPE_BADMINTON -> "Badminton"
        T.EXERCISE_TYPE_SQUASH -> "Squash"
        T.EXERCISE_TYPE_SOCCER -> "Football"
        T.EXERCISE_TYPE_GOLF -> "Golf"
        T.EXERCISE_TYPE_PADDLING -> "Paddling"
        else -> "Exercise"
    }

    /** Apps often seen in Health Connect, by package; others by what the phone calls them. */
    private val APPS = mapOf(
        "com.google.android.apps.fitness" to "Fit",
        "com.fitbit.FitbitMobile" to "Fitbit",
        "com.strava" to "Strava",
        "com.garmin.android.apps.connectmobile" to "Garmin Connect",
        "com.sec.android.app.shealth" to "Samsung Health",
        "com.google.android.apps.healthdata" to "Health Connect",
        "com.polar.polarflow" to "Polar Flow",
        "com.suunto.android" to "Suunto",
        "com.concept2.ergdata" to "ErgData",
    )

    fun appLabel(pkg: String, phone: (String) -> String?): String =
        APPS[pkg] ?: phone(pkg) ?: pkg.substringAfterLast('.').replaceFirstChar(Char::uppercase)

    /** Words in an exercise's name to its segment type; the first that matches wins. */
    private val BY_NAME: List<Pair<List<String>, Int>> = listOf(
        listOf("split squat", "lunge", "bulgarian") to S.EXERCISE_SEGMENT_TYPE_LUNGE,
        listOf("hip thrust", "glute bridge") to S.EXERCISE_SEGMENT_TYPE_HIP_THRUST,
        listOf("leg press") to S.EXERCISE_SEGMENT_TYPE_LEG_PRESS,
        listOf("leg curl", "hamstring curl") to S.EXERCISE_SEGMENT_TYPE_LEG_CURL,
        listOf("leg extension") to S.EXERCISE_SEGMENT_TYPE_LEG_EXTENSION,
        listOf("leg raise", "knee raise") to S.EXERCISE_SEGMENT_TYPE_LEG_RAISE,
        listOf("squat") to S.EXERCISE_SEGMENT_TYPE_SQUAT,
        listOf("deadlift", "romanian") to S.EXERCISE_SEGMENT_TYPE_DEADLIFT,
        listOf("pulldown", "pull-down", "pull down") to S.EXERCISE_SEGMENT_TYPE_LAT_PULL_DOWN,
        listOf("pull-up", "pull up", "pullup", "chin-up", "chin up") to S.EXERCISE_SEGMENT_TYPE_PULL_UP,
        listOf("plank") to S.EXERCISE_SEGMENT_TYPE_PLANK,
        listOf("kettlebell swing") to S.EXERCISE_SEGMENT_TYPE_KETTLEBELL_SWING,
        listOf("dumbbell lateral raise") to S.EXERCISE_SEGMENT_TYPE_DUMBBELL_LATERAL_RAISE,
        listOf("lateral raise") to S.EXERCISE_SEGMENT_TYPE_LATERAL_RAISE,
        listOf("dumbbell front raise") to S.EXERCISE_SEGMENT_TYPE_DUMBBELL_FRONT_RAISE,
        listOf("front raise") to S.EXERCISE_SEGMENT_TYPE_FRONT_RAISE,
        listOf("dumbbell row") to S.EXERCISE_SEGMENT_TYPE_DUMBBELL_ROW,
        listOf("bench press") to S.EXERCISE_SEGMENT_TYPE_BENCH_PRESS,
        listOf("overhead press", "military press", "barbell shoulder press") to S.EXERCISE_SEGMENT_TYPE_BARBELL_SHOULDER_PRESS,
        listOf("shoulder press") to S.EXERCISE_SEGMENT_TYPE_SHOULDER_PRESS,
        listOf("triceps extension", "tricep extension") to S.EXERCISE_SEGMENT_TYPE_DOUBLE_ARM_TRICEPS_EXTENSION,
        listOf("curl") to S.EXERCISE_SEGMENT_TYPE_ARM_CURL,
        listOf("crunch") to S.EXERCISE_SEGMENT_TYPE_CRUNCH,
        listOf("sit-up", "sit up", "situp") to S.EXERCISE_SEGMENT_TYPE_SIT_UP,
        listOf("burpee") to S.EXERCISE_SEGMENT_TYPE_BURPEE,
        listOf("mountain climber") to S.EXERCISE_SEGMENT_TYPE_MOUNTAIN_CLIMBER,
        listOf("back extension", "hyperextension") to S.EXERCISE_SEGMENT_TYPE_BACK_EXTENSION,
        listOf("jumping jack") to S.EXERCISE_SEGMENT_TYPE_JUMPING_JACK,
        listOf("jump rope", "skipping") to S.EXERCISE_SEGMENT_TYPE_JUMP_ROPE,
        listOf("ball slam", "slam ball") to S.EXERCISE_SEGMENT_TYPE_BALL_SLAM,
        listOf("exercise bike", "stationary bike", "assault bike", "air bike", "cycling") to S.EXERCISE_SEGMENT_TYPE_BIKING_STATIONARY,
        listOf("treadmill") to S.EXERCISE_SEGMENT_TYPE_RUNNING_TREADMILL,
        listOf("elliptical") to S.EXERCISE_SEGMENT_TYPE_ELLIPTICAL,
        listOf("stair") to S.EXERCISE_SEGMENT_TYPE_STAIR_CLIMBING_MACHINE,
        listOf("stretch") to S.EXERCISE_SEGMENT_TYPE_STRETCHING,
    )

    /**
     * The segment type of a set of [exercise]: by its name; else by its library [type] (strength
     * is weightlifting, mobility stretching, cardio other).
     */
    fun segment(exercise: String, type: String?): Int {
        if (HealthPlan.rowing(exercise)) return S.EXERCISE_SEGMENT_TYPE_ROWING_MACHINE
        val n = exercise.lowercase()
        BY_NAME.firstOrNull { (words, _) -> words.any { it in n } }?.let { return it.second }
        return when (type) {
            Muscles.MOBILITY -> S.EXERCISE_SEGMENT_TYPE_STRETCHING
            Muscles.CARDIO -> S.EXERCISE_SEGMENT_TYPE_OTHER_WORKOUT
            else -> S.EXERCISE_SEGMENT_TYPE_WEIGHTLIFTING
        }
    }

    /**
     * The segment type itself when Health Connect allows it in a session of [sessionType], else
     * "other workout", which every session allows (a rowing warm-up in strength training).
     */
    fun fitted(sessionType: Int, segmentType: Int): Int =
        if (compatible(sessionType, segmentType)) segmentType else S.EXERCISE_SEGMENT_TYPE_OTHER_WORKOUT

    private val compatibility = ConcurrentHashMap<Pair<Int, Int>, Boolean>()

    /** Asked of the library itself, which refuses a session with a segment it does not allow. */
    fun compatible(sessionType: Int, segmentType: Int): Boolean = compatibility.getOrPut(sessionType to segmentType) {
        val a = Instant.EPOCH
        val b = a.plusSeconds(60)
        runCatching {
            ExerciseSessionRecord(
                startTime = a, startZoneOffset = ZoneOffset.UTC, endTime = b, endZoneOffset = ZoneOffset.UTC,
                metadata = Metadata.manualEntry(), exerciseType = sessionType,
                segments = listOf(ExerciseSegment(a, b, segmentType)),
            )
        }.isSuccess
    }
}
