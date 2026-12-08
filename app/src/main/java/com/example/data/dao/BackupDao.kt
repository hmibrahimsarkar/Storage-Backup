package com.example.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.entity.BackedUpFileHash
import com.example.data.entity.BackupRecord
import kotlinx.coroutines.flow.Flow

@Dao
interface BackupDao {

    @Query("SELECT * FROM backup_records ORDER BY timestamp DESC")
    fun getAllBackupRecords(): Flow<List<BackupRecord>>

    @Query("SELECT * FROM backup_records WHERE destinationType = :destinationType ORDER BY timestamp DESC")
    fun getBackupRecordsByDestination(destinationType: String): Flow<List<BackupRecord>>

    @Query("SELECT * FROM backup_records WHERE id = :id LIMIT 1")
    suspend fun getBackupRecordById(id: Long): BackupRecord?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBackupRecord(record: BackupRecord): Long

    @Update
    suspend fun updateBackupRecord(record: BackupRecord)

    @Delete
    suspend fun deleteBackupRecord(record: BackupRecord)

    @Query("DELETE FROM backup_records WHERE id = :id")
    suspend fun deleteBackupRecordById(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFileHashes(hashes: List<BackedUpFileHash>)

    @Query("SELECT EXISTS(SELECT 1 FROM backed_up_file_hashes WHERE hash = :hash LIMIT 1)")
    suspend fun isFileHashExists(hash: String): Boolean

    @Query("SELECT hash FROM backed_up_file_hashes")
    suspend fun getAllKnownHashes(): List<String>
}
