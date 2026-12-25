package dev.johboh.workouttracker.data.settings

import android.app.backup.BackupAgent as AndroidBackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.os.ParcelFileDescriptor
import dev.johboh.workouttracker.settingsDataStore
import kotlinx.coroutines.runBlocking

/** Android copies the settings file, which res/xml/data_extraction_rules.xml and backup_rules.xml name. */
class BackupAgent : AndroidBackupAgent() {
    override fun onRestoreFinished() = runBlocking { SettingsStore(settingsDataStore).restored() }

    // For backups of single values, which this app doesn't make.
    override fun onBackup(oldState: ParcelFileDescriptor?, data: BackupDataOutput?, newState: ParcelFileDescriptor?) = Unit
    override fun onRestore(data: BackupDataInput?, appVersionCode: Int, newState: ParcelFileDescriptor?) = Unit
}
