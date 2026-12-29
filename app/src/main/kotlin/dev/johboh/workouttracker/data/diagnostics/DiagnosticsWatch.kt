package dev.johboh.workouttracker.data.diagnostics

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.AlarmManager
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.Preferences
import dev.johboh.workouttracker.AppContainer
import dev.johboh.workouttracker.BuildConfig
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Everything around the app that belongs in the diagnostics log: listened to only while it is on. */
class DiagnosticsWatch(private val context: Context, private val container: AppContainer) {
    private val log = container.diagnosticsLog

    fun start() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            log.writeNow("app", "Crashed on ${thread.name}: ${e.stackTraceToString()}")
            before?.uncaughtException(thread, e)
        }
        log.started()
        container.appScope.launch { container.settings.serverUrl.collect { log.hidden = it.substringAfter("://").trimEnd('/') } }
        container.appScope.launch { log.on.collectLatest { on -> if (on) watch() } }
    }

    private suspend fun watch(): Unit = coroutineScope {
        part("permissions") { log.write("system", state()) }
        part("earlier ends") { exits() }
        launch { settings() }
        launch { follow() }
        launch { gaps() }
        val stop = listOfNotNull(part("broadcasts") { broadcasts() }, part("network") { network() }, part("memory") { memory() })
        try {
            awaitCancellation()
        } finally {
            stop.forEach { runCatching(it) }
        }
    }

    /** The log is not worth a crash: what this phone refuses is left out, and that is said. */
    private fun <T> part(what: String, block: () -> T): T? = try {
        block()
    } catch (e: RuntimeException) {
        log.write("log", "No $what: $e")
        null
    }

    private fun state(): String {
        val power = context.getSystemService(PowerManager::class.java)
        val alarms = context.getSystemService(AlarmManager::class.java)
        fun has(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        val allowed = buildList {
            add("Bluetooth ${container.rowerLink.rower.hasPermission()}")
            if (Build.VERSION.SDK_INT >= 33) add("notifications ${has(Manifest.permission.POST_NOTIFICATIONS)}")
            add("exact alarms ${Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()}")
            add("unlimited battery use ${power.isIgnoringBatteryOptimizations(context.packageName)}")
        }
        return "Allowed: ${allowed.joinToString()}. Now: screen on ${power.isInteractive}, battery saver ${power.isPowerSaveMode}, dozing ${power.isDeviceIdleMode}"
    }

    /** Why Android ended the app the last times: a crash, too much memory, an update, or swiped away. */
    private fun exits() {
        if (Build.VERSION.SDK_INT < 30) return
        context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 5).forEach {
            val at = Instant.ofEpochMilli(it.timestamp).atZone(ZoneId.systemDefault()).toLocalDateTime()
            log.write("system", "Earlier end of the app at $at: reason ${it.reason}, status ${it.status}, importance ${it.importance}, ${it.description ?: "no description"}")
        }
    }

    private fun broadcasts(): () -> Unit {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val power = context.getSystemService(PowerManager::class.java)
                val text = when (intent.action) {
                    Intent.ACTION_SCREEN_ON -> "Screen on"
                    Intent.ACTION_SCREEN_OFF -> "Screen off"
                    Intent.ACTION_USER_PRESENT -> "Unlocked"
                    PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED -> "Dozing ${power.isDeviceIdleMode}"
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> "Battery saver ${power.isPowerSaveMode}"
                    BluetoothAdapter.ACTION_STATE_CHANGED -> when (val s = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                        BluetoothAdapter.STATE_ON -> "Bluetooth on"
                        BluetoothAdapter.STATE_OFF -> "Bluetooth off"
                        BluetoothAdapter.STATE_TURNING_ON -> "Bluetooth turning on"
                        BluetoothAdapter.STATE_TURNING_OFF -> "Bluetooth turning off"
                        else -> "Bluetooth state $s"
                    }
                    Intent.ACTION_TIMEZONE_CHANGED -> "Time zone is now ${ZoneId.systemDefault()}"
                    else -> "${intent.action}"
                }
                log.write("system", text)
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        // Exported, or those from Android's own Bluetooth app don't come. Android lets no other app send any of these.
        // While the app is in the background they can come late: Android holds them back.
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        return { context.unregisterReceiver(receiver) }
    }

    @SuppressLint("MissingPermission") // ACCESS_NETWORK_STATE is in the manifest.
    private fun network(): () -> Unit {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var last = ""

            private fun say(text: String) {
                // The signal strength changes all the time: only what matters here.
                if (text != last) log.write("system", text)
                last = text
            }

            override fun onLost(network: Network) = say("No network")

            override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) = say(
                "Network: " + listOfNotNull(
                    "Wi-Fi".takeIf { c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) },
                    "mobile".takeIf { c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) },
                    "cable".takeIf { c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) },
                    "VPN".takeIf { c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) },
                    if (c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) "works" else "no internet",
                ).joinToString(),
            )
        }
        manager.registerDefaultNetworkCallback(callback)
        return { manager.unregisterNetworkCallback(callback) }
    }

    private fun memory(): () -> Unit {
        val callbacks = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) = log.write("system", "Android asks to use less memory, level $level")
            override fun onConfigurationChanged(c: Configuration) = log.write("system", "Screen ${c.screenWidthDp}×${c.screenHeightDp} dp, font ${c.fontScale}, night ${c.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES}")

            @Deprecated("Never called on newer versions")
            override fun onLowMemory() = Unit
        }
        context.registerComponentCallbacks(callbacks)
        return { context.unregisterComponentCallbacks(callbacks) }
    }

    /** A frozen app runs nothing, and nobody tells it: seen afterwards, by a clock that stood still. */
    private suspend fun gaps() {
        var last = SystemClock.elapsedRealtime()
        while (true) {
            delay(TICK_MS)
            val now = SystemClock.elapsedRealtime()
            if (now - last > TICK_MS + LATE_MS) log.write("system", "The app did not run for ${(now - last - TICK_MS) / 1000} s (frozen, or the phone slept)")
            last = now
        }
    }

    /** The settings as they are, and each change. Text and the body weight only by name. */
    private suspend fun settings() {
        var last: Map<Preferences.Key<*>, Any>? = null
        container.settings.all.collect { all ->
            val before = last
            last = all
            fun show(k: Preferences.Key<*>) = when (val v = all[k]) {
                null -> "${k.name} not set"
                is Boolean, is Int, is Long -> "${k.name} $v"
                else -> if (k.name in SHOWN) "${k.name} $v" else if (before == null) "${k.name} set" else "${k.name} changed"
            }
            if (before == null) {
                log.write("settings", all.keys.sortedBy { it.name }.joinToString(transform = ::show))
            } else {
                (all.keys + before.keys).filter { all[it] != before[it] }.forEach { log.write("settings", show(it)) }
            }
        }
    }

    private suspend fun follow() = coroutineScope {
        val rower = container.rowerLink
        said { combine(rower.rower.status, rower.linked) { s, linked -> "$s, for exercise ${linked?.let { "#$it" } ?: "none"}" }.distinctUntilChanged().collect { log.write("rower", "Status: $it") } }
        said { container.healthSync.status.collect { log.write("health", "Written to Health Connect: $it") } }
        said { container.updates.available.collect { r -> r?.let { log.write("update", "Version ${it.versionName} is available") } } }
        said { container.syncEngine.status.distinctUntilChanged().collect { log.write("sync", if (it.running) "Running" else "Ended: ${it.lastResult}") } }
    }

    private fun CoroutineScope.said(block: suspend () -> Unit) = launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.write("log", "Stopped following: $e")
        }
    }

    companion object {
        private const val TICK_MS = 10_000L
        private const val LATE_MS = 5_000L

        /** Settings with a text that says nothing about the user. */
        private val SHOWN = setOf("update_source", "timer_sound", "template_sort", "chat_level")

        fun header(): String = "—— Workout Tracker ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE}) " +
            "on ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), ${Build.DISPLAY}, ${ZoneId.systemDefault()}"
    }
}
