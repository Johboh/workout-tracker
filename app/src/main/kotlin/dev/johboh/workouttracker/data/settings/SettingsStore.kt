package dev.johboh.workouttracker.data.settings

import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.johboh.workouttracker.data.update.UpdateSource
import dev.johboh.workouttracker.domain.ServerUrl
import dev.johboh.workouttracker.domain.rower.FoundMonitor
import dev.johboh.workouttracker.domain.session.Progression
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/** The user's settings. */
class SettingsStore(private val store: DataStore<Preferences>) {

    /** All of it as stored, for the diagnostics log. */
    internal val all: Flow<Map<Preferences.Key<*>, Any>> = store.data.map { it.asMap() }

    /** The server's address, or "" until the user has entered one. */
    val serverUrl: Flow<String> = store.data
        .map { it[SERVER_URL].orEmpty() }
        .distinctUntilChanged()

    /** Whether the user has given a server. The app works without one. */
    val hasServer: Flow<Boolean> = serverUrl.map { it.isNotEmpty() }.distinctUntilChanged()

    /** Back to using the app without a server. */
    suspend fun clearServerUrl() = store.edit { it.remove(SERVER_URL) }

    /** Validates and saves the URL. Returns the result; nothing is saved when it is invalid. */
    suspend fun setServerUrl(input: String): ServerUrl.Result {
        val result = ServerUrl.parse(input)
        if (result is ServerUrl.Result.Valid) store.edit { it[SERVER_URL] = result.url }
        return result
    }

    /** Where the app looks for newer versions of itself. */
    val updateSource: Flow<UpdateSource> = store.data.map { UpdateSource.of(it[UPDATE_SOURCE]) }.distinctUntilChanged()

    suspend fun setUpdateSource(source: UpdateSource) = store.edit { it[UPDATE_SOURCE] = source.id }

    /** Look for a newer version when the app is opened. Off: only with the button in Settings. */
    val updateCheck: Flow<Boolean> = store.data.map { it[UPDATE_CHECK] ?: true }.distinctUntilChanged()

    /** Was the user asked to let the timers sound on the exact second? */
    val exactTimersAsked: Flow<Boolean> = store.data.map { it[EXACT_TIMERS_ASKED] ?: false }.distinctUntilChanged()

    suspend fun setExactTimersAsked() = store.edit { it[EXACT_TIMERS_ASKED] = true }

    suspend fun setUpdateCheck(on: Boolean) = store.edit { it[UPDATE_CHECK] = on }

    /** The body weight in kg that fills the `bodyweight` column, and the day it was set. */
    data class Bodyweight(val kg: Double, val date: LocalDate?)

    val bodyweight: Flow<Bodyweight> = store.data
        .map { Bodyweight(it[BODYWEIGHT] ?: DEFAULT_BODYWEIGHT, it[BODYWEIGHT_DATE]?.toDateOrNull()) }
        .distinctUntilChanged()

    suspend fun currentBodyweight(): Bodyweight = bodyweight.first()

    /** The user's own entry, dated [today], so an older server value never overwrites it. */
    suspend fun setBodyweight(kg: Double, today: LocalDate) {
        require(kg > 0 && kg < 500) { "Body weight out of range: $kg" }
        store.edit {
            it[BODYWEIGHT] = kg
            it[BODYWEIGHT_DATE] = today.toString()
        }
    }

    /**
     * Takes a value from elsewhere (the server, a scale through Health Connect) when it is dated
     * later than the local one. Returns true if taken.
     */
    suspend fun adoptBodyweight(kg: Double, date: String?): Boolean {
        val serverDate = date?.toDateOrNull() ?: return false
        if (kg <= 0 || kg >= 500) return false
        var taken = false
        store.edit {
            val local = it[BODYWEIGHT_DATE]?.toDateOrNull()
            if (local == null || serverDate > local) {
                it[BODYWEIGHT] = kg
                it[BODYWEIGHT_DATE] = serverDate.toString()
                taken = true
            }
        }
        return taken
    }

