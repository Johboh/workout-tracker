package dev.johboh.workouttracker.data.update

import dev.johboh.workouttracker.data.net.ApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UpdateControllerTest {
    private val server = MockWebServer()
    private lateinit var url: String
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private class FakeInstaller(override val currentVersionCode: Long, override val currentVersionName: String = "0.2.$currentVersionCode") : Installer {
        override val packageName = "dev.johboh.workouttracker"
        val installed = mutableListOf<ReleaseDto>()

        override suspend fun install(baseUrl: String, r: ReleaseDto, onProgress: (Float) -> Unit, onEvent: (InstallEvent) -> Unit) {
            installed += r
            onEvent(InstallEvent.Confirming)
        }
    }

    @Before fun start() {
        server.start()
        url = server.url("/").toString().trimEnd('/')
    }

    @After fun stop() {
        scope.cancel()
        server.close()
    }

    private fun release(code: Long, pkg: String = "dev.johboh.workouttracker") =
        """{"package": "$pkg", "version_code": $code, "version_name": "0.2.$code", "size": 10,
            "sha256": "ab", "url": "/app/workout-tracker-0.2.$code.apk", "published_at": "2026-12-14T15:00:00+01:00"}"""

    @Volatile private var source = UpdateSource.Server
    @Volatile private var mayLook = true
    @Volatile private var now = 1_800_000_000_000L

    private fun controller(installer: Installer?) =
        UpdateController(ApiClient({ url }), GitHubReleases("$url/github/latest.json", "$url/github/beta.json"), { source }, installer, { url }, scope, { mayLook }, { now })

    private fun respond(code: Int, body: String) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    /** Starts a check and waits for it to end. */
    private fun UpdateController.checked(start: UpdateController.() -> Unit) = runBlocking {
        start()
        withTimeout(5_000) { awaitCheck() }
    }

    @Test fun `a newer release is offered when the app opens`() {
        respond(200, release(60))
        val installer = FakeInstaller(50)
        val u = controller(installer)
        u.checked { opened() }
        assertEquals(60L, u.available.value?.versionCode)
        assertEquals(60L, u.prompt.value?.versionCode)
        assertEquals("/app/latest?since=50", server.takeRequest().target)
        // Opened again soon after: not asked again.
        u.dismiss()
        u.opened()
        assertNull(u.prompt.value)
        assertEquals(1, server.requestCount)
    }

    @Test fun `an app that stays in memory asks again after an hour, and offers what was put off after a day`() {
        val u = controller(FakeInstaller(50))
        respond(200, release(60))
        u.checked { opened() }
        u.dismiss()
        now += UpdateController.CHECK_EVERY_MS
        respond(200, release(60))
        u.checked { opened() }
        assertEquals(2, server.requestCount)
        assertNull("put off", u.prompt.value)
        assertEquals("Settings still has it", 60L, u.available.value?.versionCode)
        now += UpdateController.CHECK_EVERY_MS
        respond(200, release(61))
        u.checked { opened() }
        assertEquals("a newer one", 61L, u.prompt.value?.versionCode)
        u.dismiss()
        now += UpdateController.LATER_MS
        respond(200, release(61))
        u.checked { opened() }
        assertEquals("a day later", 61L, u.prompt.value?.versionCode)
    }

    @Test fun `Check for updates offers what was put off at once`() {
        val u = controller(FakeInstaller(50))
        respond(200, release(60))
        u.checked { opened() }
        u.dismiss()
        respond(200, release(60))
        u.checked { checkNow() }
        assertEquals(60L, u.prompt.value?.versionCode)
    }

    @Test fun `nothing is asked while it may not look (turned off, or a workout), except with the button`() {
        val u = controller(FakeInstaller(50))
        mayLook = false
        u.checked { opened() }
        assertEquals(0, server.requestCount)
        respond(200, release(50))
        u.checked { checkNow() }
        assertEquals("Up to date (0.2.50)", u.status.value)
        now += UpdateController.CHECK_EVERY_MS
        mayLook = true
        respond(200, release(60))
        u.checked { opened() }
        assertEquals(60L, u.prompt.value?.versionCode)
    }

    @Test fun `without an answer the next opening asks again`() {
        val u = UpdateController(ApiClient({ "http://127.0.0.1:1" }), GitHubReleases("http://127.0.0.1:1/latest.json"), { source }, FakeInstaller(50), { url }, scope, now = { now })
        u.checked { opened() }
        assertEquals("Could not reach the server to check for updates", u.status.value)
        source = UpdateSource.GitHub
        u.checked { opened() }
        assertEquals("Could not reach GitHub to check for updates", u.status.value)
    }

    @Test fun `the release says what changed since the installed version`() {
        respond(200, release(60).dropLast(1) + """, "changes": [{"version_code": 60, "note": "The history marks personal records"},
            {"version_code": 58, "note": "Double tap on the workout's last set to finish"}]}""")
        val u = controller(FakeInstaller(57))
        u.checked { opened() }
        assertEquals("/app/latest?since=57", server.takeRequest().target)
        assertEquals(listOf(60L, 58L), u.prompt.value?.changes?.map { it.versionCode })
        assertEquals("The history marks personal records", u.prompt.value?.changes?.first()?.note)
    }

    @Test fun `the same or an older release is up to date`() {
        respond(200, release(50))
        val u = controller(FakeInstaller(50))
        u.checked { checkNow() }
        assertNull(u.available.value)
        assertNull(u.prompt.value)
        assertEquals("Up to date (0.2.50)", u.status.value)
    }

    @Test fun `another app's release is never offered`() {
        respond(200, release(99, pkg = "dev.johboh.workouttracker.debug"))
        val u = controller(FakeInstaller(50))
        u.checked { checkNow() }
        assertNull(u.available.value)
        assertTrue(u.status.value!!.contains("another app"))
    }

    @Test fun `no release on the server is not an error to show at start`() {
        respond(404, """{"error": "no release published"}""")
        val u = controller(FakeInstaller(50))
        u.checked { opened() }
        assertNull(u.prompt.value)
        assertEquals("No release on the server yet", u.status.value)
    }

    @Test fun `Update hands the release to the installer`() = runBlocking {
        respond(200, release(60))
        val installer = FakeInstaller(50)
        val u = controller(installer)
        u.checked { opened() }
        u.install()
        withTimeout(5_000) { u.status.first { it == "Confirm the update in Android's dialog" } }
        assertEquals(listOf(60L), installer.installed.map { it.versionCode })
    }

    @Test fun `from GitHub, the release's file is read and only later changes are listed`() {
        source = UpdateSource.GitHub
        respond(200, release(60).dropLast(1) + """, "changes": [{"version_code": 60, "note": "New"}, {"version_code": 50, "note": "Had it"}]}""")
        val u = controller(FakeInstaller(50))
        u.checked { opened() }
        assertEquals("/github/latest.json", server.takeRequest().target)
        assertEquals(listOf("New"), u.prompt.value?.changes?.map { it.note })
    }

    @Test fun `GitHub without a release, with an unreadable one, and out of reach`() {
        source = UpdateSource.GitHub
        val u = controller(FakeInstaller(50))
        respond(404, "Not Found")
        u.checked { checkNow() }
        assertEquals("No release on GitHub yet", u.status.value)
        respond(200, "<html>")
        u.checked { checkNow() }
        assertTrue(u.status.value!!.startsWith("Could not check for updates: Unreadable answer from GitHub"))
        server.close()
        u.checked { checkNow() }
        assertEquals("Could not reach GitHub to check for updates", u.status.value)
    }

    @Test fun `with betas, the newest of the releases and the betas is offered`() {
        source = UpdateSource.GitHubBeta
        val u = controller(FakeInstaller(50))
        respond(200, release(60))
        respond(200, release(63))
        u.checked { checkNow() }
        assertEquals(63L, u.available.value?.versionCode)
        assertEquals("/github/latest.json", server.takeRequest().target)
        assertEquals("/github/beta.json", server.takeRequest().target)
        respond(200, release(70))
        respond(200, release(63))
        u.checked { checkNow() }
        assertEquals(70L, u.available.value?.versionCode)
    }

    @Test fun `with betas, one of the two is enough when it is newer`() {
        source = UpdateSource.GitHubBeta
        val u = controller(FakeInstaller(50))
        respond(404, "Not Found")
        respond(200, release(63))
        u.checked { checkNow() }
        assertEquals(63L, u.available.value?.versionCode)
        respond(200, release(60))
        respond(200, "<html>")
        u.checked { checkNow() }
        assertEquals(60L, u.available.value?.versionCode)
        respond(200, release(50))
        respond(503, "")
        u.checked { checkNow() }
        assertEquals("Could not check for updates: HTTP 503 from GitHub", u.status.value)
        respond(200, release(50))
        respond(404, "Not Found")
        u.checked { checkNow() }
        assertEquals("Up to date (0.2.50)", u.status.value)
    }

    @Test fun `on a beta, stable says that it stays until the next release`() {
        source = UpdateSource.GitHub
        val u = controller(FakeInstaller(50, "0.2.0-dev.50"))
        respond(200, release(40))
        u.checked { checkNow() }
        assertNull(u.available.value)
        assertEquals("You keep 0.2.0-dev.50, which is a beta, until a newer stable version is released", u.status.value)
    }

    @Test fun `picking another source drops the last one's offer and asks the new one`() {
        respond(200, release(60))
        val u = controller(FakeInstaller(50))
        u.checked { opened() }
        assertEquals(60L, u.available.value?.versionCode)
        source = UpdateSource.GitHub
        respond(200, release(50))
        u.checked { sourceChanged() }
        assertNull(u.available.value)
        assertNull(u.prompt.value)
        assertEquals("Up to date (0.2.50)", u.status.value)
        server.takeRequest()
        assertEquals("/github/latest.json", server.takeRequest().target)
    }

    @Test fun `a release is downloaded from its own address, or from the server it was found on`() {
        fun at(url: String) = ReleaseDto(versionCode = 1, versionName = "1", size = 1, sha256 = "ab", url = url).downloadUrl("https://my.server/")
        assertEquals("https://my.server/app/a.apk", at("/app/a.apk"))
        assertEquals("https://github.com/x/a.apk", at("https://github.com/x/a.apk"))
    }

    @Test fun `without an installer (debug builds) nothing is asked`() {
        val u = controller(null)
        u.opened()
        u.checkNow()
        assertEquals(0, server.requestCount)
        assertEquals(false, u.supported)
    }
}
