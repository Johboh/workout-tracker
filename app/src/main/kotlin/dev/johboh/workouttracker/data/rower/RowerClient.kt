package dev.johboh.workouttracker.data.rower

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import androidx.core.content.ContextCompat
import dev.johboh.workouttracker.data.diagnostics.DiagnosticsLog
import dev.johboh.workouttracker.domain.rower.FirstLook
import dev.johboh.workouttracker.domain.rower.FoundMonitor
import dev.johboh.workouttracker.domain.rower.FoundMonitors
import dev.johboh.workouttracker.domain.rower.FoundMonitors.isSame
import dev.johboh.workouttracker.domain.rower.Pm5
import dev.johboh.workouttracker.domain.rower.RowerPiece
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * A Concept2 PM5 over Bluetooth Low Energy ([Pm5]): finds the monitor nearby, or has the user
 * pick when several are awake ([Status.Choosing], [choose]), subscribes to its rowing messages,
 * and keeps the piece on the erg up to date ([piece]). When the monitor
 * ends the piece (its summary arrives) the piece is sent on [finished], once, and the next
 * piece starts from nothing. Only one monitor at a time; nothing is written to it.
 *
 * A connection that is lost is taken up again by itself ([Status.Reconnecting]), and a piece that
 * ended meanwhile is read off the monitor, which shows it until a button is pressed ([FirstLook]).
 * Everything here runs on the main thread. While connected, [RowerService] keeps the app running.
 */
@SuppressLint("MissingPermission") // Every entry point checks hasPermission() first.
class RowerClient(context: Context, private val scope: CoroutineScope) {
    private val appContext = context.applicationContext

    sealed interface Status {
        data object Off : Status

        /** [found]: the first monitor found, while the scan looks if there are more. */
        data class Scanning(val found: String? = null) : Status

        /** Waits for [choose]. One alone: not the one the connection was lost to. */
        data class Choosing(val monitors: List<FoundMonitor>) : Status
        data class Connecting(val name: String) : Status
        data class Connected(val monitor: FoundMonitor) : Status

        /** The connection was lost; it is taken up again as soon as the monitor is heard. */
        data class Reconnecting(val name: String) : Status
        data class Failed(val message: String) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Off)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _piece = MutableStateFlow(RowerPiece())
    val piece: StateFlow<RowerPiece> = _piece.asStateFlow()

    private val _found = MutableStateFlow(false)
    /** [piece] was finished on the monitor before it was connected to: only the user knows whose it is. */
    val found: StateFlow<Boolean> = _found.asStateFlow()

    private val _finished = MutableSharedFlow<RowerPiece>(extraBufferCapacity = 4)
    val finished: SharedFlow<RowerPiece> = _finished.asSharedFlow()

    private val manager get() = appContext.getSystemService(BluetoothManager::class.java)
    private var gatt: BluetoothGatt? = null
    /** The scan's end, and its next step: both on the main thread, like the scan's results. */
    private var scanTimeout: Job? = null
    private var gather: Job? = null
    private var heard = emptyList<FoundMonitor>()
    /** By address: only a device from the scan itself knows its kind of address. */
    private val devices = mutableMapOf<String, BluetoothDevice>()
    /** The one picked, until it is let go: when it goes away by itself, the one to go back to. */
    private var picked: FoundMonitor? = null
    /** Tries to connect that failed in a row. */
    private var tries = 0
    private var retry: Job? = null
    /** Ends a connection that hangs before it is ready. */
    private var watchdog: Job? = null
    /** Ends the reconnecting. */
    private var giveUp: Job? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    /** Listed first when the user picks. */
    private var last: FoundMonitor? = null
    private var emitJob: Job? = null
    private var emitAt = 0L
    /** The piece so far went out already (on [finished], or taken by [take]). */
    @Volatile private var sent = false
    /** The last piece that went out: the monitor repeats its summary a minute later. */
    private var out: RowerPiece? = null
    /** Strokes were seen since [newPiece]. */
    private var rowed = false
    /** No message read yet since connecting. */
    @Volatile private var first = true
    private val pending = ArrayDeque<BluetoothGattDescriptor>()

