package dev.johboh.workouttracker.data.diagnostics

import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody

/** The diagnostics log as a file to save or share, or to the user's own server. Only when the user asks. */
class LogExport(private val log: LogFile, private val api: ApiClient, /** Of the exported files, see res/xml/files.xml. */ private val dir: File) {
    sealed interface Sent {
        data class Ok(val name: String) : Sent
        data class Failed(val message: String) : Sent
    }

    /** The log, zipped; null when there is none, or no room for it. */
    suspend fun file(): File? {
        val old = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        dir.listFiles()?.filter { it.lastModified() < old }?.forEach { it.delete() }
        val to = File(dir, "workout-tracker-diagnostics-${LocalDateTime.now().format(STAMP)}.zip")
        return try {
            to.takeIf { log.zip(it) }
        } catch (_: IOException) {
            null
        }
    }

    suspend fun send(): Sent {
        val file = file() ?: return Sent.Failed(NOTHING)
        return when (val r = api.call { sendLog(file.asRequestBody(ZIP)) }) {
            is ApiResult.Ok -> Sent.Ok(r.value.name)
            is ApiResult.Offline -> Sent.Failed("The server can't be reached. The log is still on this phone.")
            is ApiResult.HttpError -> Sent.Failed(
                // An older one has no such address: 405 where it has another one like it.
                if (r.code == 404 || r.code == 405) "Your server is too old to take a log. Update it, or save the log as a file."
                else "The log could not be sent: ${r.message}",
            )
        }.also { file.delete() }
    }

    companion object {
        const val NOTHING = "The log could not be written to a file. Try again."
        private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
        private val ZIP = "application/zip".toMediaType()
    }
}
