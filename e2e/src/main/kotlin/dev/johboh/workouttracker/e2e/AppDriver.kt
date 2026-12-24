package dev.johboh.workouttracker.e2e

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.regex.Pattern

/** Starts, stops and inspects the debug app from outside its process. */
class AppDriver {
    val device: UiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    fun launch() {
        device.pressHome()
        device.executeShellCommand("am start -W -n $PACKAGE/$ACTIVITY")
        check(device.wait(Until.hasObject(By.pkg(PACKAGE).depth(0)), TIMEOUT)) { "app did not start" }
    }

    /** Kills the process the way the system or the user's "force stop" does. */
    fun forceStop() {
        device.executeShellCommand("am force-stop $PACKAGE")
    }

    /**
     * Kills the process in the background, as the system does to free memory. The system spares it
     * while a job runs: with the widget on the home screen, its redraw takes some 20 seconds.
     */
    fun killInBackground() {
        device.pressHome()
        device.waitForIdle()
        val until = System.currentTimeMillis() + 60_000
        do {
            device.executeShellCommand("am kill $PACKAGE")
            Thread.sleep(1000)
            if (device.executeShellCommand("pidof $PACKAGE").isBlank()) return
        } while (System.currentTimeMillis() < until)
        error("the process is still alive")
    }

    fun grant(permission: String) {
        device.executeShellCommand("pm grant $PACKAGE $permission")
    }

    fun waitForText(text: String, timeout: Long = TIMEOUT): UiObject2 =
        device.wait(Until.findObject(By.text(text)), timeout) ?: error("'$text' not shown within $timeout ms")

    /** A view by its Compose test tag. */
    fun tag(tag: String, timeout: Long = TIMEOUT): UiObject2 =
        device.wait(Until.findObject(By.res(tag)), timeout) ?: error("'$tag' not shown within $timeout ms")

    /** Views whose test tag matches [regex], in screen order. */
    fun tags(regex: String, timeout: Long = TIMEOUT): List<UiObject2> {
        val sel: BySelector = By.res(Pattern.compile(regex))
        device.wait(Until.hasObject(sel), timeout)
        return device.findObjects(sel).sortedBy { it.visibleBounds.top }
    }

    fun has(tag: String, timeout: Long = 1000): Boolean = device.wait(Until.hasObject(By.res(tag)), timeout)

    fun click(tag: String) = fresh { tag(tag).click() }

    fun clickText(text: String) = fresh { waitForText(text).click() }

    /** Clicks the topmost view whose test tag matches [regex]. */
    fun clickFirst(regex: String) = fresh { tags(regex).first().click() }

    /** The text of the topmost view whose test tag matches [regex], and of everything inside it. */
    fun textOf(regex: String): String = fresh { text(tags(regex).first()) }

    /**
     * Finds and uses a view again when the app redrew it in between. A stale view throws before
     * anything is done with it, so nothing is clicked twice.
     */
    fun <T> fresh(use: () -> T): T {
        repeat(4) {
            try {
                return use()
            } catch (e: StaleObjectException) {
                Thread.sleep(100)
            }
        }
        return use()
    }

    /** Clicks [tag] once it stands still: the keyboard sliding in moves what is above it. */
    fun clickWhenStill(tag: String) {
        val until = System.currentTimeMillis() + TIMEOUT
        var last = tag(tag).visibleBounds
        while (System.currentTimeMillis() < until) {
            Thread.sleep(400)
            val now = tag(tag).visibleBounds
            if (now == last) break
            last = now
        }
        click(tag)
    }

    /** Scrolls the screen down until [tag] is on it (UiAutomator sees only what is shown). */
    fun scrollTo(tag: String, maxSwipes: Int = 8): UiObject2 {
        repeat(maxSwipes) {
            if (has(tag, 500)) return tag(tag)
            val x = device.displayWidth / 2
            device.swipe(x, device.displayHeight * 3 / 4, x, device.displayHeight / 3, 20)
        }
        return tag(tag)
    }

    /** The text of a view and everything inside it. */
    fun text(o: UiObject2): String = buildString {
        o.text?.let(::append)
        o.contentDescription?.let { append(' ').append(it) }
        o.children.forEach { append(' ').append(text(it)) }
    }.trim()

    companion object {
        const val PACKAGE = "dev.johboh.workouttracker.debug"
        const val ACTIVITY = "dev.johboh.workouttracker.MainActivity"
        const val TIMEOUT = 10_000L
    }
}