    /** The runtime permissions Bluetooth needs on this Android version. */
    val permissions: Array<String>
        get() = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    fun hasPermission(): Boolean = permissions.all {
        ContextCompat.checkSelfPermission(appContext, it) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Looks for a PM5 for [SCAN_MS]. Found one, it listens [GATHER_MS] more for others: alone it is
     * connected to, else the user picks. After a lost connection the same monitor is taken at once.
     * [last]: the one used before, only to list it first.
     */
    fun connect(last: FoundMonitor? = null) {
        if (_status.value !is Status.Off && _status.value !is Status.Failed) return
        if (!hasPermission()) return fail("Bluetooth permission is needed to find the monitor")
        val adapter = manager?.adapter ?: return fail("This phone has no Bluetooth")
        if (!adapter.isEnabled) return fail("Bluetooth is off")
        val scanner = adapter.bluetoothLeScanner ?: return fail("Bluetooth is off")
        this.last = last
        heard = emptyList()
        devices.clear()
        _status.value = Status.Scanning()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            scanner.startScan(null, settings, scan)
        } catch (e: Exception) {
            return fail("Could not scan: ${e.message}")
        }
        scanTimeout = scope.launch(Dispatchers.Main) {
            delay(SCAN_MS)
            if (_status.value == Status.Scanning()) {
                stopScan()
                fail("No PM5 found. Wake the monitor (press a button) and try again.")
            }
        }
    }

    /** The user's pick of [Status.Choosing]. */
    fun choose(address: String) {
        if (_status.value !is Status.Choosing) return
        heard.firstOrNull { it.address == address }?.let(::open)
    }

    fun disconnect() {
        stopScan()
        picked = null
        retry?.cancel()
        giveUp?.cancel()
        hangUp()
        newPiece()
        _status.value = Status.Off
    }

    private fun hangUp() {
        watchdog?.cancel()
        gatt?.let { g -> runCatching { g.disconnect() }; runCatching { g.close() } }
        gatt = null
        pending.clear()
    }

    private fun log(text: () -> String) = DiagnosticsLog.log("rower", text)

    /** Forgets the piece so far: the next messages start a new one. */
    fun newPiece() {
        log { "A new piece from here" }
        emitJob?.cancel()
        sent = false
        rowed = false
        _found.value = false
        _piece.value = RowerPiece()
    }

    /** The piece as it is now, for a set filled by hand: it will not be sent on [finished] too. */
    fun take(): RowerPiece {
        emitJob?.cancel()
        sent = true
        _found.value = false
        log { "The piece so far is taken" }
        return _piece.value.also { out = it }
    }

    /** Shows [message] in place of the connection, e.g. when the permission was refused. */
    fun fail(message: String) {
        Log.w(TAG, message)
        log { "Failed: $message" }
        retry?.cancel()
        giveUp?.cancel()
        _status.value = Status.Failed(message)
    }

    private fun stopScan() {
        scanTimeout?.cancel()
        gather?.cancel()
        runCatching { manager?.adapter?.bluetoothLeScanner?.stopScan(scan) }
    }

    private val scan = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName ?: result.device.name
            val advertised = result.scanRecord?.serviceUuids?.contains(ParcelUuid(UUID.fromString(Pm5.DISCOVERY_SERVICE))) == true
            val status = _status.value
            if ((status !is Status.Scanning && status !is Status.Choosing) || !(Pm5.isPm5Name(name) || advertised)) return
            if (devices.put(result.device.address, result.device) == null) log { "Found $name, ${result.device.address}, signal ${result.rssi}" }
            heard = FoundMonitors.heard(heard, result.device.address, name, result.rssi)
            val again = picked?.let { FoundMonitors.pick(heard, it) }
            when {
                // The list on screen: another one woke up, or a signal changed.
                status is Status.Choosing -> _status.value = Status.Choosing(heard)
                again != null -> open(again)
                gather?.isActive != true -> {
                    _status.value = Status.Scanning(heard.first().name)
                    gather = scope.launch(Dispatchers.Main) { delay(GATHER_MS); decide() }
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            stopScan()
            fail("Bluetooth scan failed ($errorCode)")
        }
    }

    private fun decide() {
        if (_status.value !is Status.Scanning) return
        FoundMonitors.pick(heard, picked)?.let { return open(it) }
        heard = FoundMonitors.toPick(heard, last)
        _status.value = Status.Choosing(heard)
        // The list stays; only the listening ends, for the battery.
        scanTimeout?.cancel()
        scanTimeout = scope.launch(Dispatchers.Main) { delay(CHOOSE_SCAN_MS); stopScan() }
    }

