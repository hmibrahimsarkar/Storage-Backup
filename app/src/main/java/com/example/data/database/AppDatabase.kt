package com.example.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.dao.BackupDao
import com.example.data.entity.BackedUpFileHash
import com.example.data.entity.BackupRecord
import com.example.data.entity.SmartBackupEntry

@Database(
    entities = [BackupRecord::class, BackedUpFileHash::class, SmartBackupEntry::class],
    version = 2,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun backupDao(): BackupDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE backed_up_file_hashes ADD COLUMN destinationKey TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_backed_up_file_hashes_destinationKey ON backed_up_file_hashes(destinationKey)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_backed_up_file_hashes_hash_destinationKey ON backed_up_file_hashes(hash, destinationKey)")

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS smart_backup_index (
                        filePath TEXT NOT NULL,
                        fileSize INTEGER NOT NULL,
                        lastModified INTEGER NOT NULL,
                        hash TEXT NOT NULL,
                        destinationKey TEXT NOT NULL DEFAULT '',
                        lastBackupTimestamp INTEGER NOT NULL,
                        PRIMARY KEY(filePath)
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_smart_backup_index_destinationKey ON smart_backup_index(destinationKey)")
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "storage_backup_database"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