    /** The rest timer's length after a set in a normal block, in seconds. */
    val restSeconds: Flow<Int> = store.data.map { it[REST_SECONDS] ?: DEFAULT_REST_SECONDS }.distinctUntilChanged()

    /** The rest timer after a set; 0 = no automatic rest timer. */
    suspend fun setRestSeconds(sec: Int) {
        require(sec in 0..3600) { "Rest out of range: $sec" }
        store.edit { it[REST_SECONDS] = sec }
    }

    /** The countdown before an EMOM's first interval, in seconds; 0 = it starts at once. */
    val emomGetReadySeconds: Flow<Int> = store.data.map { it[EMOM_GET_READY] ?: DEFAULT_EMOM_GET_READY }.distinctUntilChanged()

    suspend fun setEmomGetReadySeconds(sec: Int) {
        require(sec in 0..60) { "Get-ready out of range: $sec" }
        store.edit { it[EMOM_GET_READY] = sec }
    }

    /** Move a circuit to the next round when the shown round is complete. */
    val autoAdvance: Flow<Boolean> = store.data.map { it[AUTO_ADVANCE] ?: true }.distinctUntilChanged()

    suspend fun setAutoAdvance(on: Boolean) = store.edit { it[AUTO_ADVANCE] = on }

    /** The rest timer in large digits, readable from across the room; off by default. */
    val largeRestTimer: Flow<Boolean> = store.data.map { it[LARGE_REST_TIMER] ?: false }.distinctUntilChanged()

    suspend fun setLargeRestTimer(on: Boolean) = store.edit { it[LARGE_REST_TIMER] = on }

    /**
     * During a workout, the body figure follows the ticked sets (true, the default), or shows the
     * whole workout from the start. The numbers always count the sets done so far.
     */
    val liveBody: Flow<Boolean> = store.data.map { it[LIVE_BODY] ?: true }.distinctUntilChanged()

    suspend fun setLiveBody(on: Boolean) = store.edit { it[LIVE_BODY] = on }

    /**
     * Offer the next weight for an exercise after this many sessions at the same one, and again
     * after as many more (Progression); 0 = never.
     */
    val weightReminder: Flow<Int> = store.data.map { it[WEIGHT_REMINDER] ?: Progression.DEFAULT_TIMES }.distinctUntilChanged()

    suspend fun setWeightReminder(times: Int) {
        require(times in Progression.TIMES) { "Weight reminder out of range: $times" }
        store.edit { it[WEIGHT_REMINDER] = times }
    }

    /** Mark exercises whose main muscles are still recovering, in a workout and when adding to one (default on). */
    val showRecovering: Flow<Boolean> = store.data.map { it[SHOW_RECOVERING] ?: true }.distinctUntilChanged()

    suspend fun setShowRecovering(on: Boolean) = store.edit { it[SHOW_RECOVERING] = on }

    /** A burst of 🎉 on screen when a set ticked in a workout is a personal record (default on). */
    val celebrateRecords: Flow<Boolean> = store.data.map { it[CELEBRATE] ?: true }.distinctUntilChanged()

    suspend fun setCelebrateRecords(on: Boolean) = store.edit { it[CELEBRATE] = on }

    /** A bigger burst on the summary after finishing a workout (default on). */
    val celebrateFinish: Flow<Boolean> = store.data.map { it[CELEBRATE_FINISH] ?: true }.distinctUntilChanged()

    suspend fun setCelebrateFinish(on: Boolean) = store.edit { it[CELEBRATE_FINISH] = on }

    /** The rest timer chimes when it runs out (the speaker on the rest bar). Off: it only vibrates. */
    val restSound: Flow<Boolean> = store.data.map { it[REST_SOUND] ?: true }.distinctUntilChanged()

    suspend fun setRestSound(on: Boolean) = store.edit {
        // Up to 0.5.0 the two were one setting: a held set keeps what it had.
        if (it[HOLD_SOUND] == null) it[HOLD_SOUND] = it[REST_SOUND] ?: true
        it[REST_SOUND] = on
    }

