package dev.johboh.workouttracker.data.update

import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The newest release on GitHub, from the `latest.json` the release workflow attaches to every release.
 * It is read from the web address of the latest release, not GitHub's API, which allows few requests.
 */
class GitHubReleases(
    private val url: String = LATEST,
    private val okHttp: OkHttpClient = ApiClient.defaultOkHttp(),
) {
    /** The newest release, with only the changes that came after version code [since]. */
    suspend fun latest(since: Long): ApiResult<ReleaseDto> = withContext(Dispatchers.IO) {
        try {
            okHttp.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) return@withContext ApiResult.HttpError(r.code, "HTTP ${r.code} from GitHub", null)
                val release = ApiClient.responseJson.decodeFromString(ReleaseDto.serializer(), r.body.string())
                ApiResult.Ok(release.copy(changes = release.changes.filter { it.versionCode > since }), r.code)
            }
        } catch (e: IOException) {
            ApiResult.Offline(e)
        } catch (e: SerializationException) {
            ApiResult.HttpError(0, "Unreadable answer from GitHub: ${e.message}", null)
        }
    }

    companion object {
        const val PROJECT = "https://github.com/Johboh/workout-tracker"

        /** The server. */
        const val SERVER_PROJECT = "https://github.com/Johboh/workout-tracker-backend"
        private const val LATEST = "$PROJECT/releases/latest/download/latest.json"
    }
}
