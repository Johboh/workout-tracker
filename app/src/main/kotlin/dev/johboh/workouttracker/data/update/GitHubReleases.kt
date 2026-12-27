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
 * The betas are in a pre-release, which GitHub never counts as the latest release.
 */
class GitHubReleases(
    private val url: String = STABLE,
    private val betaUrl: String = BETA,
    private val okHttp: OkHttpClient = ApiClient.defaultOkHttp(),
) {
    /**
     * The newest release, with only the changes that came after version code [since]. With [beta] the newest
     * of the releases and the betas; when one of the two can't be read, the other counts if it is newer than [since].
     */
    suspend fun latest(since: Long, beta: Boolean = false): ApiResult<ReleaseDto> = withContext(Dispatchers.IO) {
        val release = read(url, since)
        if (!beta) return@withContext release
        val both = listOf(release, read(betaUrl, since))
        val newest = both.filterIsInstance<ApiResult.Ok<ReleaseDto>>().maxByOrNull { it.value.versionCode }
        // There may be no beta, or no release, yet.
        val failed = both.firstOrNull { it !is ApiResult.Ok && !(it is ApiResult.HttpError && it.code == 404) }
        when {
            newest != null && newest.value.versionCode > since -> newest
            else -> failed ?: newest ?: release
        }
    }

    private fun read(url: String, since: Long): ApiResult<ReleaseDto> =
        try {
            okHttp.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) return ApiResult.HttpError(r.code, "HTTP ${r.code} from GitHub", null)
                val release = ApiClient.responseJson.decodeFromString(ReleaseDto.serializer(), r.body.string())
                ApiResult.Ok(release.copy(changes = release.changes.filter { it.versionCode > since }), r.code)
            }
        } catch (e: IOException) {
            ApiResult.Offline(e)
        } catch (e: SerializationException) {
            ApiResult.HttpError(0, "Unreadable answer from GitHub: ${e.message}", null)
        }

    companion object {
        const val PROJECT = "https://github.com/Johboh/workout-tracker"
        const val PRIVACY = "$PROJECT/blob/main/PRIVACY.md"

        /** The server. */
        const val SERVER_PROJECT = "https://github.com/Johboh/workout-tracker-backend"
        private const val STABLE = "$PROJECT/releases/latest/download/latest.json"
        private const val BETA = "$PROJECT/releases/download/beta/latest.json"
    }
}
