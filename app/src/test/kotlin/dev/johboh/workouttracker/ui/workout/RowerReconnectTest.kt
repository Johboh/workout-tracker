package dev.johboh.workouttracker.ui.workout

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.pm.PackageManager
import android.os.Looper
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.johboh.workouttracker.MainActivity
import dev.johboh.workouttracker.UiTestSetup
import dev.johboh.workouttracker.UiTestSetup.c
import dev.johboh.workouttracker.UiTestSetup.io
import dev.johboh.workouttracker.UiTestSetup.shot
import dev.johboh.workouttracker.UiTestSetup.waitFor
import dev.johboh.workouttracker.data.rower.RowerClient.Status
import dev.johboh.workouttracker.data.rower.RowerService
import dev.johboh.workouttracker.domain.model.SExercise
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.rower.Pm5
import dev.johboh.workouttracker.domain.rower.Pm5.State
import dev.johboh.workouttracker.domain.session.SessionOps
import java.time.Duration
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** The connection to a Concept2 is lost while rowing, or the piece was rowed before connecting. */
@RunWith(AndroidJUnit4::class)
class RowerReconnectTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val adapter by lazy { rule.activity.getSystemService(BluetoothManager::class.java).adapter }
    private val monitor: BluetoothDevice by lazy { adapter.getRemoteDevice("AA:00:00:00:00:01").also { shadowOf(it).setName("PM5 430000001") } }
    private var row = 0L

    @Before fun start() {
        UiTestSetup.isolate(rule)
        shadowOf(rule.activity.packageManager).setSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE, true)
        shadowOf(rule.activity.application).grantPermissions(*c.rowerLink.rower.permissions)
        shadowOf(adapter).setEnabled(true)
        row = rule.io {
            c.starter.empty("TEST Rowing")
            val ref = c.exercises.lookup().ref("Rowing (Machine)")
            c.sessions.update { SessionOps.addExerciseBlock(it, ref, listOf(SetValues(distanceKM = 5.0), SetValues(distanceKM = 2.0))) }!!.blocks[0].exercises[0].id
        }
        rule.waitFor(hasTestTag("rower_connect_$row"))
    }

    @After fun stop() {
        rule.runOnUiThread { c.rowerLink.unlink() }
        UiTestSetup.restore(rule)
    }

    private val status get() = c.rowerLink.rower.status.value
    private val gatts get() = shadowOf(monitor).bluetoothGatts
    private fun exercise(): SExercise = rule.io { c.sessions.current() }!!.blocks[0].exercises[0]
    private fun done() = exercise().sets.count { it.done }

    private fun later(seconds: Long) {
        rule.runOnUiThread { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds)) }
        rule.waitForIdle()
    }

    /** The monitor answers the last try to connect. */
    private fun answer() = rule.runOnUiThread {
        shadowOf(gatts.last()).addDiscoverableService(BluetoothGattService(UUID.fromString(Pm5.ROWING_SERVICE), BluetoothGattService.SERVICE_TYPE_PRIMARY))
        shadowOf(monitor).simulateGattConnectionChange(BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
    }

    private fun connect() {
        rule.onNodeWithTag("rower_connect_$row").performClick()
        rule.runOnUiThread {
            shadowOf(adapter.bluetoothLeScanner).scanCallbacks.toList().forEach {
                it.onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, ScanResult(monitor, null, -60, 0))
            }
        }
        later(4)
        answer()
        rule.waitFor(hasTestTag("rower_live_$row"))
    }

    private fun lose() {
        rule.runOnUiThread { shadowOf(monitor).simulateGattConnectionChange(8, BluetoothProfile.STATE_DISCONNECTED) }
        rule.waitFor(hasTestTag("rower_reconnecting_$row"))
    }

    private fun back() {
        val before = gatts.size
        later(2)
        assertEquals("tried again by itself", before + 1, gatts.size)
        answer()
        rule.waitFor(hasTestTag("rower_live_$row"))
    }

    private fun le(v: Int, n: Int) = ByteArray(n) { (v shr (8 * it)).toByte() }

    private fun says(uuid: String, value: ByteArray) {
        rule.runOnUiThread {
            val g = gatts.last()
            shadowOf(g).gattCallback.onCharacteristicChanged(g, BluetoothGattCharacteristic(UUID.fromString(uuid), 0, 0), value)
        }
        rule.waitForIdle()
    }

    private fun shows(sec: Int, m: Int, state: Int) {
        says(Pm5.GENERAL_STATUS, le(sec * 100, 3) + le(m * 10, 3) + byteArrayOf(0, 0, state.toByte(), if (state == State.ROW) 1 else 0, 0) + ByteArray(8))
        says(Pm5.ADDITIONAL_STATUS, le(sec * 100, 3) + le(4000, 2) + byteArrayOf(if (state == State.ROW) 26 else 0, 0) + le(12_000, 2) + le(12_010, 2) + ByteArray(6))
        says(Pm5.ADDITIONAL_STATUS_2, le(sec * 100, 3) + byteArrayOf(0) + le(180, 2) + le(sec / 4, 2) + ByteArray(12))
    }

    @Test fun finishedWhileTheConnectionWasLostFillsTheSet() {
        connect()
        shows(0, 0, State.WAIT_TO_BEGIN)
        shows(60, 250, State.ROW)
        lose()
        rule.waitFor(hasText("Keep going", substring = true))
        shot(rule, rule.activity, "rower_reconnecting")
        back()
        shows(1200, 5000, State.LOGGED)
        later(4)
        rule.waitUntil(10_000) { done() == 1 }
        val v = exercise().sets[0].values
        assertEquals(5.0, v.distanceKM)
        assertEquals(1200, v.timeSec)
        assertEquals(120.0, v.timePer500)
        assertEquals(300.0, v.calories)
        assertEquals("from before it was lost", 26.0, v.rpm)

        // The same result, still on the monitor after another loss: not a second set.
        lose()
        back()
        shows(1200, 5000, State.LOGGED)
        later(4)
        assertEquals(1, done())
        assertFalse(c.rowerLink.rower.found.value)
    }

    @Test fun lostAndBackWhileStillRowing() {
        connect()
        shows(60, 250, State.ROW)
        lose()
        back()
        shows(90, 380, State.ROW)
        later(4)
        assertEquals(0, done())
        shows(480, 2000, State.WORKOUT_END)
        later(4)
        rule.waitUntil(10_000) { done() == 1 }
        assertEquals(480, exercise().sets[0].values.timeSec)
    }

    @Test fun aPieceFinishedBeforeConnectingIsOffered() {
        connect()
        shows(1200, 5000, State.LOGGED)
        rule.waitFor(hasText("Did you row it now?", substring = true))
        later(10)
        assertEquals("not by itself: it may be someone else's", 0, done())
        rule.onNodeWithTag("rower_line_$row").assertTextContains("5000 m · 20:00", substring = true)
        shot(rule, rule.activity, "rower_found")
        rule.onNodeWithTag("rower_fill_$row").performClick()
        rule.waitUntil(10_000) { done() == 1 }
        val v = exercise().sets[0].values
        assertEquals(5.0, v.distanceKM)
        assertEquals(1200, v.timeSec)
        rule.waitFor(hasText("The next set fills in when the piece ends"))

        // The next one fills in by itself, as always.
        shows(0, 0, State.WAIT_TO_BEGIN)
        shows(480, 2000, State.WORKOUT_END)
        later(4)
        rule.waitUntil(10_000) { done() == 2 }
        assertEquals(2.0, exercise().sets[1].values.distanceKM)

        // Every set is in and the monitor falls asleep: let go, without a word.
        rule.runOnUiThread { shadowOf(monitor).simulateGattConnectionChange(8, BluetoothProfile.STATE_DISCONNECTED) }
        rule.waitFor(hasTestTag("rower_connect_$row"))
        assertEquals(Status.Off, status)
    }

    @Test fun theMonitorsSecondSummaryIsNotAnotherSet() {
        connect()
        shows(470, 1950, State.ROW)
        val summary = le(0, 4) + le(48_000, 3) + le(20_000, 3) + byteArrayOf(27, 0, 0, 0, 0, 120, 0, 3) + le(1_200, 2)
        says(Pm5.SUMMARY, summary)
        shows(480, 2000, State.WORKOUT_END)
        later(4)
        rule.waitUntil(10_000) { done() == 1 }
        shows(0, 0, State.WAIT_TO_BEGIN)
        says(Pm5.SUMMARY, summary)
        later(4)
        assertEquals(1, done())
    }

    @Test fun givesUpAfterAnHour() {
        connect()
        shows(60, 250, State.ROW)
        lose()
        later(2)
        rule.runOnUiThread { shadowOf(monitor).simulateGattConnectionChange(133, BluetoothProfile.STATE_DISCONNECTED) }
        later(1800)
        assertEquals(Status.Reconnecting("PM5 430000001"), status)
        val tries = gatts.size
        later(1900)
        rule.waitFor(hasText("Lost the connection to PM5 430000001"))
        assertEquals("waits, does not keep trying", tries, gatts.size)
        assertTrue(gatts.all { shadowOf(it).isClosed })
    }

    @Test fun theServiceRunsForAsLongAsTheMonitorIsWanted() {
        val app = shadowOf(rule.activity.application)
        while (app.nextStartedService != null) Unit
        connect()
        assertEquals(RowerService::class.java.name, app.nextStartedService?.component?.className)

        val service = Robolectric.buildService(RowerService::class.java).create().startCommand(0, 1).get()
        fun text() = shadowOf(service).lastForegroundNotification?.extras?.getCharSequence("android.text")?.toString()
        later(1)
        assertEquals("Connected to PM5 430000001", text())
        lose()
        later(0)
        assertEquals("Reconnecting to PM5 430000001…", text())
        assertFalse(shadowOf(service).isStoppedBySelf)
        rule.runOnUiThread { c.rowerLink.unlink() }
        later(1)
        assertTrue(shadowOf(service).isForegroundStopped && shadowOf(service).isStoppedBySelf)
    }
}
