package dev.johboh.workouttracker.data.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The newest release: GET /app/latest on the user's server (put there by tools/publish-release.sh), or
 * `latest.json` of the latest release on GitHub (made by the release workflow).
 */
@Serializable
data class ReleaseDto(
    @SerialName("package") val packageName: String? = null,
    @SerialName("version_code") val versionCode: Long,
    @SerialName("version_name") val versionName: String,
    val size: Long,
    /** Lower-case hex. */
    val sha256: String,
    /** A path on the server, such as /app/workout-tracker-0.3.0.apk, or a whole address (GitHub). */
    val url: String,
    @SerialName("published_at") val publishedAt: String? = null,
    /** What changed since the installed version (the server is asked with ?since=), newest first. */
    val changes: List<ReleaseNote> = emptyList(),
) {
    val isBeta: Boolean get() = isBeta(versionName)

    /** Where to download the APK, for a release found at [baseUrl]. */
    fun downloadUrl(baseUrl: String): String = if (url.startsWith("https://")) url else baseUrl.trimEnd('/') + url
}

/** A build between two releases, such as 0.3.1-dev.7. */
fun isBeta(versionName: String): Boolean = '-' in versionName

/** One change, in a short line, and the version that brought it. */
@Serializable
data class ReleaseNote(
    @SerialName("version_code") val versionCode: Long,
    val note: String,
)
