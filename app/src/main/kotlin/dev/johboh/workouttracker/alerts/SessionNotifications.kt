package dev.johboh.workouttracker.alerts

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.johboh.workouttracker.MainActivity
import dev.johboh.workouttracker.R
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.model.SessionMode
import dev.johboh.workouttracker.domain.session.UpNext
import dev.johboh.workouttracker.domain.time.Clock

/**
 * The ongoing workout notification: the set to do next ("Romanian Deadlift 3/3") and, while the rest
 * timer or an EMOM runs, the system chronometer counting down to its end. [show] returns when it next
 * needs redrawing (the countdown's end); the app redraws it then, and so does the alert alarm, which
 * fires at those same times in the background. Tapping it opens the workout. On Android 16 it asks to
 * be a Live Update, so the countdown also shows in a status bar chip.
 */
class SessionNotifications(context: Context, private val clock: Clock) {
    private val appContext = context.applicationContext

    fun createChannel() {
        val nm = appContext.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Workout in progress", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while a workout is going on"
                setShowBadge(false)
            },
        )
    }

    fun canPost(): Boolean = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /**
     * Shows the notification for [s], or removes it when there is no session. Returns when it
     * should be shown again because its countdown ends, or null.
     */
    fun show(s: Session?): Long? {
        val nm = NotificationManagerCompat.from(appContext)
        if (s == null) {
            nm.cancel(ID)
            return null
        }
        if (!canPost()) return null
        val now = clock.now()
        val open = PendingIntent.getActivity(
            appContext,
            0,
            Intent(appContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val editing = s.mode is SessionMode.Edit
        val endsAt = UpNext.timerEndsAt(s, now)
        // Rest over and nothing else counting down: count up from its end, as the rest bar does.
        val restOver = (s.rest as? dev.johboh.workouttracker.domain.model.RestTimer.Running)?.endsAt
            ?.takeIf { endsAt == null && !editing && it <= now && !dev.johboh.workouttracker.domain.time.RestTimers.isStale(s.rest, now) }
        val n = NotificationCompat.Builder(appContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(s.name.ifBlank { "Workout" })
            .setContentText(
                when {
                    (s.mode as? SessionMode.Edit)?.asNew == true -> "Saving a copy as a new workout"
                    editing -> "Editing a saved workout"
                    else -> (UpNext.of(s, now)?.text ?: if (s.sets.any()) "All sets done" else "Workout in progress")
                        .let { if (restOver != null) "Rest over · $it" else it }
                },
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setContentIntent(open)
            .apply {
                if (endsAt != null) {
                    setUsesChronometer(true)
                    setChronometerCountDown(true)
                    setWhen(endsAt)
                    setShowWhen(true)
                } else if (restOver != null) {
                    setUsesChronometer(true)
                    setChronometerCountDown(false)
                    setWhen(restOver)
                    setShowWhen(true)
                } else {
                    setShowWhen(false)
                }
                // Android 16 and later: a Live Update, with the countdown in a chip in the status
                // bar (like the Clock app's timer). Older versions ignore this.
                if (!editing) setRequestPromotedOngoing(true)
            }
            .build()
        try {
            nm.notify(ID, n)
        } catch (e: SecurityException) {
            // Permission withdrawn meanwhile; the workout itself is unaffected.
        }
        return endsAt
    }

    fun onBoot(s: Session?) {
        createChannel()
        show(s)
    }

    companion object {
        const val CHANNEL = "workout"
        const val ID = 1
    }
}
