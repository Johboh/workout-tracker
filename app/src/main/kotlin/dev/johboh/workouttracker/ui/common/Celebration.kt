package dev.johboh.workouttracker.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import kotlin.random.Random

/**
 * A burst of 🎉 🏆 💪 ✨ thrown up from the lower middle of the screen, falling back as they fade,
 * like the reactions in a video call: shown when a ticked set is a personal record, and bigger
 * ([Burst.Finish]) on the summary of a finished workout (Settings → Celebrations). [trigger]: each
 * new value plays it once; 0 shows nothing. It draws only, so taps go through to the screen under it.
 */
@Composable
fun Celebration(trigger: Int, modifier: Modifier = Modifier, burst: Burst = Burst.Record) {
    if (trigger == 0) return
    var done by remember(trigger) { mutableStateOf(false) }
    if (done) return
    val pieces = remember(trigger) { List(burst.pieces) { Piece.random(Random(trigger * 1_000 + it), burst.emoji) } }
    val t = remember(trigger) { Animatable(0f) }
    LaunchedEffect(trigger) {
        t.animateTo(1f, tween(DURATION_MS, easing = LinearEasing))
        done = true
    }
    BoxWithConstraints(modifier.fillMaxSize().testTag("celebration")) {
        val w = with(LocalDensity.current) { maxWidth.toPx() }
        val h = with(LocalDensity.current) { maxHeight.toPx() }
        for (p in pieces) {
            Box(
                Modifier.graphicsLayer {
                    val sec = t.value * DURATION_MS / 1000f - p.delay
                    if (sec < 0) { alpha = 0f; return@graphicsLayer }
                    // Thrown up and out, pulled back down.
                    translationX = w * (0.5f + p.vx * sec) - 40f
                    translationY = h * (0.72f + p.vy * sec + 0.9f * sec * sec)
                    rotationZ = p.spin * sec
                    val life = sec / (DURATION_MS / 1000f - p.delay)
                    alpha = if (life < 0.65f) 1f else ((1f - life) / 0.35f).coerceIn(0f, 1f)
                    scaleX = 0.6f + 0.4f * (sec * 6f).coerceAtMost(1f)
                    scaleY = scaleX
                },
            ) { Text(p.emoji, fontSize = p.size.sp) }
        }
    }
}

/** How much is thrown, and what. */
enum class Burst(val pieces: Int, val emoji: List<String>) {
    Record(30, listOf("🎉", "🎉", "🎊", "🏆", "💪", "✨", "🔥")),
    Finish(55, listOf("🎉", "🎉", "🥳", "🎊", "🏁", "💪", "✨", "⭐")),
}

private const val DURATION_MS = 1_800

private class Piece(val emoji: String, val vx: Float, val vy: Float, val spin: Float, val size: Int, val delay: Float) {
    companion object {
        fun random(r: Random, emoji: List<String>) = Piece(
            emoji = emoji[r.nextInt(emoji.size)],
            vx = (r.nextFloat() - 0.5f) * 0.9f,
            vy = -(0.7f + r.nextFloat() * 0.6f),
            spin = (r.nextFloat() - 0.5f) * 360f,
            size = 26 + r.nextInt(18),
            delay = r.nextFloat() * 0.25f,
        )
    }
}
