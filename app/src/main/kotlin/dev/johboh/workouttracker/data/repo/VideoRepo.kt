package dev.johboh.workouttracker.data.repo

import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.data.net.MediaDto
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * The videos the server provides, in its order. They are paths on the server: a copy from before
 * 2026-12-24 may still have links to another site, which are not shown.
 */
fun List<MediaDto>.provided(): List<MediaDto> = filter { it.url?.startsWith("/") == true }

/** What to call the video among an exercise's others: its file's name, e.g. "Side view". */
val MediaDto.variant: String get() = name ?: if (kind.endsWith("_woman")) "Female" else "Male"

/** Reports an exercise's video as wrong to whoever runs the server. */
class VideoRepo(
    private val api: ApiClient,
    /** The exercise as a path segment: its id when known ([ExerciseRepo.pathSegment]). */
    private val segment: suspend (String) -> String,
) {
    suspend fun report(exercise: String, url: String?, comment: String?): ApiResult<Unit> {
        val body = ApiClient.jsonBody(
            buildJsonObject {
                put("url", url?.let(::JsonPrimitive) ?: JsonNull)
                put("comment", comment?.trim()?.takeIf { it.isNotEmpty() }?.let(::JsonPrimitive) ?: JsonNull)
            },
        )
        return when (val r = api.call { reportVideo(segment(exercise), body) }) {
            is ApiResult.Ok -> ApiResult.Ok(Unit, r.code)
            is ApiResult.Offline -> r
            is ApiResult.HttpError -> r
        }
    }
}
