package dev.johboh.workouttracker.data.library

import dev.johboh.workouttracker.data.db.AppDatabase
import dev.johboh.workouttracker.data.db.MetaKeys
import dev.johboh.workouttracker.data.db.SyncMetaEntity
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.repo.ExerciseRenames
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.domain.time.Clock
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The exercises for the app without a server: those it was built with, or newer ones from GitHub. With a
 * server they come from there (SyncEngine), with the user's own exercises and changes.
 */
class LocalLibrary(
    /** The file inside the app, and its version. */
    private val builtIn: () -> InputStream,
    private val builtInVersion: Long,
    /** Where a newer file is kept. */
    private val dir: File,
    private val db: AppDatabase,
    private val exercises: ExerciseRepo,
    private val renames: ExerciseRenames,
    private val hasServer: suspend () -> Boolean,
    private val clock: Clock,
    private val address: String = ADDRESS,
    private val okHttp: OkHttpClient = ApiClient.defaultOkHttp(),
) {
    sealed interface Look {
        /** Newer exercises were found and are in use; [added]: how many there were not before. */
        data class Updated(val added: Int) : Look
        data object UpToDate : Look
        data object Offline : Look
        data class Failed(val message: String) : Look
    }

    private val mutex = Mutex()
    private val meta = db.syncMeta()

    /** When GitHub last answered; null when it never did. */
    val lookedAt: Flow<Long?> = meta.observe(MetaKeys.LIBRARY_LOOKED_AT).map { it?.toLongOrNull() }

    /** Once per start, before anything is shown that needs the exercises. Cheap when they are there already. */
    suspend fun start() = mutex.withLock { use() }

    /**
     * Fills the library from the newest file there is, unless it is that one already or a server's. Before the
     * first sync with a server there is nothing yet, and then these are better than none.
     */
    private suspend fun use() = withContext(Dispatchers.IO) {
        if (hasServer() && exercises.count() > 0) return@withContext
        val newest = newestVersion()
        if (meta.get(MetaKeys.LIBRARY_FROM) == LOCAL + newest && exercises.count() > 0) return@withContext
        val file = read(newest)
        renames.follow(exercises.renamable(file.toDtos()))
        exercises.replaceBuiltIn(file.toDtos())
        // What a server brings replaces them, whatever the version.
        meta.put(SyncMetaEntity(MetaKeys.LIBRARY_FROM, LOCAL + file.version))
    }

    /** Looks on GitHub once a week, when the app is opened. Says nothing when it fails: the exercises are there. */
    suspend fun lookSometimes() {
        if (hasServer()) return
        val at = meta.get(MetaKeys.LIBRARY_LOOKED_AT)?.toLongOrNull()
        if (at == null || clock.now() - at !in 0 until EVERY_MS) look()
    }

    /** Looks for newer exercises on GitHub, and takes them. */
    suspend fun look(): Look = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (hasServer()) return@withContext Look.UpToDate
            try {
                val latest = ApiClient.responseJson.decodeFromString(LatestLibrary.serializer(), String(get("latest-${LibraryFile.FORMAT}.json", MAX_LATEST)))
                val now = newestVersion()
                if (latest.version <= now) {
                    looked()
                    return@withContext Look.UpToDate
                }
                if (latest.bytes > MAX_BYTES || '/' in latest.file) throw IOException("the answer is not as expected")
                val packed = get(latest.file, MAX_BYTES)
                if (sha256(packed) != latest.sha256.lowercase()) throw IOException("the download is not whole")
                val text = unpack(packed.inputStream())
                val file = LibraryFile.parse(text)
                val problem = file.problem() ?: "it is not the version it should be".takeIf { file.version != latest.version || file.exercises.size != latest.count }
                if (problem != null) return@withContext Look.Failed("The new exercises can't be used: $problem.")
                val before = read(now).exercises.map { it.id }.toSet()
                keep(file.version, text)
                use()
                looked()
                Look.Updated(file.exercises.count { it.id !in before })
            } catch (e: Refused) {
                Look.Failed("GitHub didn't send the exercises (HTTP ${e.code}).")
            } catch (e: SerializationException) {
                Look.Failed("The new exercises can't be read.")
            } catch (e: IOException) {
                if (e.message?.startsWith("the ") == true) Look.Failed("The new exercises can't be used: ${e.message}.") else Look.Offline
            }
        }
    }

    /** The muscle groups, each with its muscles: for exercises the user makes. */
    suspend fun groups(): Map<String, List<String>> = withContext(Dispatchers.IO) { read(newestVersion()).groups }

    private suspend fun looked() = meta.put(SyncMetaEntity(MetaKeys.LIBRARY_LOOKED_AT, clock.now().toString()))

    private class Refused(val code: Int) : IOException()

    private fun get(name: String, max: Long): ByteArray =
        okHttp.newCall(Request.Builder().url("$address/$name").build()).execute().use { r ->
            if (!r.isSuccessful) throw Refused(r.code)
            val bytes = r.body.byteStream().readAtMost(max)
            if (bytes.size > max) throw IOException("the download is too large")
            bytes
        }

    /** One byte more than [max] at most, so that a longer one shows. */
    private fun InputStream.readAtMost(max: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (out.size() <= max) {
            val n = read(buffer, 0, minOf(buffer.size.toLong(), max + 1 - out.size()).toInt())
            if (n <= 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun unpack(packed: InputStream): String {
        val bytes = GZIPInputStream(packed).use { it.readAtMost(MAX_UNPACKED) }
        if (bytes.size > MAX_UNPACKED) throw IOException("the download is too large")
        return String(bytes, Charsets.UTF_8)
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** The version of the downloaded file when it is newer than the one inside the app, which an update can overtake. */
    private fun newestVersion(): Long = maxOf(downloaded()?.first ?: 0, builtInVersion)

    /** The downloaded file, if any: its version is in its name. */
    private fun downloaded(): Pair<Long, File>? = dir.listFiles().orEmpty()
        .mapNotNull { f -> NAME.matchEntire(f.name)?.let { it.groupValues[1].toLong() to f } }
        .maxByOrNull { it.first }

    private fun read(version: Long): LibraryFile {
        downloaded()?.takeIf { it.first == version && it.first > builtInVersion }?.let { (_, f) ->
            runCatching { LibraryFile.parse(f.readText()) }.getOrNull()?.takeIf { it.problem() == null }?.let { return it }
            f.delete() // broken on the phone: back to the one inside the app
        }
        return LibraryFile.parse(builtIn().use { String(it.readBytes(), Charsets.UTF_8) })
    }

    private fun keep(version: Long, text: String) {
        dir.mkdirs()
        val tmp = File(dir, "new.tmp")
        tmp.writeText(text)
        val file = File(dir, "exercises-$version.json")
        if (!tmp.renameTo(file)) throw IOException("the file can't be saved")
        dir.listFiles().orEmpty().filter { it != file }.forEach { it.delete() }
    }

    companion object {
        /** [MetaKeys.LIBRARY_FROM]: LOCAL and the file's version, or SERVER. */
        const val LOCAL = "local:"
        const val SERVER = "server"
        const val ADDRESS = "https://github.com/Johboh/workout-tracker-backend/releases/download/library"
        const val EVERY_MS = 7 * 24 * 60 * 60 * 1000L
        private const val MAX_LATEST = 10_000L
        private const val MAX_BYTES = 5_000_000L
        private const val MAX_UNPACKED = 30_000_000L
        private val NAME = Regex("""exercises-(\d{1,18})\.json""")
    }
}
