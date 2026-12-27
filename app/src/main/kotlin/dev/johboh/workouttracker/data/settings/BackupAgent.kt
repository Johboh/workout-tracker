package dev.johboh.workouttracker.data.settings

import android.app.backup.BackupAgent as AndroidBackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.ParcelFileDescriptor
import androidx.datastore.preferences.preferencesDataStoreFile
import dev.johboh.workouttracker.data.db.AppDatabase
import dev.johboh.workouttracker.settingsDataStore
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * Android's own backup, also for moving to a new phone. The settings always; the workouts, templates and exercises
 * only without a server. With one they come from there, and an old copy of what was still to be sent would undo newer
 * changes. What may be in it at all is in res/xml/data_extraction_rules.xml and backup_rules.xml.
 */
class BackupAgent : AndroidBackupAgent() {
    override fun onFullBackup(data: FullBackupDataOutput) = files(this).forEach { fullBackupFile(it, data) }

    override fun onRestoreFinished() = runBlocking { SettingsStore(settingsDataStore).restored() }

    // For backups of single values, which this app doesn't make.
    override fun onBackup(oldState: ParcelFileDescriptor?, data: BackupDataOutput?, newState: ParcelFileDescriptor?) = Unit
    override fun onRestore(data: BackupDataInput?, appVersionCode: Int, newState: ParcelFileDescriptor?) = Unit

    companion object {
        /** Android takes 25 MB. A backup that is too large is not kept at all, not even the settings. */
        private const val MAX_BYTES = 24_000_000L

        fun files(context: Context): List<File> {
            val settings = context.preferencesDataStoreFile("settings").takeIf { it.exists() } ?: return emptyList()
            if (runBlocking { SettingsStore(context.settingsDataStore).hasServer.first() }) return listOf(settings)
            val db = context.getDatabasePath(AppDatabase.NAME).takeIf { it.exists() } ?: return listOf(settings)
            // Its latest changes are in a file next to it until they are moved in. What can't be moved goes along.
            runCatching {
                SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING).use { open ->
                    open.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
                }
            }
            val data = listOf(db, File(db.path + "-wal")).filter { it.length() > 0 }
            return if (settings.length() + data.sumOf { it.length() } > MAX_BYTES) listOf(settings) else listOf(settings) + data
        }
    }
}