    /** A held set's cues chime (the speaker on its timer). Off: they only vibrate. As the rest timer until changed. */
    val holdSound: Flow<Boolean> = store.data.map { it[HOLD_SOUND] ?: it[REST_SOUND] ?: true }.distinctUntilChanged()

    suspend fun setHoldSound(on: Boolean) = store.edit { it[HOLD_SOUND] = on }

    /** An EMOM's cues chime (the speaker on the EMOM panel). Off: they only vibrate. */
    val emomSound: Flow<Boolean> = store.data.map { it[EMOM_SOUND] ?: true }.distinctUntilChanged()

    suspend fun setEmomSound(on: Boolean) = store.edit { it[EMOM_SOUND] = on }

    /** The timers' sound (the same for all of them), a Chime.Style id; null until picked (the default). */
    val timerSound: Flow<String?> = store.data.map { it[TIMER_SOUND] }.distinctUntilChanged()

    suspend fun setTimerSound(id: String) = store.edit { it[TIMER_SOUND] = id }

    private val barType = MapSerializer(String.serializer(), Double.serializer())

    /** The bar the user last chose on the number pad, per exercise name; it wins over the library's usual bar. */
    val bars: Flow<Map<String, Double>> = store.data
        .map { p -> p[BARS]?.let { runCatching { kotlinx.serialization.json.Json.decodeFromString(barType, it) }.getOrNull() } ?: emptyMap() }
        .distinctUntilChanged()

    suspend fun setBar(exercise: String, kg: Double) = store.edit { p ->
        val now = p[BARS]?.let { runCatching { kotlinx.serialization.json.Json.decodeFromString(barType, it) }.getOrNull() } ?: emptyMap()
        p[BARS] = kotlinx.serialization.json.Json.encodeToString(barType, now + (exercise to kg))
    }

    /** The rowing monitor connected to last, to point out among several; null before the first. */
    val lastRower: Flow<FoundMonitor?> = store.data
        .map { p -> p[LAST_ROWER]?.split(' ', limit = 2)?.takeIf { it.size == 2 }?.let { (address, name) -> FoundMonitor(address, name, 0) } }
        .distinctUntilChanged()

    suspend fun setLastRower(monitor: FoundMonitor?) = store.edit { p ->
        // An address has no spaces: "AA:BB:CC:DD:EE:FF PM5 430123456".
        if (monitor == null) p.remove(LAST_ROWER) else p[LAST_ROWER] = "${monitor.address} ${monitor.name}"
    }

    private val restType = MapSerializer(String.serializer(), Int.serializer())

    /** The rest after an exercise's sets, seconds (0: none), per exercise name; missing = the default. */
    val restByExercise: Flow<Map<String, Int>> = store.data
        .map { p -> p[REST_BY_EXERCISE]?.let { runCatching { kotlinx.serialization.json.Json.decodeFromString(restType, it) }.getOrNull() } ?: emptyMap() }
        .distinctUntilChanged()

    suspend fun setRestFor(exercise: String, seconds: Int?) = store.edit { p ->
        val now = p[REST_BY_EXERCISE]?.let { runCatching { kotlinx.serialization.json.Json.decodeFromString(restType, it) }.getOrNull() } ?: emptyMap()
        p[REST_BY_EXERCISE] = kotlinx.serialization.json.Json.encodeToString(restType, if (seconds == null) now - exercise else now + (exercise to seconds))
    }

    /** Exercises got new names ({old: new}): the bar and the rest chosen for them stay theirs. */
    suspend fun renameExercises(names: Map<String, String>) {
        fun <V> renamed(m: Map<String, V>): Map<String, V> {
            val (moved, kept) = m.entries.partition { it.key in names }
            return moved.associate { names.getValue(it.key) to it.value } + kept.associate { it.key to it.value }
        }
        val json = kotlinx.serialization.json.Json
        val newBars = renamed(bars.first())
        val newRests = renamed(restByExercise.first())
        store.edit {
            if (it[BARS] != null) it[BARS] = json.encodeToString(barType, newBars)
            if (it[REST_BY_EXERCISE] != null) it[REST_BY_EXERCISE] = json.encodeToString(restType, newRests)
        }
    }