    private fun open(monitor: FoundMonitor) {
        stopScan()
        // The same one again: what was known of the piece on it tells what was missed.
        if (picked?.isSame(monitor) != true) newPiece()
        picked = monitor
        tries = 0
        _status.value = Status.Connecting(monitor.name)
        dial(waiting = false)
    }

    /** Connects to the one picked: right now, or ([waiting]) whenever it is heard, however long that takes. */
    private fun dial(waiting: Boolean) {
        val monitor = picked ?: return
        hangUp()
        if (manager?.adapter?.isEnabled != true) return fail("Bluetooth is off")
        val device = devices[monitor.address] ?: return fail("The monitor is gone. Try again.")
        first = true
        log { "Connecting to ${monitor.name}, ${if (waiting) "whenever it is heard" else "now"}, try ${tries + 1}" }
        @Suppress("DEPRECATION") // The replacement needs Android 16; this one works on all.
        gatt = device.connectGatt(appContext, waiting, callback, BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, mainHandler)
        if (gatt == null) dropped() else if (!waiting) watch()
    }

    private fun watch() {
        watchdog?.cancel()
        watchdog = scope.launch(Dispatchers.Main) {
            delay(HANG_MS)
            log { "Not ready after ${HANG_MS / 1000} s" }
            dropped()
        }
    }

    /** The connection ended, or never came about, without being asked to: tries again. */
    private fun dropped() {
        hangUp()
        val monitor = picked ?: return
        when (_status.value) {
            is Status.Connected -> {
                Log.i(TAG, "Lost the monitor, reconnecting")
                tries = 0
                _status.value = Status.Reconnecting(monitor.name)
                giveUp?.cancel()
                giveUp = scope.launch(Dispatchers.Main) {
                    delay(RECONNECT_MS)
                    hangUp()
                    fail("Lost the connection to ${monitor.name}")
                }
            }
            is Status.Reconnecting -> Unit
            is Status.Connecting -> if (tries + 1 >= FIRST_TRIES) return fail("Could not connect to ${monitor.name}")
            else -> return
        }
        tries++
        val waiting = _status.value is Status.Reconnecting && tries > 1
        retry?.cancel()
        retry = scope.launch(Dispatchers.Main) { delay(RETRY_MS * tries.coerceAtMost(10)); dial(waiting) }
    }

