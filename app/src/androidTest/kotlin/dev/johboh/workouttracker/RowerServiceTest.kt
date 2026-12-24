package dev.johboh.workouttracker

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.hasTestTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.johboh.workouttracker.UiTestSetup.c
import dev.johboh.workouttracker.UiTestSetup.io
import dev.johboh.workouttracker.UiTestSetup.waitFor
import dev.johboh.workouttracker.data.rower.RowerService
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionOps
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Android lets the rower's service run, also with the app in the background (there is no monitor to find). */
@RunWith(AndroidJUnit4::class)
class RowerServiceTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val i = InstrumentationRegistry.getInstrumentation()
    private val nm get() = i.targetContext.getSystemService(NotificationManager::class.java)

    @Before fun isolate() = UiTestSetup.isolate(rule)

    @After fun restore() {
        i.runOnMainSync { c.rowerLink.unlink() }
        UiTestSetup.restore(rule)
    }

    private fun running() = nm.activeNotifications.any {
        it.id == RowerService.ID && it.notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0
    }

    private fun waitUntil(what: String, check: () -> Boolean) {
        val until = System.currentTimeMillis() + 8_000
        while (!check()) {
            if (System.currentTimeMillis() > until) throw AssertionError("$what; status ${c.rowerLink.rower.status.value}")
            Thread.sleep(100)
        }
    }

    @Test fun runsInTheBackgroundUntilTheMonitorIsLetGo() {
        assumeTrue("no Bluetooth LE", i.targetContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE))
        assumeTrue("Bluetooth is off", i.targetContext.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true)
        c.rowerLink.rower.permissions.forEach { i.uiAutomation.grantRuntimePermission(i.targetContext.packageName, it) }
        val row = rule.io {
            c.starter.empty("TEST Rowing")
            val ref = c.exercises.lookup().ref("Rowing (Machine)")
            c.sessions.update { SessionOps.addExerciseBlock(it, ref, listOf(SetValues(distanceKM = 2.0))) }!!.blocks[0].exercises[0].id
        }
        rule.waitFor(hasTestTag("rower_connect_$row"))
        i.runOnMainSync { c.rowerLink.link(row) }
        waitUntil("the service runs") { running() }
        i.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        Thread.sleep(3_000)
        assertTrue("still, in the background", running())
        i.runOnMainSync { c.rowerLink.unlink() }
        waitUntil("the service is gone") { !running() }
    }
}
