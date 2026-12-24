package dev.johboh.workouttracker.data.health

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** An exercise session another app put in Health Connect: a run, a ride, a walk. */
@Serializable
data class HealthActivity(
    /** Health Connect's record id. */
    val id: String,
    val start: Long,
    val end: Long,
    /** Health Connect's exercise type. */
    val type: Int,
    val title: String? = null,
    /** The app that recorded it, as shown: "Fitbit". */
    val app: String,
) {
    /** "Run", or the session's own title when it has one ("Morning run"). */
    val label: String get() = title?.takeIf { it.isNotBlank() } ?: HealthTypes.label(type)
}

/**
 * The other apps' activities last read from Health Connect, kept in a file on the phone (never
 * sent anywhere) so the history shows them offline too.
 */
class HealthActivities(private val file: File, scope: CoroutineScope) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(HealthActivity.serializer())
    private val _items = MutableStateFlow<List<HealthActivity>>(emptyList())
    val items: StateFlow<List<HealthActivity>> = _items.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            runCatching { if (file.exists()) _items.value = json.decodeFromString(serializer, file.readText()) }
        }
    }

    suspend fun replace(list: List<HealthActivity>) = withContext(Dispatchers.IO) {
        if (list == _items.value) return@withContext
        if (list.isEmpty()) {
            file.delete()
        } else {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.encodeToString(serializer, list))
            tmp.renameTo(file)
        }
        _items.value = list
    }
}
