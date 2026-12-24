package dev.johboh.workouttracker

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.platform.app.InstrumentationRegistry
import dev.johboh.workouttracker.data.net.ExerciseDto
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * The server the tests leave the app with: `-e server <address>` (emulator-test.sh passes
 * WORKOUT_SERVER), or none that exists.
 */
object TestServer {
    val url: String get() = InstrumentationRegistry.getArguments().getString("server") ?: "https://test.invalid"
}

/** What the shared UI tests have in common: the app offline, with an empty database and a small library. */
object UiTestSetup {
    /** On the JVM (Robolectric), not on a device. */
    val onJvm: Boolean get() = Build.FINGERPRINT == "robolectric"

    val c: AppContainer get() = InstrumentationRegistry.getInstrumentation().targetContext.container

    val LIBRARY = listOf(
        ExerciseDto("Squat", type = "strength", fields = listOf("weight", "reps"), equipment = "barbell", barKg = 20.0, primaryMuscles = listOf("Quads", "Glutes"), secondaryMuscles = listOf("Lower Back")),
        ExerciseDto("Bench Press", type = "strength", fields = listOf("weight", "reps"), equipment = "barbell", barKg = 20.0, primaryMuscles = listOf("Chest"), secondaryMuscles = listOf("Triceps")),
        ExerciseDto("Rowing (Machine)", type = "cardio", fields = listOf("distanceKM", "rpm", "time-per-500", "calories", "heartRate", "time"), primaryMuscles = listOf("Lats")),
    )

    /**
     * Runs [block] off the main thread and waits. On the JVM the tests run on the main thread, so
     * runBlocking there can deadlock: a setting the app is saving waits for the main thread, and
     * the test's waits for that one.
     */
    fun <T> ComposeTestRule.io(block: suspend () -> T): T {
        val job = CoroutineScope(Dispatchers.IO).async { block() }
        // waitForIdle lets the main thread run what the app has posted to it.
        waitUntil("background work", 20_000) { waitForIdle(); job.isCompleted }
        return runBlocking { job.await() }
    }

    fun isolate(rule: ComposeTestRule) = rule.io {
        // The workout screen asks for notifications; answered here so no dialog covers the app.
        if (!onJvm && Build.VERSION.SDK_INT >= 33) {
            val i = InstrumentationRegistry.getInstrumentation()
            i.uiAutomation.grantRuntimePermission(i.targetContext.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        }
        c.settings.setServerUrl("https://test.invalid")
        c.syncEngine.run()
        c.sessions.discard()
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        c.exercises.replaceLibrary(LIBRARY)
    }

    /** Leaves nothing behind; on the JVM the server stays unreachable. */
    fun restore(rule: ComposeTestRule) = rule.io {
        c.sessions.discard()
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        if (!onJvm) c.settings.setServerUrl(TestServer.url)
    }

    fun ComposeTestRule.waitFor(matcher: SemanticsMatcher) =
        waitUntil("$matcher", 20_000) { onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    /** With -Pshots=<dir> on the JVM: saves the activity's content as [name].png, to look at. */
    fun shot(rule: ComposeTestRule, activity: MainActivity, name: String) {
        val dir = System.getProperty("shots")?.takeIf { onJvm } ?: return
        rule.waitForIdle()
        rule.runOnUiThread {
            val v = activity.window.decorView
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(b))
            File(dir).mkdirs()
            File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
