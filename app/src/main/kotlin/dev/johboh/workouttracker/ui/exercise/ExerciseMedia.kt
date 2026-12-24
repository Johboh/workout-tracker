package dev.johboh.workouttracker.ui.exercise

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import dev.johboh.workouttracker.R
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.media.MediaCache
import dev.johboh.workouttracker.data.net.MediaDto
import dev.johboh.workouttracker.data.repo.variant

/**
 * The exercise's demonstration: a looping, muted video or a GIF. When there are several, chips with
 * their names switch between them.
 */
@Composable
fun ExerciseMedia(media: List<MediaDto>, shown: Int, onShow: (Int) -> Unit, baseUrl: String, modifier: Modifier = Modifier) {
    val item = media[shown]
    val url = MediaCache.url(baseUrl, item.url!!)

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 10f).clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .testTag("exercise_media"),
            contentAlignment = Alignment.Center,
        ) {
            if (item.kind.startsWith("video")) LoopingVideo(url) else Gif(url)
        }
        if (media.size > 1) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                media.forEachIndexed { n, m ->
                    FilterChip(selected = n == shown, onClick = { onShow(n) }, label = { Text(m.variant) }, modifier = Modifier.testTag("video_$n"))
                }
            }
        }
    }
}

@Composable
private fun Gif(url: String) {
    val context = LocalContext.current
    AsyncImage(
        model = url,
        imageLoader = context.container.media.images,
        contentDescription = "Demonstration",
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize(),
    )
}

@OptIn(UnstableApi::class)
@Composable
private fun LoopingVideo(url: String) {
    val context = LocalContext.current
    var failed by remember(url) { mutableStateOf(false) }
    val player = remember(url) {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(context.container.media.videoSource))
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_ONE
                volume = 0f
                setMediaItem(MediaItem.fromUri(url))
                playWhenReady = true
                prepare()
            }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) { failed = true }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    if (failed) {
        Text(
            "The video is not on this phone yet. It loads when the server can be reached.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(0.8f),
        )
    } else {
        AndroidView(
            // From XML: only there can PlayerView be told to draw on a TextureView (see the layout).
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(R.layout.exercise_video, null) as PlayerView).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    this.player = player
                }
            },
            update = { it.player = player },
            modifier = Modifier.fillMaxSize(),
        )
    }
}