    /** How the Workouts tab sorts: [SORT_NAME], [SORT_RECENT] or [SORT_COMPLETED]. */
    val templateSort: Flow<String> = store.data.map { it[TEMPLATE_SORT] ?: SORT_NAME }.distinctUntilChanged()

    suspend fun setTemplateSort(sort: String) = store.edit { it[TEMPLATE_SORT] = sort }

    /** The chat's thinking level; null until the user picks one (the server's default applies). */
    val chatLevel: Flow<String?> = store.data.map { it[CHAT_LEVEL] }.distinctUntilChanged()

    suspend fun setChatLevel(level: String) = store.edit { it[CHAT_LEVEL] = level }

    /** Write workouts to Health Connect; off until the user turns it on and allows it. */
    val healthConnect: Flow<Boolean> = store.data.map { it[HEALTH_CONNECT] ?: false }.distinctUntilChanged()

    suspend fun setHealthConnect(on: Boolean) = store.edit { it[HEALTH_CONNECT] = on }

    /** Also write the distance of cardio sets as distance records; off by default (a watch may count it too). */
    val healthDistance: Flow<Boolean> = store.data.map { it[HEALTH_DISTANCE] ?: false }.distinctUntilChanged()

    suspend fun setHealthDistance(on: Boolean) = store.edit { it[HEALTH_DISTANCE] = on }

    /** Also write an estimate of the active calories; off by default (a watch may count them too). */
    val healthCalories: Flow<Boolean> = store.data.map { it[HEALTH_CALORIES] ?: false }.distinctUntilChanged()

    suspend fun setHealthCalories(on: Boolean) = store.edit { it[HEALTH_CALORIES] = on }

    /** Read the body weight from Health Connect (a scale); off by default. */
    val healthWeight: Flow<Boolean> = store.data.map { it[HEALTH_WEIGHT] ?: false }.distinctUntilChanged()

    suspend fun setHealthWeight(on: Boolean) = store.edit { it[HEALTH_WEIGHT] = on }

    /** Read other apps' activities (runs, rides) from Health Connect into the history; off by default. */
    val healthActivities: Flow<Boolean> = store.data.map { it[HEALTH_ACTIVITIES] ?: false }.distinctUntilChanged()

    suspend fun setHealthActivities(on: Boolean) = store.edit { it[HEALTH_ACTIVITIES] = on }

    /** What was last written to Health Connect (see HealthSync): workout id to fingerprint. */
    val healthLedger: dev.johboh.workouttracker.data.health.HealthLedger = object : dev.johboh.workouttracker.data.health.HealthLedger {
        private val json = kotlinx.serialization.json.Json
        private val type = MapSerializer(String.serializer(), String.serializer())

        override suspend fun written(): Map<String, String> =
            store.data.first()[HEALTH_WRITTEN]?.let { runCatching { json.decodeFromString(type, it) }.getOrNull() } ?: emptyMap()

        override suspend fun setWritten(written: Map<String, String>) {
            store.edit { it[HEALTH_WRITTEN] = json.encodeToString(type, written) }
        }
    }

    /**
     * After the settings came back from a backup. The workouts didn't, until the first sync: with the list of what
     * was written, their sessions in Health Connect would look like deleted workouts and be removed. Without it
     * they are written again, over the same sessions.
     */
    suspend fun restored() {
        store.edit { it -= HEALTH_WRITTEN }
    }

