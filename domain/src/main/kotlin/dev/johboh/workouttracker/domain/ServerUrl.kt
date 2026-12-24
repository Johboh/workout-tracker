package dev.johboh.workouttracker.domain

import java.net.URI
import java.net.URISyntaxException

/** The REST API's base URL, as the user enters it in settings. There is no default: everybody runs their own server. */
object ServerUrl {
    sealed interface Result {
        /** [url] is normalised: no surrounding blanks, lower-case scheme and host, no trailing slash. */
        data class Valid(val url: String) : Result
        data class Invalid(val reason: String) : Result
    }

    fun parse(input: String): Result {
        val text = input.trim()
        if (text.isEmpty()) return Result.Invalid("Enter the server address")
        val uri = try {
            URI(text)
        } catch (e: URISyntaxException) {
            return Result.Invalid("Not a valid address")
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            return Result.Invalid("The address must start with https:// or http://")
        }
        val host = uri.host?.lowercase()
        if (host.isNullOrEmpty()) return Result.Invalid("The address has no host name")
        if (uri.rawQuery != null || uri.rawFragment != null) {
            return Result.Invalid("Leave out ? and # parts")
        }
        if (uri.rawUserInfo != null) return Result.Invalid("Leave out user names and passwords")
        val port = if (uri.port == -1) "" else ":${uri.port}"
        val path = (uri.rawPath ?: "").trimEnd('/')
        return Result.Valid("$scheme://$host$port$path")
    }
}
