package dev.johboh.workouttracker.data.chat

import dev.johboh.workouttracker.data.net.ApiClient
import java.io.EOFException
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** One event of the answer stream of `POST /chat`. */
sealed interface ChatEvent {
    /** Always first: the conversation's id, new or the one sent. */
    data class Started(val id: String) : ChatEvent

    /** The server looked something up or changed something; [label] is for the user. */
    data class Tool(val name: String, val label: String) : ChatEvent

    /** A piece of the answer (Markdown), to append. */
    data class Text(val text: String) : ChatEvent

    /** The answer is complete and saved. */
    data object Done : ChatEvent

    /** The turn failed; the stream ends here. */
    data class Failed(val message: String) : ChatEvent

    companion object {
        /** The tool that creates or changes one of the user's workouts (templates). */
        const val SAVE_WORKOUT = "save_workout"

        /** A `data: {json}` line as an event; null for anything else (blank lines, comments, unknown types). */
        fun parse(line: String): ChatEvent? {
            if (!line.startsWith("data:")) return null
            val obj = try {
                ApiClient.responseJson.parseToJsonElement(line.removePrefix("data:").trim()) as? JsonObject
            } catch (e: Exception) {
                null
            } ?: return null
            fun str(key: String) = (obj[key] as? JsonPrimitive)?.contentOrNull
            return when (str("type")) {
                "chat" -> str("id")?.let(::Started)
                "tool" -> Tool(str("name").orEmpty(), str("label") ?: str("name").orEmpty())
                "text" -> str("text")?.let(::Text)
                "done" -> Done
                "error" -> Failed(str("message") ?: "Something went wrong")
                else -> null
            }
        }
    }
}

/**
 * The connection failed, or closed before the answer was complete. [started] says whether the
 * server had already answered with something, so the message did reach it.
 */
class ChatConnectionLost(val started: Boolean, cause: IOException) : IOException(cause.message, cause)

/**
 * Sends chat messages and reads the streamed answer line by line. It is a POST, so this is a plain
 * streaming read, not an EventSource. An answer can take a couple of minutes, so there is no
 * overall time limit; only a long silence between two events ends it.
 */
class ChatClient(
    private val baseUrl: suspend () -> String,
    okHttp: OkHttpClient = ApiClient.defaultOkHttp(),
) {
    private val http = okHttp.newBuilder()
        .readTimeout(5, TimeUnit.MINUTES)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    /**
     * Cold: each collection sends the message once. Throws [ChatConnectionLost] on a network failure,
     * after every event read before it: the failure travels with the events, as one thrown inside
     * would cancel the collector and could drop the last of them.
     */
    fun send(message: String, chatId: String?, level: String?): Flow<ChatEvent> = flow<Result<ChatEvent>> {
        val body = buildJsonObject {
            put("message", JsonPrimitive(message))
            put("chat_id", chatId?.let(::JsonPrimitive) ?: JsonNull)
            if (level != null) put("thinking_level", JsonPrimitive(level))
        }
        val base = baseUrl()
        if (base.isEmpty()) {
            emit(Result.success(ChatEvent.Failed(ApiClient.NO_SERVER)))
            return@flow
        }
        val request = Request.Builder()
            .url("$base/chat")
            .header("Accept", "text/event-stream")
            .post(body.toString().toRequestBody(JSON))
            .build()
        val call = http.newCall(request)
        // A blocking read does not see coroutine cancellation; cancelling the call ends it.
        currentCoroutineContext().job.invokeOnCompletion { call.cancel() }
        var started = false
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    emit(Result.success(ChatEvent.Failed(errorText(response.code, response.body.string()))))
                    return@flow
                }
                val source = response.body.source()
                while (true) {
                    val line = source.readUtf8Line() ?: throw EOFException("The answer ended early")
                    val event = ChatEvent.parse(line) ?: continue
                    started = true
                    emit(Result.success(event))
                    if (event is ChatEvent.Done || event is ChatEvent.Failed) return@flow
                }
            }
        } catch (e: IOException) {
            emit(Result.failure(ChatConnectionLost(started, e)))
        }
    }.flowOn(Dispatchers.IO).map { it.getOrThrow() }

    private companion object {
        val JSON = "application/json".toMediaType()

        /** The server's own `{"error": …}` when there is one, else "HTTP 500". */
        fun errorText(code: Int, body: String?): String {
            val error = try {
                body?.let { ApiClient.responseJson.parseToJsonElement(it) as? JsonObject }
                    ?.get("error")?.let { (it as? JsonPrimitive)?.contentOrNull }
            } catch (e: Exception) {
                null
            }
            return error ?: ApiClient.errorMessage(code, body)
        }
    }
}