    /** Its calls come on the main thread ([mainHandler]); those of a connection given up are ignored. */
    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            log { "Connection: state $newState, status $status${if (g != gatt) ", of a connection given up" else ""}" }
            if (g != gatt) return
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> { watch(); g.discoverServices() }
                BluetoothProfile.STATE_DISCONNECTED -> dropped()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (g != gatt) return
            log { "Services: status $status, ${g.services.size} found" }
            if (status != BluetoothGatt.GATT_SUCCESS) return dropped()
            val service = g.getService(UUID.fromString(Pm5.ROWING_SERVICE))
            if (service == null) {
                hangUp()
                return fail("Not a PM5: no rowing service")
            }
            pending.clear()
            for (id in Pm5.NOTIFY) {
                val c = service.getCharacteristic(UUID.fromString(id)) ?: continue
                g.setCharacteristicNotification(c, true)
                c.getDescriptor(UUID.fromString(Pm5.CCCD))?.let(pending::addLast)
            }
            writeNext(g)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            log { "Subscribed to ${short(descriptor.characteristic?.uuid.toString())}: status $status" }
            if (g == gatt) writeNext(g)
        }

        @Deprecated("Android 12 and older")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            if (g == gatt) onMessage(c.uuid.toString(), c.value ?: return)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            if (g == gatt) onMessage(c.uuid.toString(), value)
        }
    }

    /** Subscriptions go one at a time: Android runs one GATT operation at a time. */
    private fun writeNext(g: BluetoothGatt) {
        val d = pending.removeFirstOrNull()
        if (d == null) {
            watchdog?.cancel()
            giveUp?.cancel()
            tries = 0
            // Null: let go meanwhile.
            picked?.let { _status.value = Status.Connected(it) }
            return
        }
        val on = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        if (Build.VERSION.SDK_INT >= 33) {
            g.writeDescriptor(d, on)
        } else {
            @Suppress("DEPRECATION")
            d.value = on
            @Suppress("DEPRECATION")
            g.writeDescriptor(d)
        }
    }

    private fun so(metres: Double, sec: Double) = "%.1f m, %.2f s".format(java.util.Locale.ROOT, metres, sec)

    /** "0031" of ce060031-…: what a message is, in Concept2's own document. */
    private fun short(uuid: String) = uuid.drop(4).take(4)

    private fun onMessage(uuid: String, value: ByteArray) {
        // As it came, so a piece can be played again in a test.
        log { "${short(uuid)} ${value.joinToString("") { "%02x".format(it) }}" }
        when (uuid.lowercase()) {
            Pm5.GENERAL_STATUS -> Pm5.general(value)?.let { g ->
                if (first) {
                    first = false
                    val look = FirstLook.of(_piece.value, sent, g)
                    log { "First message: $look, state ${g.workoutState}, ${so(g.distanceM, g.elapsedSec)}" }
                    when (look) {
                        FirstLook.New, FirstLook.RowedMeanwhile -> newPiece()
                        FirstLook.GoesOn, FirstLook.Finished, FirstLook.AlreadyIn -> Unit
                        // Offered, not filled in: it may be someone else's.
                        FirstLook.Found -> { newPiece(); sent = true; _found.value = true }
                    }
                }
                // A new piece: the last one was sent and the monitor counts from the start again.
                if (sent && _piece.value.isFollowedBy(g)) newPiece()
                if (g.rowing) rowed = true
                if (g.workoutState != _piece.value.general?.workoutState) log { "State ${g.workoutState}, ${so(g.distanceM, g.elapsedSec)}" }
                _piece.update { it.with(g) }
                if (Pm5.State.ended(g.workoutState)) emitSoon(SUMMARY_WAIT_MS * 2)
            }
            Pm5.ADDITIONAL_STATUS -> Pm5.additional(value)?.let { a -> _piece.update { it.with(a) } }
            Pm5.ADDITIONAL_STATUS_2 -> Pm5.additional2(value)?.let { a -> _piece.update { it.with(a) } }
            Pm5.SUMMARY -> Pm5.summary(value)?.let { s ->
                // Sent again a minute after the end, with the pulse by then: not another piece.
                if (!sent && (_piece.value.general?.elapsedSec ?: 0.0) == 0.0 && out?.isSamePiece(s) == true) {
                    log { "The last summary again" }
                    return
                }
                _piece.update { it.with(s) }
                // The calories come in the next message; wait for it a moment.
                emitSoon(SUMMARY_WAIT_MS)
            }
            Pm5.SUMMARY_2 -> Pm5.summary2(value)?.let { s ->
                _piece.update { it.with(s) }
                if (_piece.value.summary != null) emitSoon(0)
            }
        }
    }

    /** Sends the piece [afterMs] from now, or earlier if that was already planned. */
    private fun emitSoon(afterMs: Long) {
        if (sent) return
        val at = System.currentTimeMillis() + afterMs
        // The ended state repeats every half second: keep the first, earlier deadline.
        if (emitJob?.isActive == true && emitAt <= at) return
        emitAt = at
        emitJob?.cancel()
        emitJob = scope.launch(Dispatchers.Main) {
            delay(afterMs)
            val p = _piece.value
            if (sent || !p.started) return@launch
            sent = true
            // Still the last one on the monitor, and not a stroke since: it is in a set already.
            if (!rowed && out?.isSamePiece(p) == true) {
                log { "Finished, but it is in a set already" }
                return@launch
            }
            log { "Finished: ${so(p.distanceM, p.elapsedSec)}" }
            out = p
            _finished.emit(p)
        }
    }

    private companion object {
        const val TAG = "Rower"
        const val SCAN_MS = 20_000L
        /** A monitor that is awake says so about once a second. */
        const val GATHER_MS = 3_000L
        const val CHOOSE_SCAN_MS = 60_000L
        const val SUMMARY_WAIT_MS = 1_500L
        /** Longer than Bluetooth needs to connect and subscribe. */
        const val HANG_MS = 15_000L
        const val RETRY_MS = 1_000L
        const val FIRST_TRIES = 3
        /** Longer than a long piece: one lost at its start is still filled in at its end. */
        const val RECONNECT_MS = 60 * 60_000L
    }
}
