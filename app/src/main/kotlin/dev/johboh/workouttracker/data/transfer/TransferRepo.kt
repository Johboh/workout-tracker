package dev.johboh.workouttracker.data.transfer

import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.data.net.ApiService
import dev.johboh.workouttracker.data.sync.SyncResult
import java.time.LocalDate
import java.util.Base64
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import retrofit2.Response

/** It worked, or what to tell the user. */
sealed interface Transferred<out T> {
    data class Ok<T>(val value: T) : Transferred<T>
    data class Failed(val message: String) : Transferred<Nothing>
}

/** A file to import. */
class ImportFile(val name: String?, internal val bytes: ByteArray) {
    /** As sent to the server. */
    internal val base64: String by lazy { Base64.getEncoder().encodeToString(bytes) }
}

/**
 * Workouts to and from a CSV file. The phone writes the file itself. Without a server it reads one as well
 * ([PhoneTransfer]). With one, the server does the import, so that it can be undone on its web page too.
 *
 * What waits on this phone goes up first ([sync]): a workout the server does not know could come in a second time
 * from a file. [waiting] counts the workouts that wait even then.
 */
class TransferRepo(
    private val api: ApiClient,
    /** true: with the history, also when it was pulled just before. */
    private val sync: suspend (Boolean) -> SyncResult,
    private val waiting: suspend () -> Int,
    private val phone: PhoneTransfer,
    /** The server's workouts have been here at least once. */
    private val pulled: suspend () -> Boolean,
    private val hasServer: suspend () -> Boolean,
) {
    /** The workouts from [from] to [to], both days included; null for no limit. [plain]: only the columns other apps have too. */
    suspend fun export(from: LocalDate?, to: LocalDate?, plain: Boolean): Transferred<ByteArray> {
        // For what was changed on the web page; without a connection it is what the phone has.
        if (hasServer()) sync(true)
        if (!pulled()) return Transferred.Failed(OFFLINE)
        return phone.export(from, to, plain)?.let { Transferred.Ok(it) } ?: Transferred.Failed("There are no workouts in those days.")
    }

    /** What importing [file] would do. Changes nothing. */
    suspend fun preview(file: ImportFile): Transferred<ImportPlanDto> =
        if (!hasServer()) phone.preview(file) else pushFirst() ?: call { importPreview(ApiClient.jsonBody(body(file))) }

    /** Imports the file's new workouts, all or none; [overlapping]: also those at the same time as one that is here. */
    suspend fun import(file: ImportFile, choices: Map<String, ExerciseChoice>, overlapping: Boolean): Transferred<ImportDoneDto> =
        if (!hasServer()) phone.import(file, choices, overlapping) else pushFirst() ?: call(LOST) {
            importWorkouts(
                ApiClient.jsonBody(
                    body(file, "exercises" to JsonObject(choices.mapValues { it.value.json() }), "overlapping" to JsonPrimitive(overlapping)),
                ),
            )
        }

    /** The imports done, newest first. */
    suspend fun imports(): Transferred<List<PastImportDto>> {
        if (!hasServer()) return Transferred.Ok(phone.imports())
        return when (val r = call { imports() }) {
            is Transferred.Failed -> r
            is Transferred.Ok -> Transferred.Ok(r.value.imports)
        }
    }

    /** Deletes an import's workouts, except those changed since. */
    suspend fun undo(id: Long): Transferred<ImportUndoneDto> =
        if (!hasServer()) phone.undo(id) else pushFirst() ?: call { undoImport(id) }

    private suspend fun pushFirst(): Transferred.Failed? {
        if (sync(false) == SyncResult.Offline) return Transferred.Failed(OFFLINE)
        return when (val n = waiting()) {
            0 -> null
            1 -> Transferred.Failed("A workout changed on this phone is not on the server yet. $SYNC_FIRST")
            else -> Transferred.Failed("$n workouts changed on this phone are not on the server yet. $SYNC_FIRST")
        }
    }

    private suspend fun <T : Any> call(offline: String = OFFLINE, block: suspend ApiService.() -> Response<T>): Transferred<T> = when (val r = api.call(block)) {
        is ApiResult.Ok -> Transferred.Ok(r.value)
        is ApiResult.Offline -> Transferred.Failed(offline)
        // The server's own words, written for the user.
        is ApiResult.HttpError -> Transferred.Failed(r.message.removePrefix("HTTP ${r.code}: "))
    }

    companion object {
        const val OFFLINE = "Can't reach the server. Check the connection and try again."

        /** Sent, but no answer: it may have been done. */
        const val LOST = "The connection was lost, so the import may be done or not. Choose the file again to see: a workout that is here is not added twice."
        private const val SYNC_FIRST = "See Settings → Server and sync, then try again."

        private fun body(file: ImportFile, vararg more: Pair<String, kotlinx.serialization.json.JsonElement>) = buildJsonObject {
            put("file", JsonPrimitive(file.base64))
            file.name?.let { put("filename", JsonPrimitive(it)) }
            more.forEach { (k, v) -> put(k, v) }
        }
    }
}
