package dev.johboh.workouttracker.data.media

import coil3.svg.SvgDecoder
import android.content.Context
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import java.io.File
import okio.Path.Companion.toOkioPath

/**
 * Exercise videos and GIFs, cached on the device by URL: a file that is
 * replaced on the server gets a new URL, so a cached copy is always right and plays offline.
 */
@OptIn(UnstableApi::class)
class MediaCache(context: Context) {
    private val appContext = context.applicationContext
    private val root = File(appContext.noBackupFilesDir, "media")

    private val videoCache: SimpleCache by lazy {
        SimpleCache(
            File(root, "video"),
            LeastRecentlyUsedCacheEvictor(VIDEO_CACHE_BYTES),
            StandaloneDatabaseProvider(appContext),
        )
    }

    /** For ExoPlayer: reads from the cache, fills it from the network. */
    val videoSource: DataSource.Factory by lazy {
        CacheDataSource.Factory()
            .setCache(videoCache)
            .setUpstreamDataSourceFactory(
                DefaultHttpDataSource.Factory().setConnectTimeoutMs(5_000).setReadTimeoutMs(15_000),
            )
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /** For GIFs, and the server's body figures (SVG). */
    val images: ImageLoader by lazy {
        ImageLoader.Builder(appContext)
            .components {
                if (Build.VERSION.SDK_INT >= 28) add(AnimatedImageDecoder.Factory()) else add(GifDecoder.Factory())
                add(SvgDecoder.Factory())
                add(OkHttpNetworkFetcherFactory())
            }
            .diskCache {
                DiskCache.Builder().directory(File(root, "images").toOkioPath()).maxSizeBytes(IMAGE_CACHE_BYTES).build()
            }
            .build()
    }

    companion object {
        const val VIDEO_CACHE_BYTES = 500L * 1024 * 1024
        const val IMAGE_CACHE_BYTES = 150L * 1024 * 1024

        /** The full URL of a media path such as /media/provided/Squat/video.mp4?v=1; a full URL stays as it is. */
        fun url(baseUrl: String, path: String): String =
            if (path.startsWith("https://") || path.startsWith("http://")) path else baseUrl.trimEnd('/') + "/" + path.trimStart('/')
    }
}
