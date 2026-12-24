package dev.johboh.workouttracker.data.sync

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.db.WorkoutSource
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.data.repo.ExerciseRenames
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.data.repo.HistoryRepo
import dev.johboh.workouttracker.data.repo.SessionRepo
import dev.johboh.workouttracker.data.repo.TemplateRepo
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.LiveServer
import dev.johboh.workouttracker.domain.time.Clock
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A whole sync against the live server, into an in-memory database. **Read-only**: with nothing in
 * the outbox the engine only sends GET requests; nothing on the server changes. Opt-in: `./gradlew
 * :app:testDebugUnitTest -Plive=true --tests '*LiveSyncTest*'`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LiveSyncTest {
    @get:Rule val tmp = TemporaryFolder()

    private val db = TestData.memDb()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Before fun optIn() = assumeTrue("live tests are opt-in: -Plive=true", System.getProperty("live") == "true")

    @After fun close() {
        db.close()
        scope.cancel()
    }

    @Test fun syncsTheRealLibraryAndHistory() = runBlocking {
        val api = ApiClient({ LiveServer.url })
        val settings = SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "s.preferences_pb") })
        val history = HistoryRepo(db)
        val engine = SyncEngine(api, db, ExerciseRepo(db, Clock.System), history, TemplateRepo(db, Clock.System), settings, ExerciseRenames(db, SessionRepo(db, Clock.System), settings), Clock.System)

        assertEquals(SyncResult.Ok, engine.run())

        val library = db.exercises().count()
        val workouts = db.workouts().bySource(WorkoutSource.External) + db.workouts().bySource(WorkoutSource.App)
        val server = (api.call { workouts(1000) } as ApiResult.Ok).value.workouts
        println("Live sync: $library exercises, ${workouts.size} workouts, ${workouts.sumOf { it.setCount }} sets")

        assertTrue("library looks empty: $library", library > 500)
        assertEquals(server.size, workouts.size)
        for (w in workouts) {
            assertEquals(w.key, w.setCount, history.entries(w.key).size)
            assertTrue(w.key, w.setCount > 0)
        }
        assertTrue(settings.currentBodyweight().date != null)
    }
}
