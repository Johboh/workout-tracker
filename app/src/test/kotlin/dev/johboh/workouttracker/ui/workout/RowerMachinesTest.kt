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
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.johboh.workouttracker.MainActivity
import dev.johboh.workouttracker.UiTestSetup
import dev.johboh.workouttracker.UiTestSetup.c
import dev.johboh.workouttracker.UiTestSetup.io
import dev.johboh.workouttracker.UiTestSetup.shot
import dev.johboh.workouttracker.UiTestSetup.waitFor
import dev.johboh.workouttracker.data.rower.RowerClient.Status
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.SExercise
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.rower.Pm5
import dev.johboh.workouttracker.domain.rower.Pm5.State
import dev.johboh.workouttracker.domain.session.SessionOps
import java.time.Duration
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** A bike and a Ski Erg next to the rower: each has a monitor of its own, and its own words. */
@RunWith(AndroidJUnit4::class)
class RowerMachinesTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val adapter by lazy { rule.activity.getSystemService(BluetoothManager::class.java).adapter }
    private val rower by lazy { device("AA:00:00:00:00:01", "PM5 430000001") }
    private val bike by lazy { device("AA:00:00:00:00:02", "PM5 430000002") }

    private fun device(address: String, name: String): BluetoothDevice = adapter.getRemoteDevice(address).also { shadowOf(it).setName(name) }

    @Before fun start() {
        UiTestSetup.isolate(rule)
        shadowOf(rule.activity.packageManager).setSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE, true)
        shadowOf(rule.activity.application).grantPermissions(*c.rowerLink.rower.permissions)
        shadowOf(adapter).setEnabled(true)
        rule.io { c.settings.setLastRower(null) }
    }

    @After fun stop() {
        rule.runOnUiThread { c.rowerLink.unlink() }
        UiTestSetup.restore(rule)
    }

    private val bikeFields = listOf(Field.DistanceKM, Field.Rpm, Field.Calories, Field.HeartRate, Field.Time)

    private fun workout(vararg names: String): List<SExercise> = rule.io {
        c.starter.empty("TEST Machines")
        for (name in names) {
            val fields = if ("Bike" in name) bikeFields else bikeFields + Field.TimePer500
            c.sessions.update { SessionOps.addExerciseBlock(it, ExerciseRef(name, fields), listOf(SetValues(distanceKM = 2.0))) }
        }
        c.sessions.current()!!.blocks.map { it.exercises[0] }
    }

    private fun later(seconds: Long) {
        rule.runOnUiThread { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds)) }
        rule.waitForIdle()
    }

    private fun hear(vararg devices: BluetoothDevice) = rule.runOnUiThread {
        shadowOf(adapter.bluetoothLeScanner).scanCallbacks.toList().forEach { s ->
            devices.forEach { s.onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, ScanResult(it, null, -60, 0)) }
        }
    }

    private fun answer(d: BluetoothDevice) = rule.runOnUiThread {
        shadowOf(shadowOf(d).bluetoothGatts.last())
            .addDiscoverableService(BluetoothGattService(UUID.fromString(Pm5.ROWING_SERVICE), BluetoothGattService.SERVICE_TYPE_PRIMARY))
        shadowOf(d).simulateGattConnectionChange(BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
    }

    private fun le(v: Int, n: Int) = ByteArray(n) { (v shr (8 * it)).toByte() }

    private fun says(d: BluetoothDevice, uuid: String, value: ByteArray) {
        rule.runOnUiThread {
            val g = shadowOf(d).bluetoothGatts.last()
            shadowOf(g).gattCallback.onCharacteristicChanged(g, BluetoothGattCharacteristic(UUID.fromString(uuid), 0, 0), value)
        }
        rule.waitForIdle()
    }

    private fun rides(sec: Int, m: Int, state: Int) {
        val on = state == State.ROW
        says(bike, Pm5.GENERAL_STATUS, le(sec * 100, 3) + le(m * 10, 3) + byteArrayOf(0, 0, state.toByte(), if (on) 1 else 0, 0) + ByteArray(8))
        // 8.0 m a second: 2:05 per 1000 m.
        says(bike, Pm5.ADDITIONAL_STATUS, le(sec * 100, 3) + le(8_000, 2) + byteArrayOf(if (on) 85 else 0, 0) + le(6_250, 2) + le(6_250, 2) + ByteArray(5) + byteArrayOf(192.toByte()))
    }

    @Test fun aBikeErgHasTheButtonAndItsOwnWords() {
        val (ex) = workout("Bike Erg")
        rule.waitFor(hasTestTag("rower_connect_${ex.id}"))
        rule.onNodeWithTag("rower_connect_${ex.id}").performClick()
        hear(bike)
        later(4)
        answer(bike)
        rule.waitFor(hasTestTag("rower_live_${ex.id}"))
        rides(0, 0, State.WAIT_TO_BEGIN)
        rule.onNodeWithTag("rower_line_${ex.id}").assertTextContains("ready, start cycling", substring = true)
        rides(100, 800, State.ROW)
        rule.onNodeWithTag("rower_line_${ex.id}").assertTextContains("800 m · 1:40 · 2:05 /1000m · 85 rpm", substring = true)
        shot(rule, rule.activity, "bike_live")
        rides(250, 2000, State.WORKOUT_END)
        later(4)
        rule.waitUntil(10_000) { rule.io { c.sessions.current() }!!.blocks[0].exercises[0].sets[0].done }
        val v = rule.io { c.sessions.current() }!!.blocks[0].exercises[0].sets[0].values
        assertEquals(2.0, v.distanceKM)
        assertEquals(250, v.timeSec)
        assertEquals(85.0, v.rpm)
        assertNull(v.timePer500)
    }

    @Test fun aSkiErgNextToTheRowerIsAnotherMonitor() {
        val (row, ski, row2) = workout("Rowing (Machine)", "Ski Erg", "Rowing (Machine)")
        rule.waitFor(hasTestTag("rower_connect_${row.id}"))
        rule.onNodeWithTag("rower_connect_${row.id}").performClick()
        hear(rower)
        later(4)
        answer(rower)
        rule.waitFor(hasTestTag("rower_live_${row.id}"))
        val list = hasTestTag("workout_list")
        rule.onNode(list).performScrollToNode(hasTestTag("rower_connect_${ski.id}"))
        shot(rule, rule.activity, "rower_and_ski")
        rule.onNodeWithTag("rower_connect_${ski.id}").performClick()
        assertEquals("the rower is let go, to look for the other", Status.Scanning(), c.rowerLink.rower.status.value)
        hear(rower, bike)
        later(4)
        rule.waitFor(hasText("Which Ski Erg?"))
        rule.onNodeWithTag("rower_pick_${bike.address}").performClick()
        answer(bike)
        rule.waitFor(hasTestTag("rower_live_${ski.id}"))
        rule.onNodeWithTag("rower_line_${ski.id}").assertTextContains("ready, start skiing", substring = true)
        rule.onNode(list).performScrollToNode(hasTestTag("rower_connect_${row2.id}"))
    }

    @Test fun theSameKindOfMachineMovesAlong() {
        val (one, two) = workout("Bike Erg", "Bike Erg")
        rule.waitFor(hasTestTag("rower_connect_${one.id}"))
        rule.onNodeWithTag("rower_connect_${one.id}").performClick()
        hear(bike)
        later(4)
        answer(bike)
        rule.waitFor(hasTestTag("rower_live_${one.id}"))
        rule.onNode(hasTestTag("workout_list")).performScrollToNode(hasTestTag("rower_here_${two.id}"))
        rule.onNodeWithTag("rower_here_${two.id}").assertTextContains("Use the Bike Erg here").performClick()
        rule.waitFor(hasTestTag("rower_live_${two.id}"))
        assertEquals("still the same connection", 1, shadowOf(bike).bluetoothGatts.size)
    }

    /** What a rower sends about 5000 m in 21:11.96, all the way to its end. */
    private fun rowed() {
        says(rower, 0, 0, State.WAIT_TO_BEGIN)
        for (sec in listOf(1, 600, 1_271)) says(rower, sec * 100, sec * 39, State.ROW)
        says(rower, TIME, 50_000, State.WORKOUT_END)
    }

    private fun says(d: BluetoothDevice, cs: Int, dm: Int, state: Int) {
        val on = state == State.ROW
        says(d, Pm5.GENERAL_STATUS, le(cs, 3) + le(dm, 3) + byteArrayOf(0, 0, state.toByte(), if (on) 1 else 0, 0) + ByteArray(8))
        says(d, Pm5.ADDITIONAL_STATUS, le(cs, 3) + le(3_930, 2) + byteArrayOf(31, 0) + le(12_720, 2) + le(12_720, 2) + ByteArray(5))
        says(d, Pm5.ADDITIONAL_STATUS_2, le(cs, 3) + byteArrayOf(0) + le(170, 2) + le(315, 2) + ByteArray(12))
    }

    /** Its summary: the time in tenths, here rounded up to 21:12.0. */
    private fun sumsUp(rate: Int = 30) {
        says(rower, Pm5.SUMMARY, le(0, 4) + le(127_200, 3) + le(50_000, 3) + byteArrayOf(rate.toByte(), 0, 0, 0, 0, 120, 0, 0) + le(1_272, 2))
        says(rower, Pm5.SUMMARY_2, le(0, 4) + byteArrayOf(0) + le(0, 2) + byteArrayOf(0) + le(315, 2) + le(170, 2) + ByteArray(7))
    }

    private fun sets() = rule.io { c.sessions.current() }!!.blocks[0].exercises[0].sets

    private fun connectRower() {
        val (ex) = workout("Rowing (Machine)")
        rule.waitFor(hasTestTag("rower_connect_${ex.id}"))
        rule.onNodeWithTag("rower_connect_${ex.id}").performClick()
        hear(rower)
        later(4)
        answer(rower)
        rule.waitFor(hasTestTag("rower_live_${ex.id}"))
    }

    @Test fun aRowIsFilledInOnce_alsoWhenItsSummaryRoundsTheTimeUp() {
        connectRower()
        rowed()
        sumsUp()
        rule.waitUntil(10_000) { sets()[0].done }
        // The monitor goes on showing it, by its own clock, and sums it up again a minute later.
        repeat(3) { says(rower, TIME, 50_000, State.WORKOUT_END); later(2) }
        repeat(3) { says(rower, TIME, 50_000, State.LOGGED); later(2) }
        later(60)
        sumsUp()
        repeat(3) { says(rower, TIME, 50_000, State.LOGGED); later(2) }
        assertEquals("one row, one set", 1, sets().size)
        assertEquals(30.0, sets()[0].values.rpm)
        assertEquals(1_272, sets()[0].values.timeSec)
        // It gets ready for the next one, and still shows the last.
        says(rower, TIME, 50_000, State.REARM)
        repeat(3) { says(rower, TIME, 50_000, State.LOGGED); later(2) }
        assertEquals("still that row", 1, sets().size)
    }

    @Test fun rowingTheSameAgainIsAnotherSet() {
        connectRower()
        rule.io { c.diagnosticsLog.setOn(true) }
        rowed()
        sumsUp()
        rule.waitUntil(10_000) { sets()[0].done }
        later(5)
        val log = rule.io {
            val file = c.logExport.file()!!
            c.diagnosticsLog.setOn(false)
            java.util.zip.ZipInputStream(file.inputStream()).use { it.nextEntry; it.readBytes().decodeToString() }
        }
        // Enough to play it again: the summary as it came, what the app made of it, and the set.
        for (line in listOf("rower    0039 00000000e0f00150c3001e", "rower    Finished: 5000.0 m, 1272.00 s", "set 1 (#", "→ 21:12")) assertTrue("$line in:\n$log", line in log)
        rowed()
        sumsUp(rate = 28)
        rule.waitUntil(10_000) { sets().size == 2 }
        repeat(3) { says(rower, TIME, 50_000, State.LOGGED); later(2) }
        assertEquals(listOf(30.0, 28.0), sets().map { it.values.rpm })
    }

    private companion object {
        /** 21:11.96, in hundredths. */
        const val TIME = 127_196
    }
}
