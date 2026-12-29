package dev.johboh.workouttracker.data.net

import dev.johboh.workouttracker.data.transfer.ImportDoneDto
import dev.johboh.workouttracker.data.transfer.ImportPlanDto
import dev.johboh.workouttracker.data.transfer.ImportUndoneDto
import dev.johboh.workouttracker.data.transfer.ImportsDto
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * The endpoints the app uses. Bodies of PUTs are prebuilt [RequestBody]s, because entries and
 * templates need different JSON settings (ApiClient).
 */
interface ApiService {
    @GET("health")
    suspend fun health(): Response<HealthDto>

    @GET("exercises")
    suspend fun exercises(): Response<ExercisesDto>

    @GET("bodyweight")
    suspend fun bodyweight(): Response<BodyweightDto>

    @GET("workouts")
    suspend fun workouts(@Query("limit") limit: Int): Response<WorkoutsDto>

    /** [key]: the start (all digits) or an app workout's client_id. */
    @GET("workouts/{key}")
    suspend fun workout(@Path("key") key: String): Response<WorkoutDto>

    @PUT("workouts/{clientId}")
    suspend fun putWorkout(@Path("clientId") clientId: String, @Body body: RequestBody): Response<PutWorkoutDto>

    /** An exercise made here without a server. 409: it has one with that name. */
    @PUT("exercises/{id}")
    suspend fun putExercise(@Path("id") id: String, @Body body: RequestBody): Response<okhttp3.ResponseBody>

    @DELETE("workouts/{clientId}")
    suspend fun deleteWorkout(@Path("clientId") clientId: String): Response<DeletedDto>

    /** Every entry of every workout, in one call. */
    @GET("data")
    suspend fun allEntries(@Query("all") all: Boolean = true): Response<DataDto>

    @GET("templates")
    suspend fun templates(@Query("since_rev") sinceRev: Long? = null): Response<TemplatesDto>

    @GET("templates/{id}")
    suspend fun template(@Path("id") id: String): Response<ServerTemplateDto>

    @PUT("templates/{id}")
    suspend fun putTemplate(@Path("id") id: String, @Body body: RequestBody): Response<ServerTemplateDto>

    @DELETE("templates/{id}")
    suspend fun deleteTemplate(@Path("id") id: String): Response<DeletedDto>

    /** Undo the last carry-over into the template; 409 if there is none, or it changed since. */
    @POST("templates/{id}/undo")
    suspend fun undoTemplate(@Path("id") id: String): Response<ServerTemplateDto>

    /** The latest sessions of an exercise in any workout: "Start from last time?". */
    @GET("exercises/history")
    suspend fun exerciseHistory(@Query("name") name: String, @Query("limit") limit: Int = 1): Response<ExerciseHistoryDto>

    @GET("templates/from-history")
    suspend fun suggestions(): Response<SuggestionsDto>

    // The chat. Sending a message is a stream, so it is not here but in ChatClient.
    @GET("chat/config")
    suspend fun chatConfig(): Response<ChatConfigDto>

    @GET("chats")
    suspend fun chats(): Response<ChatsDto>

    @GET("chats/{id}")
    suspend fun chat(@Path("id") id: String): Response<ChatDto>

    @DELETE("chats/{id}")
    suspend fun deleteChat(@Path("id") id: String): Response<ChatDeletedDto>

    /** One exercise with everything, including `html` (which the list leaves out). [name]: [ApiClient.segment]. */
    @GET("exercises/{name}")
    suspend fun exercise(@Path("name", encoded = true) name: String): Response<ExerciseDto>

    /** "This video shows the wrong exercise": {"url", "comment"}. */
    @POST("exercises/{name}/video/report")
    suspend fun reportVideo(@Path("name", encoded = true) name: String, @Body body: RequestBody): Response<kotlinx.serialization.json.JsonObject>

    @GET("workouts/{key}/muscles")
    suspend fun workoutMuscles(@Path("key") key: String): Response<WorkoutMusclesDto>

    @GET("templates/{id}/muscles")
    suspend fun templateMuscles(@Path("id") id: String): Response<WorkoutMusclesDto>

    /** "I feel lucky": a workout generated from the history. Nothing is stored. */
    @POST("lucky")
    suspend fun lucky(@Body body: RequestBody): Response<dev.johboh.workouttracker.data.lucky.LuckyDto>

    /** Swap exercise: what to do instead of one exercise of the workout. Nothing is stored. */
    @POST("swap")
    suspend fun swap(@Body body: RequestBody): Response<dev.johboh.workouttracker.data.swap.SwapDto>

    @POST("suggest")
    suspend fun suggest(@Body body: RequestBody): Response<dev.johboh.workouttracker.data.swap.SwapDto>

    /** The diagnostics log, zipped: the server keeps it as a file. */
    @POST("app/logs")
    suspend fun sendLog(@Body body: RequestBody): Response<LogSentDto>

    /** What importing a CSV file would do: {"file": base64, "filename"}. Nothing is stored. */
    @POST("import/preview")
    suspend fun importPreview(@Body body: RequestBody): Response<ImportPlanDto>

    @POST("import")
    suspend fun importWorkouts(@Body body: RequestBody): Response<ImportDoneDto>

    @GET("imports")
    suspend fun imports(): Response<ImportsDto>

    @POST("imports/{id}/undo")
    suspend fun undoImport(@Path("id") id: Long): Response<ImportUndoneDto>

    /**
     * In-app updates: the newest release on the server, with what changed after [since] (the
     * installed version code); 404 when none is published.
     */
    @GET("app/latest")
    suspend fun latestRelease(@retrofit2.http.Query("since") since: Long? = null): Response<dev.johboh.workouttracker.data.update.ReleaseDto>
}

/** The name the server gave the log's file. */
@kotlinx.serialization.Serializable
data class LogSentDto(val name: String)
