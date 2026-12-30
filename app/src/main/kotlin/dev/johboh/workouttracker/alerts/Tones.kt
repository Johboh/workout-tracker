package dev.johboh.workouttracker.alerts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import dev.johboh.workouttracker.domain.time.Alerts
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.delay

/**
 * The alert sounds: soft chimes ([Chime]) on the alarm stream, so they are heard over music, each
 * with a short vibration. Muted, only the vibration remains.
 */
class Tones(context: Context) {
    private val appContext = context.applicationContext

    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) {
            appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

    /** The rendered chimes, made once each. */
    private val pcm = ConcurrentHashMap<Pair<Alerts.Kind, Chime.Style>, ShortArray>()

    /** Makes the chimes of [kinds] now, so that none is late the first time: it takes a moment. */
    fun prepare(kinds: List<Alerts.Kind>, style: Chime.Style) = kinds.forEach { rendered(it, style) }

    /** No lock while it is made: a sound that is due must not wait for another one. */
    private fun rendered(kind: Alerts.Kind, style: Chime.Style): ShortArray =
        pcm[kind to style] ?: Chime.render(kind, style).also { pcm[kind to style] = it }

    /** Plays [kind] in [style] (only the vibration when [sound] is off); returns when it is over. */
    suspend fun play(kind: Alerts.Kind, sound: Boolean = true, style: Chime.Style = Chime.Style.DEFAULT) {
        val track = if (sound) track(kind, style) else null
        try {
            track?.play()
            val buzzed = vibrate(kind, style)
            delay((Chime.lengthMs(kind, style) - buzzed).coerceAtLeast(0).toLong())
        } finally {
            track?.release()
        }
    }

    /** The picker in Settings: the rest timer's sound in [style], without vibrating. */
    suspend fun preview(style: Chime.Style) {
        val track = track(Alerts.Kind.RestDone, style) ?: return
        try {
            track.play()
            delay(Chime.lengthMs(Alerts.Kind.RestDone, style).toLong())
        } finally {
            track.release()
        }
    }

    private fun track(kind: Alerts.Kind, style: Chime.Style): AudioTrack? = try {
        val data = rendered(kind, style)
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(Chime.SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(data.size * 2)
            .build()
            .also { it.write(data, 0, data.size) }
    } catch (e: RuntimeException) {
        null // no audio right now; still vibrate
    }

    /** A short buzz per note, so the rhythm can be felt too. Returns the ms it took. */
    private suspend fun vibrate(kind: Alerts.Kind, style: Chime.Style): Int {
        val v = vibrator ?: return 0
        var at = 0
        for (n in Chime.notes(kind, style)) {
            delay((n.atMs - at).toLong())
            at = n.atMs
            v.vibrate(VibrationEffect.createOneShot(VIBRATE_MS, VibrationEffect.DEFAULT_AMPLITUDE))
        }
        return at
    }

    private companion object {
        const val VIBRATE_MS = 80L
    }
}
