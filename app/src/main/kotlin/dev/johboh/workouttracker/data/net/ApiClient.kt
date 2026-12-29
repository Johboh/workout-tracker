package dev.johboh.workouttracker.data.net

import dev.johboh.workouttracker.data.diagnostics.DiagnosticsLog
import dev.johboh.workouttracker.domain.format.DomainJson
import dev.johboh.workouttracker.domain.model.Entry
import dev.johboh.workouttracker.domain.model.Template
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/** The outcome of one API call. Every failure is one of two kinds, so callers cannot miss one. */
sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T, val code: Int) : ApiResult<T>

    /**
     * The server cannot be reached: no connection, DNS failure, timeout, TLS failure. Not an error to
     * show; the app is offline.
     */
    data class Offline(val cause: Throwable) : ApiResult<Nothing>

    /** The server answered with an error, or with a body the app cannot read. */
    data class HttpError(val code: Int, val message: String, val body: String?) : ApiResult<Nothing> {
        val retryable: Boolean get() = code >= 500 || code == 0
    }
}

/**
 * Calls the API at the base URL from settings. The URL is read on every call, so a change in settings
 * applies at once. Short timeouts: an answer that takes longer means the server cannot be
 * reached from here.
 */
class ApiClient(
    private val baseUrl: suspend () -> String,
    private val okHttp: OkHttpClient = defaultOkHttp(),
) {
    @Volatile private var cached: Pair<String, ApiService>? = null

    private fun service(url: String): ApiService {
        cached?.let { (u, s) -> if (u == url) return s }
        val s = Retrofit.Builder()
            .baseUrl("$url/")
            .client(okHttp)
            .addConverterFactory(responseJson.asConverterFactory(JSON))
            .build()
            .create(ApiService::class.java)
        cached = url to s
        return s
    }

    suspend fun <T : Any> call(block: suspend ApiService.() -> Response<T>): ApiResult<T> {
        val url = baseUrl()
        if (url.isEmpty()) return ApiResult.HttpError(0, NO_SERVER, null)
        val response = try {
            service(url).block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            return ApiResult.Offline(e)
        } catch (e: SerializationException) {
            return ApiResult.HttpError(0, "Unreadable answer from the server: ${e.message}", null)
        } catch (e: IllegalArgumentException) {
            return ApiResult.HttpError(0, "Bad server address or request: ${e.message}", null)
        }
        if (!response.isSuccessful) {
            val body = try { response.errorBody()?.string() } catch (e: IOException) { null }
            return ApiResult.HttpError(response.code(), errorMessage(response.code(), body), body)
        }
        val value = response.body() ?: return ApiResult.HttpError(response.code(), "Empty answer from the server", null)
        return ApiResult.Ok(value, response.code())
    }

    companion object {
        private val JSON = "application/json".toMediaType()

        /** Shown where a server is needed and none has been entered. */
        const val NO_SERVER = "No server address yet. Enter it in Settings, Server and sync"

        /** A value as one escaped path segment: "Cat/Cow" -> "Cat%2FCow", spaces as %20. */
        fun segment(value: String): String =
            HttpUrl.Builder().scheme("https").host("x").addPathSegment(value).build().encodedPathSegments.single()

        /**
         * An exercise in a path: its id (a string, "custom-…" for one the user created; it never
         * changes) when known, else its exact name; either way one escaped segment. Logged sets and
         * templates, and /exercises/history?name=, keep using the name.
         */
        fun exerciseSegment(id: String?, name: String): String = segment(id?.takeIf { it.isNotBlank() } ?: name)

        /** A JSON request body. */
        fun jsonBody(body: JsonObject): RequestBody = body.toString().toRequestBody(JSON)

        /** For reading answers: tolerant of anything the server adds. */
        val responseJson = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

        fun defaultOkHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(::logged)
            .build()

        /** What was asked and how it went, for the diagnostics log. Not what was sent, nor where to. */
        private fun logged(chain: Interceptor.Chain): okhttp3.Response {
            val request = chain.request()
            val start = System.nanoTime()
            fun say(how: String) = DiagnosticsLog.log("server") { "${request.method} ${request.url.encodedPath}: $how, ${(System.nanoTime() - start) / 1_000_000} ms" }
            return try {
                chain.proceed(request).also { say("${it.code}") }
            } catch (e: IOException) {
                // Its message has the address.
                say(e.javaClass.simpleName)
                throw e
            }
        }

        /** For a whole history in one go, up or down: more patient than [defaultOkHttp]. */
        fun patientOkHttp(): OkHttpClient = defaultOkHttp().newBuilder()
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(3, TimeUnit.MINUTES)
            .build()

        /**
         * PUT /workouts body: the entries (every column present, null where empty), and for a
         * workout started from a template its id, the carry-over asked for (`values` is the
         * server's default, so it is left out), the swaps and the layout as finished.
         */
        fun workoutBody(
            entries: List<Entry>,
            templateId: String? = null,
            templateUpdate: String? = null,
            swaps: List<dev.johboh.workouttracker.domain.session.Swap> = emptyList(),
            layout: List<dev.johboh.workouttracker.domain.model.TBlock>? = null,
            /** From a file: the server keeps apart what was not logged in the app. */
            imported: Boolean = false,
        ): RequestBody {
            val list = DomainJson.entries.encodeToJsonElement(ListSerializer(Entry.serializer()), entries)
            val body = buildJsonObject {
                put("entries", list)
                if (imported) put("source", JsonPrimitive("import"))
                if (templateId != null) {
                    put("template_id", JsonPrimitive(templateId))
                    if (templateUpdate != null && templateUpdate != "values") put("template_update", JsonPrimitive(templateUpdate))
                    // Swaps only mean something against a template.
                    if (swaps.isNotEmpty()) {
                        put("swaps", DomainJson.entries.encodeToJsonElement(ListSerializer(dev.johboh.workouttracker.domain.session.Swap.serializer()), swaps))
                    }
                    // Tells skipped sets (the template keeps them) from deleted ones.
                    if (layout != null) put("layout", DomainJson.template.encodeToJsonElement(ListSerializer(dev.johboh.workouttracker.domain.model.TBlock.serializer()), layout))
                }
            }
            return body.toString().toRequestBody(JSON)
        }

        /**
         * PUT /templates body: the template, no nulls or default flags, plus `base_rev` if known.
         * `fixed` is always sent; the read-only `last_done` and `can_undo` never are.
         */
        fun templateBody(template: Template, baseRev: Long?): RequestBody {
            val t = DomainJson.template.encodeToJsonElement(Template.serializer(), template).jsonObject
            val body = buildJsonObject {
                t.forEach { (k, v) -> if (k != "last_done" && k != "can_undo") put(k, v) }
                put("fixed", JsonPrimitive(template.fixed))
                if (baseRev != null) put("base_rev", JsonPrimitive(baseRev))
            }
            return body.toString().toRequestBody(JSON)
        }

        /** The server's `{"error": …}`, or FastAPI's `{"detail": [{"msg": …}]}`, as one line. */
        fun errorMessage(code: Int, body: String?): String {
            val parsed = try {
                body?.let { responseJson.parseToJsonElement(it).jsonObject }
            } catch (e: Exception) {
                null
            }
            val error = (parsed?.get("error") as? JsonPrimitive)?.content
            val detail = (parsed?.get("detail") as? JsonArray)?.joinToString("; ") { d ->
                (d as? JsonObject)?.get("msg")?.jsonPrimitive?.content ?: d.toString()
            } ?: (parsed?.get("detail") as? JsonPrimitive)?.content
            return "HTTP $code" + ((error ?: detail)?.let { ": $it" } ?: "")
        }
    }
}
