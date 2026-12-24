package dev.johboh.workouttracker

/** The server of the live tests: -Plive=true -PserverUrl=<address>. */
object LiveServer {
    val url: String get() = System.getProperty("serverUrl") ?: error("Give the server's address: -PserverUrl=https://...")
}
