package dev.johboh.workouttracker.data.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.SigningInfo
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.coroutines.coroutineContext

/** What [UpdateController] needs from the device: this app's version, and installing a release. */
interface Installer {
    val currentVersionCode: Long
    val currentVersionName: String
    val packageName: String

    suspend fun install(baseUrl: String, r: ReleaseDto, onProgress: (Float) -> Unit, onEvent: (InstallEvent) -> Unit)
}

/** What became of an install, reported by Android's installer. */
sealed interface InstallEvent {
    /** Android shows its "update this app?" dialog. */
    data object Confirming : InstallEvent

    /** "Install unknown apps" is off for this app: its settings page was opened. */
    data object NeedsPermission : InstallEvent

    data object Cancelled : InstallEvent

    data class Failed(val message: String) : InstallEvent
}

/**
 * Installs a release: downloads the APK into the cache, checks it (size and SHA-256 as listed
 * with the release, the same package, the same signing key, a higher version
 * code) and hands it to [PackageInstaller]. Android replaces the app (data and settings stay) and
 * closes it. Once this app has installed itself, Android lets later updates through without asking;
 * before that, and after an install by adb, it asks once.
 *
 * Needs `REQUEST_INSTALL_PACKAGES` and, once, the user's "Install unknown apps" OK. Android 9 or
 * later (signing certificates); [UpdateController] does not use it on older ones.
 */
@androidx.annotation.RequiresApi(28)
class AppUpdater(context: Context) : Installer {
    private val app = context.applicationContext
    private val dir = File(app.cacheDir, "update")
    private val statusAction = "${app.packageName}.UPDATE_STATUS"
    @Volatile private var onEvent: (InstallEvent) -> Unit = {}
    private var receiverRegistered = false

    /** The APK is large and the connection can be slow: longer timeouts than the API's. */
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    init {
        // A downloaded APK is not needed once it is installed (or abandoned).
        runCatching { dir.deleteRecursively() }
    }

    /** This app's version code. */
    override val currentVersionCode: Long
        get() = app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode

    override val currentVersionName: String
        get() = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()

    override val packageName: String get() = app.packageName

    override suspend fun install(baseUrl: String, r: ReleaseDto, onProgress: (Float) -> Unit, onEvent: (InstallEvent) -> Unit) {
        if (!app.packageManager.canRequestPackageInstalls()) {
            app.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            onEvent(InstallEvent.NeedsPermission)
            return
        }
        val apk = withContext(Dispatchers.IO) { download(r.downloadUrl(baseUrl), r, onProgress) }
        withContext(Dispatchers.IO) { checkApk(apk) }
        this.onEvent = onEvent
        withContext(Dispatchers.IO) { commit(apk) }
    }

    /** Streams the APK to the cache, hashing as it goes; throws unless size and SHA-256 match. */
    private suspend fun download(url: String, r: ReleaseDto, onProgress: (Float) -> Unit): File {
        dir.deleteRecursively()
        dir.mkdirs()
        val out = File(dir, "update.apk")
        val md = MessageDigest.getInstance("SHA-256")
        try {
            http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Download failed: HTTP ${resp.code}")
                val body = resp.body
                var done = 0L
                var shown = -1
                body.byteStream().use { input ->
                    out.outputStream().use { fo ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            fo.write(buf, 0, n)
                            md.update(buf, 0, n)
                            done += n
                            val pct = (done * 100 / r.size.coerceAtLeast(1)).toInt()
                            if (pct != shown) { shown = pct; onProgress((done.toFloat() / r.size).coerceIn(0f, 1f)) }
                        }
                    }
                }
                if (done != r.size) throw IOException("Download incomplete ($done of ${r.size} bytes)")
            }
            val got = md.digest().joinToString("") { "%02x".format(it) }
            if (got != r.sha256.lowercase()) throw IOException("The download does not match the release's SHA-256; not installing it")
            return out
        } catch (e: Throwable) {
            out.delete()
            throw e
        }
    }

    /** The same app, the same signing key (Android would refuse otherwise, less clearly), and newer. */
    private fun checkApk(apk: File) {
        val pm = app.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val theirs = pm.getPackageArchiveInfo(apk.path, flags) ?: throw IOException("The download is not an Android app")
        if (theirs.packageName != app.packageName) throw IOException("The download is a different app (${theirs.packageName})")
        val mine = pm.getPackageInfo(app.packageName, flags)
        if (theirs.longVersionCode <= mine.longVersionCode) {
            throw IOException("The download (${theirs.versionName}) is not newer than this app (${mine.versionName})")
        }
        val a = mine.signingInfo?.certHashes().orEmpty()
        val b = theirs.signingInfo?.certHashes().orEmpty()
        if (a.isEmpty() || b.isEmpty() || a.intersect(b).isEmpty()) {
            throw IOException("The download is signed with a different key than this app, so Android would not update it")
        }
    }

    private fun SigningInfo.certHashes(): Set<String> {
        val sigs = if (hasMultipleSigners()) apkContentsSigners else signingCertificateHistory
        return sigs.orEmpty().map { s ->
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    private fun commit(apk: File) {
        registerReceiver()
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(apk.length())
            // An app updating itself may skip the confirmation once it is its own installer.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { s ->
                s.openWrite("update.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    s.fsync(out)
                }
                // Mutable: the installer fills in the status extras. Explicit (setPackage), as Android 14 requires.
                val pi = PendingIntent.getBroadcast(
                    app, id, Intent(statusAction).setPackage(app.packageName),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                s.commit(pi.intentSender)
            }
        } catch (e: Throwable) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    private fun registerReceiver() {
        if (receiverRegistered) return
        receiverRegistered = true
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (val st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        val confirm = if (Build.VERSION.SDK_INT >= 33) {
                            i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                        } else {
                            @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_INTENT)
                        }
                        if (confirm == null) {
                            onEvent(InstallEvent.Failed("Android did not show its install dialog"))
                            return
                        }
                        runCatching { app.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            .onSuccess { onEvent(InstallEvent.Confirming) }
                            .onFailure { onEvent(InstallEvent.Failed("Could not open Android's install dialog: ${it.message}")) }
                    }
                    PackageInstaller.STATUS_SUCCESS -> {} // the app is being replaced (and closed)
                    PackageInstaller.STATUS_FAILURE_ABORTED -> onEvent(InstallEvent.Cancelled)
                    else -> onEvent(InstallEvent.Failed(i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "installer status $st"))
                }
            }
        }
        val filter = IntentFilter(statusAction)
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, filter, Context.RECEIVER_NOT_EXPORTED)
        else app.registerReceiver(r, filter)
    }
}
