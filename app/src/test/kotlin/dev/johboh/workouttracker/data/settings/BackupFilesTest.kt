package dev.johboh.workouttracker.data.settings

import android.database.sqlite.SQLiteDatabase
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.core.app.ApplicationProvider
import dev.johboh.workouttracker.App
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.db.AppDatabase
import dev.johboh.workouttracker.data.db.SyncMetaEntity
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BackupFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `the workouts are in the backup only without a server`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<App>()
        val c = app.container
        c.settings.setServerUrl("https://test.invalid")
        // After other tests the settings still go to the folder of the first one's app.
        app.preferencesDataStoreFile("settings").apply { parentFile!!.mkdirs(); createNewFile() }
        c.database.syncMeta().put(SyncMetaEntity("test", "kept"))
        assertEquals(listOf("settings.preferences_pb"), BackupAgent.files(app).map { it.name })

        c.settings.clearServerUrl()
        val files = BackupAgent.files(app).filter { it.name != "settings.preferences_pb" }
        assertEquals(AppDatabase.NAME, files.first().name)
        files.forEach { it.copyTo(File(tmp.root, it.name)) }
        SQLiteDatabase.openDatabase(File(tmp.root, AppDatabase.NAME).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.rawQuery("SELECT value FROM sync_meta WHERE `key` = 'test'", null).use { it.moveToFirst(); assertEquals("the latest change too", "kept", it.getString(0)) }
        }
    }
}
