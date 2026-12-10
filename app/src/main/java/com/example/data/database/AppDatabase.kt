package com.example.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.dao.BackupDao
import com.example.data.dao.CloudAccountDao
import com.example.data.dao.UploadTaskDao
import com.example.data.entity.BackedUpFileHash
import com.example.data.entity.BackupDestination
import com.example.data.entity.BackupRecord
import com.example.data.entity.CloudAccount
import com.example.data.entity.SmartBackupEntry
import com.example.data.entity.UploadTask

@Database(
    entities = [
        BackupRecord::class,
        BackedUpFileHash::class,
        SmartBackupEntry::class,
        CloudAccount::class,
        BackupDestination::class,
        UploadTask::class
    ],
    version = 4,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun backupDao(): BackupDao
    abstract fun cloudAccountDao(): CloudAccountDao
    abstract fun uploadTaskDao(): UploadTaskDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE backed_up_file_hashes ADD COLUMN destinationKey TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_backed_up_file_hashes_destinationKey ON backed_up_file_hashes(destinationKey)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_backed_up_file_hashes_hash_destinationKey ON backed_up_file_hashes(hash, destinationKey)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS smart_backup_index (
                        filePath TEXT NOT NULL,
                        fileSize INTEGER NOT NULL,
                        lastModified INTEGER NOT NULL,
                        hash TEXT NOT NULL,
                        destinationKey TEXT NOT NULL DEFAULT '',
                        lastBackupTimestamp INTEGER NOT NULL,
                        PRIMARY KEY(filePath)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_smart_backup_index_destinationKey ON smart_backup_index(destinationKey)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cloud_accounts` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `providerId` TEXT NOT NULL,
                        `nickname` TEXT NOT NULL,
                        `remoteBasePath` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `isDefault` INTEGER NOT NULL,
                        `enabled` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `backup_destinations` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `backupRecordId` INTEGER NOT NULL,
                        `cloudAccountId` INTEGER,
                        `destinationType` TEXT NOT NULL,
                        `state` TEXT NOT NULL,
                        `bytesUploaded` INTEGER NOT NULL,
                        `remotePath` TEXT NOT NULL,
                        `lastError` TEXT,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_backup_destinations_backupRecordId` ON `backup_destinations` (`backupRecordId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_backup_destinations_cloudAccountId` ON `backup_destinations` (`cloudAccountId`)")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `backup_records` ADD COLUMN `artifactUris` TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `upload_tasks` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `backupRecordId` INTEGER NOT NULL,
                        `cloudAccountId` INTEGER NOT NULL,
                        `localFileUri` TEXT NOT NULL,
                        `remotePath` TEXT NOT NULL,
                        `totalBytes` INTEGER NOT NULL,
                        `uploadedBytes` INTEGER NOT NULL,
                        `resumeToken` TEXT,
                        `state` TEXT NOT NULL,
                        `retryCount` INTEGER NOT NULL,
                        `nextRetryAt` INTEGER NOT NULL,
                        `lastError` TEXT,
                        `createdAt` INTEGER NOT NULL,
                        `localSha256` TEXT
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_upload_tasks_backupRecordId` ON `upload_tasks` (`backupRecordId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_upload_tasks_cloudAccountId` ON `upload_tasks` (`cloudAccountId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_upload_tasks_state` ON `upload_tasks` (`state`)")
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "storage_backup_database"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
