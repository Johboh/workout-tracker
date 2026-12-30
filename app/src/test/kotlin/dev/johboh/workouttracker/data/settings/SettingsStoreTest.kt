package dev.johboh.workouttracker.data.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import dev.johboh.workouttracker.data.update.UpdateSource
import dev.johboh.workouttracker.domain.ServerUrl
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun open(file: File, scope: CoroutineScope, migrate: Boolean = false) =
        SettingsStore(
            PreferenceDataStoreFactory.create(
                migrations = if (migrate) SettingsStore.migrations() else emptyList(),
                scope = scope,
            ) { file },
        )

    /** Where updates come from after the app before 0.3.0 left [before] in the file, and again after [then]. */
    private suspend fun source(name: String, before: suspend SettingsStore.() -> Unit, then: suspend SettingsStore.() -> Unit = {}): Pair<UpdateSource, UpdateSource> {
        val file = File(tmp.root, name)
        suspend fun <T> opened(migrate: Boolean, block: suspend SettingsStore.() -> T): T {
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            return open(file, scope, migrate).block().also { scope.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin() }
        }
        opened(migrate = false, before)
        return opened(true) { updateSource.first().also { then() } } to opened(true) { updateSource.first() }
    }

    @Test fun `a new install gets its updates from GitHub, also once it has a server`() = runTest {
        assertEquals(UpdateSource.GitHub to UpdateSource.GitHub, source("u1.preferences_pb", {}) { setServerUrl("https://192.168.1.10:8000") })
    }

    @Test fun `an app that got its updates from its server keeps doing so, until changed`() = runTest {
        val url = "https://192.168.1.10:8000"
        assertEquals(UpdateSource.Server to UpdateSource.Server, source("u2.preferences_pb", { setServerUrl(url) }))
        assertEquals(UpdateSource.Server to UpdateSource.GitHub, source("u3.preferences_pb", { setServerUrl(url) }) { setUpdateSource(UpdateSource.GitHub) })
    }

    @Test fun `the app looks for updates by itself until that is turned off`() = runTest {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = open(File(tmp.root, "update_check.preferences_pb"), scope)
        assertTrue(store.updateCheck.first())
        store.setUpdateCheck(false)
        assertEquals(false, store.updateCheck.first())
        scope.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()
    }

    @Test fun `after a restore the settings are kept, but not what was written to Health Connect`() = runTest {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = open(File(tmp.root, "restored.preferences_pb"), scope)
        store.setHealthConnect(true)
        store.healthLedger.setWritten(mapOf("a" to "1"))
        store.restored()
        assertTrue(store.healthLedger.written().isEmpty())
        assertTrue(store.healthConnect.first())
        scope.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()
    }

    @Test fun `the weight reminder comes after 4 times until changed, and can be off`() = runTest {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = open(File(tmp.root, "reminder.preferences_pb"), scope)
        assertEquals(4, store.weightReminder.first())
        store.setWeightReminder(6)
        assertEquals(6, store.weightReminder.first())
        store.setWeightReminder(0)
        assertEquals(0, store.weightReminder.first())
        assertTrue(runCatching { store.setWeightReminder(1) }.isFailure)
        scope.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()
    }

    @Test fun `timer sounds are on, in the default chime, until changed, each on its own`() = runTest {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = open(File(tmp.root, "sound.preferences_pb"), scope)
        assertTrue(store.restSound.first())
        assertTrue(store.emomSound.first())
        assertEquals(null, store.timerSound.first())
        store.setEmomSound(false)
        store.setTimerSound("bell")
        assertTrue(store.restSound.first())
        assertEquals(false, store.emomSound.first())
        assertEquals("bell", store.timerSound.first())
        scope.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()
    }

    @Test fun `a held set sounds as the rest timer did, until one of them is changed`() = runTest {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val file = PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "hold.preferences_pb") }
        val store = SettingsStore(file)
        assertTrue(store.holdSound.first())
        // Muted in 0.5.0, for both.
        file.edit { it[booleanPreferencesKey("rest_sound")] = false }
        assertEquals(false, store.holdSound.first())
        store.setRestSound(true)
        assertEquals("only the rest timer", true to false, store.restSound.first() to store.holdSound.first())
        store.setHoldSound(true)
        store.setRestSound(false)
        assertEquals(false to true, store.restSound.first() to store.holdSound.first())
        scope.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()
    }

    @Test fun `the bar chosen for an exercise is kept per exercise`() = runTest {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = open(File(tmp.root, "bars.preferences_pb"), scope)
        assertEquals(emptyMap<String, Double>(), store.bars.first())
        store.setBar("Bench Press", 15.0)
        store.setBar("EZ Bar Curl", 7.5)
        store.setBar("Bench Press", 22.0)
        assertEquals(mapOf("Bench Press" to 22.0, "EZ Bar Curl" to 7.5), store.bars.first())
        scope.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()
    }

    @Test fun `a rest time per exercise, back to the default when cleared`() = runTest {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = open(File(tmp.root, "rest.preferences_pb"), scope)
        assertEquals(emptyMap<String, Int>(), store.restByExercise.first())
        store.setRestFor("Squat", 180)
        store.setRestFor("Plank", 0)
        assertEquals(mapOf("Squat" to 180, "Plank" to 0), store.restByExercise.first())
        store.setRestFor("Squat", null)
        assertEquals(mapOf("Plank" to 0), store.restByExercise.first())
        scope.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()
    }

    @Test fun `the rower used last, with its address and name`() = runTest {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = open(File(tmp.root, "rower.preferences_pb"), scope)
        assertEquals(null, store.lastRower.first())
        val monitor = dev.johboh.workouttracker.domain.rower.FoundMonitor("AA:BB:CC:DD:EE:FF", "PM5 430123456", 0)
        store.setLastRower(monitor.copy(rssi = -60))
        assertEquals(monitor, store.lastRower.first())
        store.setLastRower(monitor.copy(name = "PM5"))
        assertEquals("PM5", store.lastRower.first()!!.name)
        store.setLastRower(null)
        assertEquals(null, store.lastRower.first())
        scope.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()
    }

    @Test fun `no server address when nothing is stored`() = runTest {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = open(File(tmp.root, "a.preferences_pb"), scope)
        assertEquals("", store.serverUrl.first())
        scope.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()
    }

    @Test fun `saved URL is normalised and survives reopening the file`() = runTest {
        val file = File(tmp.root, "b.preferences_pb")

        val scope1 = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val first = open(file, scope1)
        val result = first.setServerUrl(" https://192.168.1.10:8000/ ")
        assertEquals(ServerUrl.Result.Valid("https://192.168.1.10:8000"), result)
        // Only one DataStore may own a file at a time: close the first, as a process death would.
        scope1.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()

        val scope2 = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val reopened = open(file, scope2)
        assertEquals("https://192.168.1.10:8000", reopened.serverUrl.first())
        scope2.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()
    }

    @Test fun `invalid URL is not saved`() = runTest {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = open(File(tmp.root, "c.preferences_pb"), scope)
        assertTrue(store.setServerUrl("not a url") is ServerUrl.Result.Invalid)
        assertEquals("", store.serverUrl.first())
        scope.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()
    }
}
