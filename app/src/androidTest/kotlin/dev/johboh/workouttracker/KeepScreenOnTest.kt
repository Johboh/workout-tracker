package dev.johboh.workouttracker

import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.hasTestTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.session.SessionOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A running EMOM keeps the screen on; paused, it lets it go. Asked of the window manager, so it
 * checks what the system does, not just the view's flag. Offline throughout.
 */
@RunWith(AndroidJUnit4::class)
class KeepScreenOnTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val i = InstrumentationRegistry.getInstrumentation()
    private val c get() = i.targetContext.container

    @Before fun isolate() = runBlocking {
        // Granted, so the permission prompt does not cover the workout.
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            i.uiAutomation.grantRuntimePermission(i.targetContext.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        }
        c.settings.setServerUrl(TemplateEditorTest.OFFLINE_URL)
        c.syncEngine.run()
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
    }

    @After fun restore() = runBlocking {
        c.sessions.discard()
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        c.settings.setServerUrl(TestServer.url)
        Unit
    }

    /** Whether the app's activity window asks to keep the screen on. */
    private fun screenHeldOn(): Boolean {
        val pfd = i.uiAutomation.executeShellCommand("dumpsys window windows")
        val out = ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().readText()
        val pkg = i.targetContext.packageName
        // Each window's section starts with "Window #n Window{… package/activity}".
        return out.split(Regex("\\n\\s*Window #"))
            .filter { it.lineSequence().first().contains("$pkg/") }
            .any { it.contains("KEEP_SCREEN_ON") }
    }

    /** Through the rule, so the screen recomposes while it waits (a plain sleep would hold it still). */
    private fun waitUntil(what: String, check: () -> Boolean) {
        try {
            rule.waitUntil(10_000, check)
        } catch (e: Throwable) {
            throw AssertionError(what, e)
        }
    }

    @Test fun aRunningEmomKeepsTheScreenOn() = runBlocking {
        c.starter.empty("TEST Keep screen on")
        c.sessions.update {
            SessionOps.addRoundBlock(it, BlockType.Emom, listOf(ExerciseRef("Kettlebell Swing", ExerciseKind.WeightReps.fields)), rounds = 10)
        }
        val block = c.sessions.current()!!.blocks.single().id
        rule.waitUntil(20_000) { rule.onAllNodes(hasTestTag("emom_title_$block")).fetchSemanticsNodes().isNotEmpty() }
        waitUntil("not held on before the EMOM starts") { !screenHeldOn() }
        c.sessions.update { SessionOps.startEmom(it, block, c.clock.now()) }
        waitUntil("held on while the EMOM runs") { screenHeldOn() }
        c.sessions.update { SessionOps.pauseEmom(it, block, c.clock.now()) }
        waitUntil("let go while paused") { !screenHeldOn() }
    }
}
