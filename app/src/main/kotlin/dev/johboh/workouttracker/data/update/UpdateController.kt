package dev.johboh.workouttracker.data.update

import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * In-app updates, from GitHub or the user's server ([UpdateSource]): checked when the app is opened
 * and from Settings. A newer release than this app offers itself in a dialog; Update downloads, checks and
 * installs it ([AppUpdater]). Release builds only: [updater] is null for debug builds (another
 * package), in the app from Google Play and on Android 8, and then nothing happens.
 */
class UpdateController(
    private val api: ApiClient,
    private val gitHub: GitHubReleases,
    private val source: suspend () -> UpdateSource,
    private val updater: Installer?,
    private val baseUrl: suspend () -> String,
    private val scope: CoroutineScope,
    /** May the app look by itself when it is opened? Not when turned off, or while a workout is going. */
    private val mayLook: suspend () -> Boolean = { true },
    private val now: () -> Long = System::currentTimeMillis,
    private val version: String = "",
) {
    val supported: Boolean get() = updater != null

    /** This app's version, for Settings. */
    val current: String get() = updater?.currentVersionName ?: version

    /** The newest release, when it is newer than this app. */
    private val _available = MutableStateFlow<ReleaseDto?>(null)
    val available: StateFlow<ReleaseDto?> = _available.asStateFlow()

    /** The update dialog: opened by the check when the app opens, or by Update in Settings. */
    private val _prompt = MutableStateFlow<ReleaseDto?>(null)
    val prompt: StateFlow<ReleaseDto?> = _prompt.asStateFlow()

    /** One line for Settings and the dialog: "Up to date", an error, … */
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status.asStateFlow()

    /** Download progress 0..1 while downloading, else null. */
    private val _progress = MutableStateFlow<Float?>(null)
    val progress: StateFlow<Float?> = _progress.asStateFlow()

    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    /** When a source last answered, and what the user put off, both while the process lives. */
    @Volatile private var answeredAt: Long? = null
    @Volatile private var later: Later? = null

    private data class Later(val versionCode: Long, val at: Long)

    private var checkJob: Job? = null
    private var installJob: Job? = null

    /**
     * Each time the app comes to the front. Android can keep the process for days, so once per process is
     * too seldom: asks again when the last answer is an hour old, or when there was none.
     */
    fun opened() {
        if (!isPast(answeredAt, CHECK_EVERY_MS)) return
        check(auto = true)
    }

    /** True when [at] is [ms] ago or more, was never, or is in the future (the clock was changed). */
    private fun isPast(at: Long?, ms: Long): Boolean = at == null || now() - at !in 0 until ms

    /** Settings › Check for updates. */
    fun checkNow() = check(auto = false)

    /** Another source was picked: what the last one offered no longer counts, and the new one is asked. */
    fun sourceChanged() {
        if (installJob?.isActive == true) return
        val before = checkJob
        checkJob = null
        before?.cancel()
        _available.value = null
        _prompt.value = null
        _status.value = null
        check(auto = false, after = before)
    }

    /** For tests: waits for the check in progress, if any. */
    internal suspend fun awaitCheck() {
        checkJob?.join()
    }

    /** [after]: a cancelled check, which must be over before this one shows anything. */
    private fun check(auto: Boolean, after: Job? = null) {
        val u = updater ?: return
        if (checkJob?.isActive == true) return
        checkJob = scope.launch {
            after?.join()
            if (auto && !mayLook()) return@launch
            _checking.value = true
            if (!auto) _status.value = "Checking…"
            try {
                val from = source()
                val r = when (from) {
                    UpdateSource.GitHub -> gitHub.latest(since = u.currentVersionCode)
                    UpdateSource.GitHubBeta -> gitHub.latest(since = u.currentVersionCode, beta = true)
                    UpdateSource.Server -> api.call { latestRelease(since = u.currentVersionCode) }
                }
                if (r !is ApiResult.Offline) answeredAt = now()
                when (r) {
                    is ApiResult.Ok -> {
                        val rel = r.value
                        if (rel.packageName != null && rel.packageName != u.packageName) {
                            _status.value = "The release is for another app (${rel.packageName})"
                        } else if (rel.versionCode > u.currentVersionCode) {
                            _available.value = rel
                            _status.value = "Version ${rel.versionName} is available (you have ${u.currentVersionName})"
                            val putOff = later?.let { it.versionCode == rel.versionCode && !isPast(it.at, LATER_MS) } ?: false
                            if (_prompt.value == null && !(auto && putOff)) _prompt.value = rel
                        } else {
                            _available.value = null
                            _status.value = if (from == UpdateSource.GitHub && isBeta(u.currentVersionName)) {
                                // Android refuses an older version.
                                "You keep ${u.currentVersionName}, which is a beta, until a newer stable version is released"
                            } else {
                                "Up to date (${u.currentVersionName})"
                            }
                        }
                    }
                    // Without a connection the check on opening fails quietly; Settings says why.
                    is ApiResult.Offline -> _status.value = "Could not reach ${from.where} to check for updates"
                    is ApiResult.HttpError ->
                        _status.value = if (r.code == 404) "No release on ${from.where} yet" else "Could not check for updates: ${r.message}"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _status.value = "Could not check for updates: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                _checking.value = false
            }
        }
    }

    private val UpdateSource.where: String get() = if (this == UpdateSource.Server) "the server" else "GitHub"

    /** Settings › Update: opens the dialog. */
    fun showPrompt() {
        _available.value?.let { _prompt.value = it }
    }

    /** Dialog › Later: offered again when the app is opened a day later, or has been started anew. */
    fun dismiss() {
        if (installJob?.isActive == true) return
        _prompt.value?.let { later = Later(it.versionCode, now()) }
        _prompt.value = null
    }

    /** Dialog › Update: download, check and hand to Android's installer. */
    fun install() {
        val u = updater ?: return
        val rel = _available.value ?: return
        if (installJob?.isActive == true) return
        installJob = scope.launch {
            _status.value = "Downloading ${rel.versionName}…"
            _progress.value = 0f
            try {
                u.install(baseUrl(), rel, onProgress = { _progress.value = it }) { e ->
                    _progress.value = null
                    _status.value = when (e) {
                        InstallEvent.Confirming -> "Confirm the update in Android's dialog"
                        InstallEvent.NeedsPermission -> "Allow \"Install unknown apps\" for Workout Tracker, then tap Update again"
                        InstallEvent.Cancelled -> "The update was cancelled"
                        is InstallEvent.Failed -> "The update failed: ${e.message}"
                    }
                }
                if (_progress.value != null) {
                    _progress.value = null
                    _status.value = "Installing ${rel.versionName}… the app closes when it is done; open it again"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _progress.value = null
                _status.value = "The update failed: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    companion object {
        const val CHECK_EVERY_MS = 60 * 60 * 1000L
        const val LATER_MS = 24 * 60 * 60 * 1000L
    }
}
