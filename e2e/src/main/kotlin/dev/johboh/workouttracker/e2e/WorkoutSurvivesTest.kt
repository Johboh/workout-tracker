package dev.johboh.workouttracker.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The active workout survives anything: values, ticks, rounds and the rest timer come back exactly
 * after a force stop and after the system kills the process in the background. Needs the exercise
 * library: the test syncs it first (read-only requests).
 */
@RunWith(AndroidJUnit4::class)
class WorkoutSurvivesTest {
    private val app = AppDriver()

    @Before fun setUp() {
        app.grant("android.permission.POST_NOTIFICATIONS")
        app.forceStop() // closes a dialog a failed test left open
        app.launch()
        discardIfRunning()
        ensureLibrary()
    }

    @After fun tearDown() {
        app.forceStop()
        app.launch()
        discardIfRunning()
    }

    private fun discardIfRunning() {
        if (!app.has("workout_title", 3000)) return
        app.click("workout_menu")
        // Menus and dialogs are separate windows without the resource ids: find them by text.
        app.clickText("Discard workout")
        app.clickText("Discard")
        app.tag("start_menu")
    }

    /** Home's Start menu → Empty workout. */
    private fun startEmpty() {
        app.click("start_menu")
        app.clickText("Empty workout")
    }

    private fun ensureLibrary() {
        app.click("open_settings")
        app.fresh { app.scrollTo("settings_server").click() }
        app.scrollTo("exercise_count")
        if (app.textOf("exercise_count").startsWith("0 ")) {
            app.click("sync_now")
            val until = System.currentTimeMillis() + 60_000
            while (app.textOf("exercise_count").startsWith("0 ") && System.currentTimeMillis() < until) Thread.sleep(500)
            check(!app.textOf("exercise_count").startsWith("0 ")) { "the library did not sync" }
        }
        app.device.pressBack()
        app.tag("settings_server")
        app.device.pressBack()
        app.tag("start_menu")
    }

    private fun pick(vararg names: String) {
        for (n in names) {
            app.click("picker_search")
            app.fresh { app.tag("picker_search").text = n }
            app.click("pick_$n")
        }
        app.clickWhenStill("picker_confirm")
        // Done before: the app offers last time's sets. These tests want known values.
        if (app.device.wait(Until.hasObject(By.text("Start from last time?")), 3000)) app.clickText("Start empty")
    }

    /** Down until [tag] shows (the list ends with "Muscles worked so far", below the circuit). */
    private fun scrollDownTo(list: androidx.test.uiautomator.UiObject2, tag: String) {
        val pattern = java.util.regex.Pattern.compile(tag)
        repeat(20) {
            if (app.device.hasObject(By.res(pattern))) return
            if (!list.scroll(Direction.DOWN, 0.5f)) return
        }
    }

    private data class Snapshot(val cells: List<String>, val ticks: List<Boolean>, val rounds: Int, val rest: Boolean)

    /** What the screen shows: the top of the list, then the bottom (where the circuit is). */
    private fun snapshot(): Snapshot {
        app.tag("workout_title")
        val list = app.tag("workout_list")
        while (list.scroll(Direction.UP, 1f)) Unit
        val cells = app.fresh { app.tags("cell_[0-9]+_[a-zA-Z0-9]+").map(app::text) }
        val ticks = app.fresh { app.tags("tick_[0-9]+").map { it.isChecked } }
        scrollDownTo(list, "add_round_[0-9]+")
        val rounds = app.tags("round_[0-9]+_[0-9]+").size
        return Snapshot(cells, ticks, rounds, app.has("rest_bar"))
    }

    @Test fun theWorkoutComesBackAfterForceStopAndKill() {
        startEmpty()
        app.tag("workout_title")

        // An exercise: type 72.5 kg × 8 into the first set and tick it.
        app.click("add_exercise")
        pick("Bench Press")
        app.clickFirst("cell_[0-9]+_weight")
        app.click("pad_clear")
        listOf("pad_7", "pad_2", "pad_dot", "pad_5").forEach(app::click)
        app.click("pad_next")
        app.click("pad_clear")
        app.click("pad_8")
        app.click("pad_done")
        app.clickFirst("tick_[0-9]+")
        app.tag("rest_bar")

        // A circuit with a round added: 3 rounds become 4.
        app.click("add_circuit")
        pick("Bench Press")
        val list = app.tag("workout_list")
        scrollDownTo(list, "add_round_[0-9]+")
        app.clickFirst("add_round_[0-9]+")
        app.device.wait(Until.hasObject(By.res(java.util.regex.Pattern.compile("round_[0-9]+_3"))), 5000)

        val before = snapshot()
        assertTrue(before.cells.first(), before.cells.first().contains("72.5"))
        assertTrue(before.ticks.first())
        assertEquals(4, before.rounds)
        assertTrue(before.rest)

        app.forceStop()
        app.launch()
        assertEquals(before, snapshot())

        app.killInBackground()
        app.launch()
        assertEquals(before, snapshot())
    }

    /** An EMOM of 2 exercises runs 1 2 1 2 for 10 minutes, and a pause survives the process dying. */
    @Test fun aPausedEmomStaysPausedAfterAKill() {
        startEmpty()
        app.tag("workout_title")
        app.click("add_emom")
        pick("Bench Press", "Plank")
        // The EMOM sheet: every 1:00, 10 minutes.
        app.waitForText("New EMOM")
        app.clickText("Add")
        val title = app.textOf("emom_title_[0-9]+")
        assertTrue(title, title.endsWith("· 10 min"))
        app.clickFirst("emom_start_[0-9]+")
        app.tags("emom_pause_[0-9]+").first()
        // The seconds to get ready (Settings) come before the first minute.
        val until = System.currentTimeMillis() + 30_000
        while (!app.textOf("emom_now_[0-9]+").startsWith("Minute 1/10") && System.currentTimeMillis() < until) Thread.sleep(250)
        Thread.sleep(2_000)
        app.clickFirst("emom_pause_[0-9]+")
        app.tags("emom_resume_[0-9]+").first()
        val now = app.textOf("emom_now_[0-9]+")
        assertTrue(now, now.startsWith("Paused · Minute 1/10 · Bench Press"))
        val clock = app.textOf("emom_clock_[0-9]+")
        Thread.sleep(2_000)
        assertEquals("the clock stands still while paused", clock, app.textOf("emom_clock_[0-9]+"))

        app.killInBackground()
        app.launch()
        assertEquals(now, app.textOf("emom_now_[0-9]+"))
        assertEquals(clock, app.textOf("emom_clock_[0-9]+"))

        app.clickFirst("emom_resume_[0-9]+")
        app.tags("emom_pause_[0-9]+").first()
        val running = app.textOf("emom_now_[0-9]+")
        assertTrue(running, running.startsWith("Minute 1/10"))
    }

    @Test fun backDoesNotLeaveTheWorkout() {
        startEmpty()
        app.tag("workout_title")
        app.device.pressBack()
        app.waitForText("Finish or discard the workout to leave")
        assertTrue(app.has("workout_title"))
    }

    @Test fun theNotificationOpensTheWorkout() {
        startEmpty()
        app.tag("workout_title")
        app.device.pressHome()
        app.device.openNotification()
        // The shade's own: the widget on the home screen behind it says the same.
        val sel = By.pkg("com.android.systemui").text("Workout in progress")
        checkNotNull(app.device.wait(Until.findObject(sel), AppDriver.TIMEOUT)) { "no notification" }.click()
        app.tag("workout_title")
    }
}
