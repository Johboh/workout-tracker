package dev.johboh.workouttracker.ui.exercise

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.media.MediaCache
import dev.johboh.workouttracker.data.net.YoutubeDto

/**
 * YouTube videos linked on the web page, as cards: the server's copy of the thumbnail, the title
 * and the channel. Never embedded (a player would send Google cookies and add to the watch
 * history); a tap opens the video in the YouTube app, or the browser without it.
 */
@Composable
fun YouTubeLinks(
    videos: List<YoutubeDto>,
    baseUrl: String,
    onFailed: (String) -> Unit,
    open: (Context, YoutubeDto) -> Boolean = ::openYouTube,
) {
    if (videos.isEmpty()) return
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        videos.forEach { v ->
            OutlinedCard(
                onClick = { if (!open(context, v)) onFailed("No app on this phone can open YouTube links") },
                modifier = Modifier.fillMaxWidth().testTag("youtube_${v.id}"),
            ) {
                Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(128.dp, 72.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black),
                        contentAlignment = Alignment.Center,
                    ) {
                        v.thumb?.let { path ->
                            AsyncImage(
                                model = MediaCache.url(baseUrl, path),
                                imageLoader = context.container.media.images,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Box(
                            Modifier.size(36.dp, 26.dp).clip(RoundedCornerShape(7.dp)).background(Color.Black.copy(alpha = 0.7f)),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp)) }
                    }
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Text(
                            v.title ?: "YouTube video",
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            listOfNotNull(v.author, "Watch on YouTube ↗").joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** Opens [v] on YouTube (its app handles youtube.com links); false if nothing can open it. */
fun openYouTube(context: Context, v: YoutubeDto): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(v.watchUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
}
