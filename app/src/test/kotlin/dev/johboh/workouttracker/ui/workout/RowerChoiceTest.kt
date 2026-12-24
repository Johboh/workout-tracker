package dev.johboh.workouttracker.ui.workout

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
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
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.johboh.workouttracker.MainActivity
import dev.johboh.workouttracker.UiTestSetup
import dev.johboh.workouttracker.UiTestSetup.c
import dev.johboh.workouttracker.UiTestSetup.io
import dev.johboh.workouttracker.UiTestSetup.waitFor
import dev.johboh.workouttracker.data.rower.RowerClient.Status
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.rower.Pm5
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.shotDialog
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** Connecting to a Concept2 with one or several awake nearby; the machines are Robolectric's. */
@RunWith(AndroidJUnit4::class)
class RowerChoiceTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val adapter by lazy { rule.activity.getSystemService(BluetoothManager::class.java).adapter }
    private val mine by lazy { device("AA:00:00:00:00:01", "PM5 430000001") }
    private val other by lazy { device("AA:00:00:00:00:02", "PM5 430000002") }
    private var row = 0L

    private fun device(address: String, name: String): BluetoothDevice = adapter.getRemoteDevice(address).also { shadowOf(it).setName(name) }

    @Before fun start() {
        UiTestSetup.isolate(rule)
        shadowOf(rule.activity.packageManager).setSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE, true)
        shadowOf(rule.activity.application).grantPermissions(*c.rowerLink.rower.permissions)
        shadowOf(adapter).setEnabled(true)
        rule.io { c.settings.setLastRower(null) }
        row = rule.io {
            c.starter.empty("TEST Rowing")
            val ref = c.exercises.lookup().ref("Rowing (Machine)")
            c.sessions.update { SessionOps.addExerciseBlock(it, ref, listOf(SetValues(distanceKM = 2.0))) }!!.blocks[0].exercises[0].id
        }
        rule.waitFor(hasTestTag("rower_connect_$row"))
    }

    @After fun stop() {
        rule.runOnUiThread { c.rowerLink.unlink() }
        UiTestSetup.restore(rule)
    }

    /** The scan hears [d]. */
    private fun hear(d: BluetoothDevice, rssi: Int) {
        rule.runOnUiThread {
            shadowOf(adapter.bluetoothLeScanner).scanCallbacks.toList().forEach {
                it.onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, ScanResult(d, null, rssi, 0))
            }
        }
        rule.waitForIdle()
    }

    private fun later(seconds: Long) {
        rule.runOnUiThread { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds)) }
        rule.waitForIdle()
    }

    private val status get() = c.rowerLink.rower.status.value
    private fun connections(d: BluetoothDevice) = shadowOf(d).bluetoothGatts.size
    private fun scanning() = shadowOf(adapter.bluetoothLeScanner).scanCallbacks.isNotEmpty()
    private fun asked() = rule.onAllNodesWithTag("rower_choice").fetchSemanticsNodes().isNotEmpty()

    @Test fun theOnlyOneIsConnectedToWithoutAsking() {
        rule.onNodeWithTag("rower_connect_$row").performClick()
        hear(mine, -60)
        hear(device("AA:00:00:00:00:09", "Pixel Buds"), -40)
        hear(mine, -62)
        rule.waitFor(hasText("Found PM5 430000001, checking for more…"))
        later(4)
        assertEquals(Status.Connecting("PM5 430000001"), status)
        assertEquals(1, connections(mine))
        assertTrue(!asked() && !scanning())
    }

    @Test fun ofTwoTheUserPicks() {
        rule.onNodeWithTag("rower_connect_$row").performClick()
        hear(other, -85)
        hear(mine, -55)
        later(4)
        rule.waitFor(hasTestTag("rower_choice"))
        assertEquals("the strongest first", listOf(mine.address, other.address), (status as Status.Choosing).monitors.map { it.address })
        rule.onNodeWithTag("rower_pick_${mine.address}").assertTextContains("Strong signal")
        rule.onNodeWithTag("rower_pick_${other.address}").assertTextContains("Weak signal")
        shotDialog(rule, "rower_choice")
        assertEquals("none before the pick", 0, connections(mine) + connections(other))

        // A third wakes up while the list is open.
        val third = device("AA:00:00:00:00:03", "PM5 430000003")
        hear(third, -50)
        rule.waitFor(hasText("3 are awake nearby", substring = true))
        assertEquals(listOf(mine.address, other.address, third.address), (status as Status.Choosing).monitors.map { it.address })

        rule.onNodeWithTag("rower_pick_${other.address}").performClick()
        rule.waitUntil(5_000) { !asked() }
        assertEquals(Status.Connecting("PM5 430000002"), status)
        assertEquals(listOf(0, 1, 0), listOf(mine, other, third).map(::connections))
        assertTrue(!scanning())
    }

    @Test fun theOneUsedLastIsFirstAndMarked() {
        // Connected to, all the way: it has the rowing service.
        fun connected(d: BluetoothDevice) = rule.runOnUiThread {
            shadowOf(shadowOf(d).bluetoothGatts.last()).addDiscoverableService(BluetoothGattService(UUID.fromString(Pm5.ROWING_SERVICE), BluetoothGattService.SERVICE_TYPE_PRIMARY))
            shadowOf(d).simulateGattConnectionChange(BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
        }
        fun search() {
            rule.onNodeWithTag("rower_connect_$row").performClick()
            hear(mine, -80)
            hear(other, -50)
            later(4)
            rule.waitFor(hasTestTag("rower_choice"))
        }
        fun order() = (status as Status.Choosing).monitors.map { it.address }

        search()
        assertEquals("none used yet: the strongest first", listOf(other.address, mine.address), order())
        assertTrue(rule.onAllNodesWithText("Last used", substring = true).fetchSemanticsNodes().isEmpty())
        rule.onNodeWithTag("rower_pick_${mine.address}").performClick()
        connected(mine)
        rule.waitFor(hasTestTag("rower_live_$row"))
        assertEquals("PM5 430000001", rule.io { c.settings.lastRower.first { it != null } }!!.name)
        rule.onNodeWithTag("rower_disconnect_$row").performClick()
        rule.waitFor(hasTestTag("rower_connect_$row"))

        search()
        assertEquals(listOf(mine.address, other.address), order())
        rule.onNodeWithTag("rower_pick_${mine.address}").assertTextContains("Last used · Good signal")
        rule.onNodeWithTag("rower_pick_${other.address}").assertTextContains("Strong signal")
        shotDialog(rule, "rower_choice_last")
        assertEquals("still asked, not taken by itself", 0, connections(other))
        // Another one this time: that is the last one from now on.
        rule.onNodeWithTag("rower_pick_${other.address}").performClick()
        connected(other)
        rule.io { c.settings.lastRower.first { it?.address == other.address } }
    }

    @Test fun cancelLetsGoOfAll() {
        rule.onNodeWithTag("rower_connect_$row").performClick()
        hear(mine, -60)
        hear(other, -60)
        later(4)
        rule.waitFor(hasTestTag("rower_choice"))
        rule.onNodeWithTag("rower_choice_cancel").performClick()
        rule.waitFor(hasTestTag("rower_connect_$row"))
        assertEquals(Status.Off, status)
        assertTrue(!asked() && !scanning())
        assertEquals(0, connections(mine) + connections(other))
    }

    /** Never answers: each try ends, until the app gives up. */
    private fun cannotConnect(d: BluetoothDevice) {
        val before = connections(d)
        repeat(3) { i ->
            assertEquals(before + i, connections(d))
            rule.runOnUiThread { shadowOf(d).simulateGattConnectionChange(133, BluetoothProfile.STATE_DISCONNECTED) }
            later(4)
        }
        rule.waitFor(hasText("Could not connect to", substring = true))
        assertEquals("three tries", before + 2, connections(d))
    }

    @Test fun afterAFailedConnectionItGoesBackToTheSameOne() {
        rule.onNodeWithTag("rower_connect_$row").performClick()
        hear(mine, -60)
        hear(other, -50)
        later(4)
        rule.waitFor(hasTestTag("rower_choice"))
        rule.onNodeWithTag("rower_pick_${mine.address}").performClick()
        cannotConnect(mine)

        rule.onNodeWithTag("rower_retry_$row").performClick()
        hear(other, -50)
        hear(mine, -60)
        assertEquals("at once, without asking", Status.Connecting("PM5 430000001"), status)
        assertEquals(0, connections(other))

        // Again, and only the neighbour's is awake: not taken by itself.
        cannotConnect(mine)
        rule.onNodeWithTag("rower_retry_$row").performClick()
        hear(other, -50)
        later(4)
        rule.waitFor(hasText("was not found", substring = true))
        assertEquals(0, connections(other))
    }

    @Test fun noneIsSaidAfterAWhile() {
        rule.onNodeWithTag("rower_connect_$row").performClick()
        later(21)
        rule.waitFor(hasText("No PM5 found", substring = true))
        rule.onNodeWithText("Close").performClick()
        rule.waitFor(hasTestTag("rower_connect_$row"))
    }
}
