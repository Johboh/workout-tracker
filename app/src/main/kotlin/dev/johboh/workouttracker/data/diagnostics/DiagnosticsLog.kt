package dev.johboh.workouttracker.data.diagnostics

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * What the app does, line by line, when the user has turned that on (Settings, Diagnostics): to find out afterwards why
 * something went wrong. Called from anywhere; while it is off a call costs next to nothing.
 *
 * Never logged: comments and notes, the body weight, the chat, and the server's address.
 */
object DiagnosticsLog {
    @Volatile private var file: LogFile? = null

    fun install(log: LogFile) {
        file = log
    }

    val on: Boolean get() = file?.on?.value == true

    /** One line, or more when [text] has several. [tag]: what it is about, such as "rower". */
    inline fun log(tag: String, text: () -> String) {
        if (on) write(tag, text())
    }

    fun write(tag: String, text: String) {
        file?.write(tag, text)
    }
}

/**
 * The log's files in [dir]: the one written to, and the one before it. Each holds up to [partBytes], so the oldest part
 * goes when it gets long. It is on while a file called "on" is there: known at once when the app starts, before any
 * settings are read, and not in a backup.
 */
class LogFile(
    private val dir: File,
    /** The first lines of a log and of every start of the app: which app, on which phone. */
    private val header: () -> String,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val partBytes: Long = 5L * 1024 * 1024,
) {
    data class Info(val bytes: Long, val since: Long?)

    private val marker = File(dir, "on")
    private val current = File(dir, "log.txt")
    private val before = File(dir, "log-before.txt")
    private var out: FileOutputStream? = null
    private var length = 0L

    /** Everything that touches the files, in order, and never on the caller's thread. */
    private val writer: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { r -> Thread(r, "diagnostics").apply { isDaemon = true } }
    }

    private val _on = MutableStateFlow(marker.exists())
    val on: StateFlow<Boolean> = _on.asStateFlow()

    /** Left out of every line: the address of the user's server. */
    @Volatile var hidden: String? = null

    suspend fun setOn(value: Boolean) = withContext(Dispatchers.IO) {
        if (value == _on.value) return@withContext
        if (value) {
            dir.mkdirs()
            marker.createNewFile()
            _on.value = true
            started()
        } else {
            write("log", "Turned off")
            _on.value = false
            marker.delete()
            wait { close() }
        }
    }

    /** The app started, or the log was turned on. */
    fun started() = write("log", header())

    fun write(tag: String, text: String) {
        if (!_on.value) return
        val at = now()
        writer.execute { append(line(at, tag, text)) }
    }

    /** The last lines before the app is gone: returns once they are in the file. */
    fun writeNow(tag: String, text: String) {
        if (!_on.value) return
        val line = line(now(), tag, text)
        runCatching { writer.submit { append(line) }.get(2, TimeUnit.SECONDS) }
    }

    suspend fun info(): Info = withContext(Dispatchers.IO) {
        wait {
            val parts = parts()
            Info(parts.sumOf { it.length() }, parts.firstOrNull()?.let(::firstTime))
        }
    }

    /** All of the log as one text file, zipped, in [to]. False when there is none. */
    suspend fun zip(to: File): Boolean = withContext(Dispatchers.IO) {
        wait {
            val parts = parts()
            if (parts.isEmpty()) return@wait false
            to.parentFile?.mkdirs()
            ZipOutputStream(to.outputStream().buffered()).use { zip ->
                zip.putNextEntry(ZipEntry(to.nameWithoutExtension + ".txt"))
                parts.forEach { part -> part.inputStream().use { it.copyTo(zip) } }
            }
            true
        }
    }

    suspend fun delete() = withContext(Dispatchers.IO) {
        wait {
            close()
            current.delete()
            before.delete()
        }
        // Whatever comes next still says which app and phone it is.
        started()
    }

    private fun parts() = listOf(before, current).filter { it.length() > 0 }

    private fun <T> wait(block: () -> T): T = writer.submit(Callable { block() }).get()

    private fun line(at: Long, tag: String, text: String): String {
        val shown = hidden?.takeIf { it.isNotEmpty() }?.let { text.replace(it, "<server>", ignoreCase = true) } ?: text
        val time = Instant.ofEpochMilli(at).atZone(zone()).format(TIME)
        return "$time ${tag.padEnd(8)} ${shown.trimEnd().replace("\n", "\n    ")}\n"
    }

    private fun append(line: String) {
        val bytes = line.toByteArray()
        try {
            if (length + bytes.size > partBytes && out != null) {
                close()
                before.delete()
                current.renameTo(before)
            }
            val to = out ?: run {
                dir.mkdirs()
                length = current.length()
                FileOutputStream(current, true).also { out = it }
            }
            to.write(bytes)
            length += bytes.size
        } catch (_: IOException) {
            // No room left, for example. The app goes on without its log.
            close()
        }
    }

    private fun close() {
        runCatching { out?.close() }
        out = null
    }

    private fun firstTime(part: File): Long? = try {
        val first = part.bufferedReader().use { it.readLine() }.orEmpty()
        LocalDateTime.parse(first.take(TIME_LENGTH), TIME).atZone(zone()).toInstant().toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    } catch (_: IOException) {
        null
    }

    private companion object {
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSS")
        const val TIME_LENGTH = 23
    }
}
