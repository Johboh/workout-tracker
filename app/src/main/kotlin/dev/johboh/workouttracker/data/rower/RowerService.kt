package dev.johboh.workouttracker.data.rower

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dev.johboh.workouttracker.MainActivity
import dev.johboh.workouttracker.R
import dev.johboh.workouttracker.alerts.SessionNotifications
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.diagnostics.DiagnosticsLog
import dev.johboh.workouttracker.data.rower.RowerClient.Status
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps the app running while it is connected to a Concept2 monitor. Without it Android freezes the
 * app some seconds after the screen goes off, and ends it when the monitor's messages (several a
 * second) pile up. It does nothing itself but show that it runs, and stops when the monitor is let
 * go or given up on. The connection is [RowerClient]'s.
 */
class RowerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var follow: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        DiagnosticsLog.log("rower") { "Service started" }
        val status = container.rowerLink.rower.status
        follow?.cancel()
        follow = scope.launch {
            status.collect { s ->
                if (neededFor(s)) {
                    show(s)
                } else {
                    ServiceCompat.stopForeground(this@RowerService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    // Not when it was started again meanwhile.
                    stopSelf(startId)
                }
            }
        }
        // A new process would have no connection to keep.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        DiagnosticsLog.log("rower") { "Service ended" }
        scope.cancel()
    }

    private fun show(s: Status) {
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        try {
            ServiceCompat.startForeground(this, ID, notification(s), type)
        } catch (e: RuntimeException) {
            // Refused by Android (permission withdrawn, or already in the background): the
            // connection goes on for as long as the app is let run.
            Log.w("Rower", "Not kept running", e)
            DiagnosticsLog.log("rower") { "Not kept running: $e" }
        }
    }

    private fun notification(s: Status): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, SessionNotifications.CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(container.rowerLink.erg.value.title)
            .setContentText(text(s))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        /** Next to the workout's own ([SessionNotifications.ID]). */
        const val ID = 2

        fun neededFor(s: Status): Boolean = s !is Status.Off && s !is Status.Failed

        internal fun text(s: Status): String = when (s) {
            is Status.Connected -> "Connected to ${s.monitor.name}"
            is Status.Reconnecting -> "Reconnecting to ${s.name}…"
            is Status.Connecting -> "Connecting to ${s.name}…"
            else -> "Looking for it…"
        }

        /** Only while the app is on screen: Android refuses it later. */
        fun start(context: Context) {
            runCatching { context.startService(Intent(context, RowerService::class.java)) }
                .onFailure {
                    Log.w("Rower", "Not kept running", it)
                    DiagnosticsLog.log("rower") { "Service not started: $it" }
                }
        }
    }
}
