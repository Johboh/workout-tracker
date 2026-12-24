package dev.johboh.workouttracker.alerts

import dev.johboh.workouttracker.domain.time.Alerts
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * The alert sounds, made here rather than played from files: sine tones with a fade-in (no click)
 * and a ringing fade-out, like a small bell or a marimba bar. Each [Style] has its own timbre,
 * pitch and loudness; the alarm stream is loud, so most of them stay well below full scale.
 */
object Chime {
    const val SAMPLE_RATE = 44_100

    /** One struck note: when it starts, its pitch, how long it rings and how loud it is (0..1). */
    data class Note(val atMs: Int, val hz: Double, val ms: Int, val gain: Double = 1.0)

    private const val C5 = 523.25
    private const val E5 = 659.25
    private const val G5 = 783.99
    private const val A5 = 880.00
    private const val C6 = 1046.50

    /**
     * What each alert plays in [style], before its pitch shift. A one-note style ends rest with one
     * note and an EMOM with one long note; the two taps 5 s before an interval ends stay, as they
     * say something.
     */
    fun notes(kind: Alerts.Kind, style: Style = Style.DEFAULT): List<Note> = when (kind) {
        // An interval starts, or half of it is left: one light tap.
        Alerts.Kind.Beep -> listOf(Note(0, A5, 450, 0.8))
        // 5 s left in an interval: two quick taps.
        Alerts.Kind.DoubleBeep -> listOf(Note(0, A5, 320, 0.8), Note(200, A5, 420, 0.8))
        // The EMOM is over: a rising chord that rings out, or one long note.
        Alerts.Kind.LongTone ->
            if (style.single) listOf(Note(0, C5, 1800))
            else listOf(Note(0, C5, 1500), Note(170, E5, 1400), Note(340, G5, 1300), Note(510, C6, 1500, 0.8))
        // Rest is over: a two-note "ding-dong" upwards, or one note.
        Alerts.Kind.RestDone ->
            if (style.single) listOf(Note(0, A5, 1300))
            else listOf(Note(0, E5, 1100), Note(260, A5, 1300))
    }

    /**
     * How a note sounds: its partials (pitch ratio to the note, loudness, how much faster than the
     * note it fades), how long it rings, how slowly it starts, a pitch shift and the loudness.
     * Listed from the softest to the loudest, as the picker shows them.
     */
    enum class Style(val id: String, val label: String, val description: String) {
        Whisper("whisper", "Whisper", "One low, quiet tone that swells in. The softest"),
        SoftMarimbaNote("soft_marimba_note", "Soft marimba, one note", "A single muted wooden note"),
        SoftMarimba("soft_marimba", "Soft marimba", "Muted wooden notes, low and quiet"),
        ChimeNote("chime_note", "Chime, one note", "A single gentle chime"),
        Marimba("marimba", "Marimba", "Warm and wooden"),
        Soft("soft", "Soft chime", "Gentle and round; the default"),
        Bell("bell", "Glass bell", "Bright and long-ringing"),
        Beep("beep", "Classic beep", "Short and sharp, like a kitchen timer. The loudest");

        internal class Partial(val ratio: Double, val gain: Double, val fade: Double)

        internal val partials: List<Partial>
            get() = when (this) {
                Whisper -> listOf(Partial(1.0, 1.0, 1.0))
                SoftMarimba, SoftMarimbaNote -> listOf(Partial(1.0, 1.0, 1.0), Partial(4.0, 0.12, 8.0))
                Soft, ChimeNote -> listOf(Partial(1.0, 1.0, 1.0), Partial(2.0, 0.25, 3.0))
                Marimba -> listOf(Partial(1.0, 1.0, 1.0), Partial(4.0, 0.35, 6.0), Partial(10.0, 0.08, 12.0))
                Bell -> listOf(Partial(1.0, 1.0, 1.0), Partial(2.76, 0.45, 1.6), Partial(5.4, 0.2, 2.5), Partial(8.9, 0.08, 4.0))
                Beep -> listOf(Partial(1.0, 1.0, 0.0), Partial(3.0, 0.3, 0.0), Partial(5.0, 0.15, 0.0))
            }

        /** Rest and the EMOM's end are one note, not two or a chord. */
        val single: Boolean get() = this == Whisper || this == SoftMarimbaNote || this == ChimeNote

        /** Times the note's length. */
        internal val ring: Double
            get() = when (this) {
                Whisper -> 1.3; SoftMarimba, SoftMarimbaNote -> 0.7; Marimba -> 0.6; Bell -> 1.6; Beep -> 0.45; else -> 1.0
            }

        internal val pitch: Double
            get() = when (this) {
                Whisper, SoftMarimba, SoftMarimbaNote, Marimba -> 0.5; Beep -> 1.2; else -> 1.0
            }

        /** The fade-in: a slow one swells rather than strikes. */
        internal val attackMs: Int
            get() = when (this) { Whisper -> 60; SoftMarimba, SoftMarimbaNote -> 12; Beep -> 3; Marimba -> 4; else -> 8 }

        /** The loudest sample, as a share of full scale. */
        val peak: Double
            get() = when (this) {
                Whisper -> 0.18; SoftMarimba, SoftMarimbaNote -> 0.26; ChimeNote -> 0.38; Marimba -> 0.42; Soft, Bell -> 0.45; Beep -> 0.5
            }

        companion object {
            val DEFAULT = Soft
            fun of(id: String?): Style = entries.firstOrNull { it.id == id } ?: DEFAULT
        }
    }

    /** The length of [kind]'s sound in [style], in ms. */
    fun lengthMs(kind: Alerts.Kind, style: Style): Int = notes(kind, style).maxOf { it.atMs + (it.ms * style.ring).toInt() }

    /** 16-bit mono PCM of [kind] in [style]. */
    fun render(kind: Alerts.Kind, style: Style = Style.DEFAULT): ShortArray = render(notes(kind, style), style, style.peak)

    /** 16-bit mono PCM of [notes] in [style], its loudest sample at [peak] of full scale. */
    fun render(notes: List<Note>, style: Style, peak: Double, rate: Int = SAMPLE_RATE): ShortArray {
        val length = notes.maxOf { it.atMs + (it.ms * style.ring).toInt() } * rate / 1000
        val mix = DoubleArray(length)
        val attack = style.attackMs * rate / 1000
        val tail = TAIL_MS * rate / 1000
        for (n in notes) {
            val start = n.atMs * rate / 1000
            val count = (n.ms * style.ring).toInt() * rate / 1000
            // Decays to about 1 % at the end (a beep holds, then stops), then a short fade to
            // silence so it never clicks.
            val tau = count / 4.6
            for (i in 0 until count) {
                if (start + i >= length) break
                val t = i.toDouble() / rate
                val env = minOf(1.0, i.toDouble() / attack) * minOf(1.0, (count - i).toDouble() / tail)
                var wave = 0.0
                for (p in style.partials) {
                    val decay = if (p.fade == 0.0) 1.0 else exp(-i * p.fade / tau)
                    wave += p.gain * decay * sin(2 * PI * n.hz * style.pitch * p.ratio * t)
                }
                mix[start + i] += n.gain * env * wave
            }
        }
        val max = mix.maxOf { abs(it) }.takeIf { it > 0 } ?: 1.0
        val scale = peak * Short.MAX_VALUE / max
        return ShortArray(length) { (mix[it] * scale).toInt().toShort() }
    }

    private const val TAIL_MS = 30
}
