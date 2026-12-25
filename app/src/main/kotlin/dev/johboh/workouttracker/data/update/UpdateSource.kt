package dev.johboh.workouttracker.data.update

/** Where newer versions of the app come from. All offer the same app, signed with the same key. */
enum class UpdateSource(val id: String, val label: String, val description: String) {
    /** The releases of the project on GitHub: the default. */
    GitHub("github", "GitHub, stable", "Only released versions. For most people."),

    /** The releases, and the builds between them. */
    GitHubBeta("github-beta", "GitHub, beta", "Also new changes that are not released yet. You can't go back to an older version."),

    /** The user's own server (GET /app/latest), for trying a build before it is released. */
    Server("server", "My server", "Builds published on your own server, for development.");

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: GitHub
    }
}