    companion object {
        /**
         * Runs once, before anything reads the settings. Until 0.3.0 updates always came from the
         * user's server: an app that has a server then keeps it as the source, anything else (a new
         * install) gets its updates from GitHub.
         */
        fun migrations(): List<DataMigration<Preferences>> = listOf(object : DataMigration<Preferences> {
            override suspend fun shouldMigrate(currentData: Preferences): Boolean = currentData[UPDATE_SOURCE] == null

            override suspend fun migrate(currentData: Preferences): Preferences {
                val source = if (currentData[SERVER_URL].isNullOrEmpty()) UpdateSource.GitHub else UpdateSource.Server
                return currentData.toMutablePreferences().apply { this[UPDATE_SOURCE] = source.id }.toPreferences()
            }

            override suspend fun cleanUp() = Unit
        })

        const val DEFAULT_BODYWEIGHT = 72.0
        const val SORT_NAME = "name"
        const val SORT_RECENT = "recent"
        const val SORT_COMPLETED = "completed"
        const val DEFAULT_REST_SECONDS = 120
        const val DEFAULT_EMOM_GET_READY = 10
        private val EMOM_GET_READY = androidx.datastore.preferences.core.intPreferencesKey("emom_get_ready_seconds")
        private val REST_SECONDS = androidx.datastore.preferences.core.intPreferencesKey("rest_seconds")
        private val AUTO_ADVANCE = androidx.datastore.preferences.core.booleanPreferencesKey("auto_advance")
        private val LARGE_REST_TIMER = androidx.datastore.preferences.core.booleanPreferencesKey("large_rest_timer")
        private val LIVE_BODY = androidx.datastore.preferences.core.booleanPreferencesKey("live_body")
        private val WEIGHT_REMINDER = androidx.datastore.preferences.core.intPreferencesKey("weight_reminder")
        private val SHOW_RECOVERING = androidx.datastore.preferences.core.booleanPreferencesKey("show_recovering")
        private val CELEBRATE = androidx.datastore.preferences.core.booleanPreferencesKey("celebrate_records")
        private val CELEBRATE_FINISH = androidx.datastore.preferences.core.booleanPreferencesKey("celebrate_finish")
        private val REST_SOUND = androidx.datastore.preferences.core.booleanPreferencesKey("rest_sound")
        private val HOLD_SOUND = androidx.datastore.preferences.core.booleanPreferencesKey("hold_sound")
        private val EMOM_SOUND = androidx.datastore.preferences.core.booleanPreferencesKey("emom_sound")
        private val TIMER_SOUND = stringPreferencesKey("timer_sound")
        private val BARS = stringPreferencesKey("bars")
        private val REST_BY_EXERCISE = stringPreferencesKey("rest_by_exercise")
        private val LAST_ROWER = stringPreferencesKey("last_rower")
        private val TEMPLATE_SORT = stringPreferencesKey("template_sort")
        private val CHAT_LEVEL = stringPreferencesKey("chat_level")
        private val HEALTH_CONNECT = androidx.datastore.preferences.core.booleanPreferencesKey("health_connect")
        private val HEALTH_WRITTEN = stringPreferencesKey("health_written")
        private val HEALTH_DISTANCE = androidx.datastore.preferences.core.booleanPreferencesKey("health_distance")
        private val HEALTH_CALORIES = androidx.datastore.preferences.core.booleanPreferencesKey("health_calories")
        private val HEALTH_WEIGHT = androidx.datastore.preferences.core.booleanPreferencesKey("health_weight")
        private val HEALTH_ACTIVITIES = androidx.datastore.preferences.core.booleanPreferencesKey("health_activities")

        private val UPDATE_SOURCE = stringPreferencesKey("update_source")
        private val EXACT_TIMERS_ASKED = androidx.datastore.preferences.core.booleanPreferencesKey("exact_timers_asked")
        private val UPDATE_CHECK = androidx.datastore.preferences.core.booleanPreferencesKey("update_check")
        private val SERVER_URL = stringPreferencesKey("server_url")
        private val BODYWEIGHT = doublePreferencesKey("bodyweight")
        private val BODYWEIGHT_DATE = stringPreferencesKey("bodyweight_date")

        private fun String.toDateOrNull(): LocalDate? =
            try { LocalDate.parse(this) } catch (e: DateTimeParseException) { null }
    }
}
