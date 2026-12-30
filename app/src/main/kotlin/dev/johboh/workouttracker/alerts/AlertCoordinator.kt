package dev.johboh.workouttracker.alerts

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.diagnostics.DiagnosticsLog
import dev.johboh.workouttracker.data.repo.SessionRepo
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.time.Alerts
import dev.johboh.workouttracker.domain.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Plays the session's alerts. In the foreground a coroutine aligned to the timestamps plays them; in
 * the background one exact alarm is set for the next alert, and its receiver plays it and sets the
 * next. Both follow [Alerts], read from the stored session.
 */
class AlertCoordinator(
    private val context: Context,
    private val sessions: SessionRepo,
    /** [Tones.play]: returns when the sound is over. */
    private val playSound: suspend (Alerts.Kind, Boolean, Chime.Style) -> Unit,
    /** [Tones.prepare]. */
    private val prepareSounds: (List<Alerts.Kind>, Chime.Style) -> Unit,
    private val settings: SettingsStore,
    private val clock: Clock,
    private val scope: CoroutineScope,
) {
    private val foreground = MutableStateFlow(false)
    val isForeground: StateFlow<Boolean> get() = foreground

    fun start() {
        scope.launch {
            combine(sessions.session, foreground) { s, fg -> s to fg }.collectLatest { (s, fg) ->
                if (s == null) {
                    cancelAlarm()
                } else if (fg) {
                    cancelAlarm()
                    playLoop(s)
                } else {
                    scheduleNext(s, clock.now() + 1)
                }
            }
        }
    }

    fun setForeground(fg: Boolean) {
        foreground.value = fg
    }

    /** Plays each alert at its time while the app is visible. Restarted on every session change. */
    private suspend fun playLoop(s: Session) {
        var from = clock.now()
        val coming = Alerts.upcoming(s, from).map { it.kind }.distinct()
        if (coming.isNotEmpty()) scope.launch { prepareSounds(coming, Chime.Style.of(settings.timerSound.first())) }
        while (true) {
            val due = Alerts.next(s, from)
            val at = due.firstOrNull()?.at ?: return
            delay((at - clock.now()).coerceAtLeast(0))
            // On its own: the session changes at that very moment (a held set is saved, an EMOM moves on), which
            // starts this loop again and would cut the sound off.
            scope.launch { due.forEach { play(it) } }
            from = at + 1
        }
    }

    /**
     * Plays [alert], with the sound if its timer is not muted: the rest timer's setting for the
     * rest timer and a held set, the EMOM's for the EMOM.
     */
    private suspend fun play(alert: Alerts.Alert) {
        val rest = alert.kind == Alerts.Kind.RestDone || alert.hold
        val sound = if (rest) settings.restSound.first() else settings.emomSound.first()
        DiagnosticsLog.log("timer") { "Plays ${alert.kind}, sound $sound, ${clock.now() - alert.at} ms after its time" }
        playSound(alert.kind, sound, Chime.Style.of(settings.timerSound.first()))
    }

    /** Sets one exact alarm for the next alert after [from], or none. */
    fun scheduleNext(s: Session?, from: Long) {
        val next = s?.let { Alerts.next(it, from) }.orEmpty()
        if (next.isEmpty()) {
            cancelAlarm()
            return
        }
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val at = next.first().at
        val pi = pendingIntent(context, at)
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        DiagnosticsLog.log("timer") { "Alarm in ${at - clock.now()} ms for ${next.joinToString { it.kind.name }}, exact $exact" }
        try {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (e: SecurityException) {
            Log.w(TAG, "Exact alarm refused", e)
            DiagnosticsLog.log("timer") { "Exact alarm refused: $e" }
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    fun cancelAlarm() {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        am.cancel(pendingIntent(context, 0))
    }

    /** The alarm fired: play what is due (unless the app is visible and plays it itself), then set the next. */
    suspend fun onAlarm(at: Long) {
        DiagnosticsLog.log("timer") { "Alarm came ${clock.now() - at} ms after its time, app on screen ${foreground.value}" }
        val s = sessions.current() ?: return
        if (!foreground.value) {
            Alerts.next(s, at).filter { it.at == at }.forEach { play(it) }
        }
        // Fill in EMOM ticks and a held set that are due, so the stored session is right even if
        // nobody looks.
        val updated = sessions.update { SessionOps.reconcile(it, clock.now()) } ?: s
        // The notification's countdown ended with this alert: show what is next, there and on the
        // widget. In the background the app's own redraw may be frozen, so it is done here as well.
        context.container.notifications.show(updated)
        runCatching { dev.johboh.workouttracker.widget.WorkoutWidget.refresh(context) }
        if (!foreground.value) scheduleNext(updated, maxOf(at, clock.now()) + 1)
    }

    companion object {
        private const val TAG = "Alerts"
        const val EXTRA_AT = "at"

        private fun pendingIntent(context: Context, at: Long): PendingIntent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, AlertReceiver::class.java).putExtra(EXTRA_AT, at),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

/** An alert time has come while the app is in the background. */
class AlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val at = intent.getLongExtra(AlertCoordinator.EXTRA_AT, 0)
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                context.container.alerts.onAlarm(at)
            } finally {
                pending.finish()
            }
        }
    }
}

/** After a reboot or an app update, alarms are gone: set the next one again. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        DiagnosticsLog.log("system") { if (intent.action == Intent.ACTION_BOOT_COMPLETED) "The phone started" else "The app was updated" }
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val c = context.container
                val s = c.sessions.current()
                c.alerts.scheduleNext(s, c.clock.now() + 1)
                c.notifications.onBoot(s)
            } finally {
                pending.finish()
            }
        }
    }
}
